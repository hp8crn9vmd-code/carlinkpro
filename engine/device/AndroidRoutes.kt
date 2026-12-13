// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import java.io.*
import java.net.Inet4Address
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.aionlink.bluetooth.*
import org.aionlink.iccoa.*
import org.aionlink.wifi.*

/** Use as the route factory after the system has granted access to the selected accessory. */
fun openAccessory(manager: UsbManager, accessory: UsbAccessory): UsbRoute {
    require(UsbAccessoryIdentity.isObservedIccoa(accessory.manufacturer, accessory.model, accessory.version))
    if (!manager.hasPermission(accessory)) throw SecurityException("USB permission required")
    val descriptor = manager.openAccessory(accessory) ?: throw IOException("Accessory unavailable")
    try {
        return UsbRoute(FileInputStream(descriptor.fileDescriptor), FileOutputStream(descriptor.fileDescriptor), descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }
}

/**
 * One selected BLE receiver. Worker-thread route factory for PhoneEngine. Reuses the
 * verified network while available. On network loss a new BLE handoff is required.
 */
class WirelessLink(
    context: Context,
    private val device: BluetoothDevice,
    private val consentToAnonymized: Boolean = false,
    private val accessPointPeer: Inet4Address? = null,
    private val authorizeBootstrap: () -> Grant?
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val wifi = P2pConnector(context)
    private val ble = BleNegotiator(context)
    private val closed = AtomicBoolean()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var selectedRoute: Route? = null
    val network get() = wifi.state
    val bootstrap get() = ble.state

    fun route(): Route {
        check(Looper.myLooper() != Looper.getMainLooper())
        val result = CompletableFuture<Route>()
        fun fail(e: Exception) { result.completeExceptionally(e) }
        fun selected() {
            try {
                val route = wifi.sessionRoute(accessPointPeer) ?: throw IOException("Unverified network")
                val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    network.first { it.stage != NetworkStage.CONNECTED }
                    route.networkLost()
                }
                route.onRelease = { watcher.cancel() }
                selectedRoute = route
                if (!result.complete(route)) route.close()
            } catch (e: Exception) { fail(e) }
        }
        val monitor = object : Runnable {
            override fun run() {
                if (result.isDone || closed.get()) return
                when {
                    network.value.stage == NetworkStage.CONNECTED -> selected()
                    network.value.stage == NetworkStage.ERROR || bootstrap.value.stage == BootstrapStage.ERROR ->
                        fail(IOException("Radio handoff failed"))
                    else -> main.postDelayed(this, 200)
                }
            }
        }
        main.post {
            if (closed.get() || result.isDone) return@post
            if (network.value.stage == NetworkStage.CONNECTED) selected()
            else try {
                ble.reset()
                wifi.prepare { local ->
                    if (!closed.get() && !result.isDone) try {
                        val grant = authorizeBootstrap() ?: throw SecurityException("Bootstrap denied")
                        grant.use {
                            val info = ClientInfo(String(it.clientId, Charsets.US_ASCII), it.model,
                                String(it.pin, Charsets.US_ASCII), local.platformAddress,
                                local.supports5Ghz, consentToAnonymized)
                            ble.start(device, info) { server ->
                                if (!closed.get() && !result.isDone) wifi.connect(server)
                            }
                        }
                    } catch (e: Exception) { fail(e) }
                }
                main.post(monitor)
            } catch (e: Exception) { fail(e) }
        }
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
            while (!closed.get()) {
                try { return result.get(250, TimeUnit.MILLISECONDS) }
                catch (_: TimeoutException) {
                    if (System.nanoTime() >= deadline) throw IOException("Handoff deadline")
                }
            }
            throw IOException("Link closed")
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception ?: IOException("Handoff error"))
        } finally {
            result.cancel(false)
            main.removeCallbacks(monitor)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) main.post {
            selectedRoute?.networkLost()
            selectedRoute = null
            scope.cancel()
            ble.cancel()
            wifi.stop()
        }
    }
}

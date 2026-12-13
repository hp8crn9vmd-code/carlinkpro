// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro.sdk

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.aionlink.bluetooth.BluetoothDiscovery

class WirelessTarget internal constructor(val device: BluetoothDevice, val name: String)

internal class WirelessSearch(context: Context, private val listener: DiscoveryListener) {
    private val scanner = BluetoothDiscovery(context)
    private val main = Handler(Looper.getMainLooper())
    private val seen = HashSet<String>()
    private var closed = false
    private val poll = object : Runnable {
        override fun run() {
            if (closed) return
            for (entry in scanner.devices.value) {
                if (closed || entry.connectable == false || entry.id in seen) continue
                val device = scanner.observedBleDevice(entry.id) ?: continue
                seen.add(entry.id)
                listener.onWireless(WirelessTarget(device, entry.name))
            }
            if (!closed && scanner.isScanning.value) main.postDelayed(this, 300)
        }
    }
    fun start() {
        scanner.start(iccoaOnly = true) { error ->
            main.removeCallbacks(poll)
            if (!closed) {
                poll.run()
                if (error != null) listener.onUnavailable(Mode.WIRELESS)
            }
        }
        if (!closed && scanner.isScanning.value) main.post(poll)
    }
    fun close() {
        closed = true
        main.removeCallbacks(poll)
        if (scanner.isScanning.value) scanner.stop()
    }
}

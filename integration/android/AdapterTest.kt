// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import android.os.*
import android.Manifest
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.media.MediaFormat
import android.media.projection.MediaProjection
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.security.KeyStore
import org.aionlink.projection.WfdFormats
import org.robolectric.Shadows.shadowOf
import org.aionlink.bluetooth.*
import org.aionlink.wifi.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** No screen is captured. Simulate only the OS consent lifecycle. */
@Implements(MediaProjection::class)
class ProjectionShadow {
    var callback: MediaProjection.Callback? = null
    var stops = 0
    @Implementation fun registerCallback(listener: MediaProjection.Callback, handler: Handler?) {
        check(callback == null && handler != null)
        callback = listener
    }
    @Implementation fun unregisterCallback(listener: MediaProjection.Callback) {
        check(callback === listener)
        callback = null
    }
    @Implementation fun stop() { stops++ }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AdapterTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test @Config(shadows = [ProjectionShadow::class])
    fun revokedConsentStopsProjectionExactlyOnce() {
        val projection = Shadow.newInstanceOf(MediaProjection::class.java)
        val shadow = Shadow.extract<ProjectionShadow>(projection)
        val capture = AndroidProjection(projection, 320) { fail() }
        shadow.callback!!.onStop()
        capture.close()
        assertNull(shadow.callback)
        assertEquals(1, shadow.stops)
    }

    @Test fun noRouteBeforeConsent() {
        assertEquals(35, Build.VERSION.SDK_INT)
        val wifi = P2pConnector(context)
        assertNull(wifi.sessionRoute(null))
        wifi.stop()
        val discovery = BluetoothDiscovery(context)
        assertNull(discovery.observedBleDevice("unselected"))
        assertFalse(discovery.isScanning.value)
        val ble = BleNegotiator(context)
        ble.cancel()
        assertFalse(ble.state.value.busy)
    }

    @Test fun runtimePermissionDenialStopsBootstrap() {
        shadowOf(context).denyPermissions(Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES)
        val discovery = BluetoothDiscovery(context)
        var failure: String? = null
        discovery.start { failure = it }
        assertNotNull(failure)
        assertFalse(discovery.isScanning.value)
        val wifi = P2pConnector(context)
        wifi.prepare { fail("P2P should not start") }
        assertEquals(NetworkStage.ERROR, wifi.state.value.stage)
        wifi.stop()
    }

    @Test fun usbRequiresIdentityAndAndroidPermission() {
        val manager = context.getSystemService(UsbManager::class.java)!!
        fun accessory(model: String) = UsbAccessory("ICCOA", model, "test", "1.0.0", null, null)
        assertThrows(IllegalArgumentException::class.java) { openAccessory(manager, accessory("unknown")) }
        val chosen = accessory("CarLink")
        assertThrows(SecurityException::class.java) { openAccessory(manager, chosen) }
        shadowOf(manager).grantPermission(chosen)
        openAccessory(manager, chosen).use { assertTrue(it.peer.isLoopbackAddress) }
    }

    @Test fun missingKeyFailsClosed() {
        val empty = KeyStore.getInstance("JCEKS").apply { load(null, null) }
        assertThrows(SecurityException::class.java) { AndroidTrust(context, empty, "missing") }
    }

    @Test fun codecFormatsAndAccessUnits() {
        val mode = WfdFormats.chooseVideo("28 00 03 04 00000080 00000000 00000000",
            WfdFormats.Preference.FULL_HD)!!
        val format = videoFormat(mode)
        assertEquals(1920, format.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(1080, format.getInteger(MediaFormat.KEY_HEIGHT))
        assertEquals(30, format.getInteger(MediaFormat.KEY_FRAME_RATE))
        // Older encoders refuse a profile without a level. The sink above offered level 4.0.
        assertEquals(android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel4, format.getInteger(MediaFormat.KEY_LEVEL))
        assertEquals(48000, aacFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(2, aacFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val csd = byteArrayOf(0,0,0,1,0x67)
        val frame = byteArrayOf(0,0,1,0x65)
        assertArrayEquals(csd + frame, annexB(csd, frame, true))
        assertArrayEquals(frame, annexB(csd, frame, false))
        assertThrows(IllegalArgumentException::class.java) { annexB(csd, ByteArray(4), true) }
    }
}

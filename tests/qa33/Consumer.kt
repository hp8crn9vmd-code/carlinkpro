package consumer.app

import android.app.Activity
import android.hardware.usb.UsbManager
import android.os.Bundle
import carlinkpro.sdk.*

class MainActivity : Activity() {
    private var session: ProjectionSession? = null
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val routes = Routes(authorize = { null })
        val manager = getSystemService(UsbManager::class.java)
        val discovery = AutoDiscovery(this, object : DiscoveryListener {
            override fun onUsb(accessory: android.hardware.usb.UsbAccessory, permitted: Boolean) {
                if (!permitted) return
                session = ProjectionSession(routes.usb(manager, accessory), object : Listener {
                    override fun onEvent(event: Event) { title = "${event.phase} ${event.reason}" }
                    override fun onStream(output: Output) { output.configure(ByteArray(8)); output.video(ByteArray(8), 0, true) }
                    override fun onTouch(touch: Touch) { touch.fit(1280, 720) }
                }, retries = 2).start()
            }
        }).start(wireless = true)
        val debug = routes.debug(Mode.USB_DEBUGGING, 15550)
        val ip = routes.wireless(java.net.Inet4Address.getByName("192.168.49.1") as java.net.Inet4Address)
        title = "${debug.mode} ${ip.mode} ${session?.diagnostics()}"
        discovery.close()
    }
    override fun onDestroy() { session?.close(); super.onDestroy() }
}

package carlinkpro.example

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import carlinkpro.sdk.*

const val TAG = "CarLinkExample"

/**
 * A complete host app, in the order docs/INTEGRATION.md describes: search, let the user pick a head unit and type its
 * PIN, ask Android for access, ask for screen capture, then project from [ProjectionService].
 *
 * The emulator tests (tools/emulator) skip the picking with intent extras. All of them only reach 127.0.0.1:
 * `debugPort` sends synthetic media, `capturePort` captures the screen after consent, `pin` is the bench PIN and
 * `trust` selects stored pairing in Android Keystore instead of a one-time PIN.
 */
class MainActivity : Activity() {
    private var discovery: AutoDiscovery? = null
    private var session: ProjectionSession? = null
    private var selected: Endpoint? = null
    private lateinit var status: TextView
    private lateinit var pin: EditText
    private lateinit var found: LinearLayout
    private var permissionReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showControls()
        val debugPort = intent.getIntExtra("debugPort", 0)
        val capturePort = intent.getIntExtra("capturePort", 0)
        when {
            debugPort > 0 -> {
                val listener = object : Listener {
                    override fun onEvent(event: Event) {
                        Log.i(TAG, "event ${event.phase} attempt ${event.attempt} ${event.reason ?: ""}")
                    }
                    override fun onStream(output: Output) { Log.i(TAG, "stream ${output.format}"); Bench.produce(output) }
                    override fun onKeyFrameRequest() { Log.i(TAG, "key frame requested") }
                    override fun onTouch(touch: Touch) { Log.i(TAG, "touch ${touch.fit(1280, 720)}") }
                    override fun onKey(code: Int, action: Int?, modifiers: Int) { Log.i(TAG, "key $code") }
                }
                session = ProjectionSession(bench(debugPort), listener, retries = 3).start()
            }
            capturePort > 0 -> if (savedInstanceState == null) askForCapture(bench(capturePort))
        }
        Log.i(TAG, "ready")
    }

    private fun bench(port: Int): Endpoint {
        val pairing = Pairing(applicationContext, "bench-receiver", intent.getStringExtra("pin"))
        val stored = intent.getBooleanExtra("trust", false)
        return Routes({ if (stored) pairing.authorize(it) else pairing.once() }).debug(Mode.USB_DEBUGGING, port)
    }

    // 1. Search. Results are candidates only: the user picks one.

    private fun showControls() {
        status = TextView(this).apply { text = "Type the PIN your head unit shows, then search."; textSize = 16f }
        pin = EditText(this).apply { hint = "Head unit PIN"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        found = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val search = Button(this).apply { text = "Search for head units"; setOnClickListener { requestRadios() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, 3 * pad, pad, pad)
            for (view in listOf(status, pin, search, found)) addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
    }

    private fun requestRadios() {
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) wanted += listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.NEARBY_WIFI_DEVICES
        else wanted += listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) search() else requestPermissions(missing.toTypedArray(), PERMISSIONS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        // A refused permission only removes its route or the audio: onUnavailable reports a missing radio.
        if (requestCode == PERMISSIONS) search()
    }

    private fun search() {
        discovery?.close()
        found.removeAllViews()
        status.text = "Searching…"
        discovery = AutoDiscovery(this, object : DiscoveryListener {
            override fun onUsb(accessory: UsbAccessory, permitted: Boolean) = offer("USB: ${accessory.model}") { openUsb(accessory) }
            override fun onWireless(target: WirelessTarget) = offer("Wi-Fi: ${target.name}") {
                val pairing = pairing("wireless:${target.device.address}")
                askForCapture(Routes(pairing::authorize).wireless(applicationContext, target, bootstrap = pairing::once))
            }
            override fun onUnavailable(mode: Mode) { status.append("\n$mode is not available") }
        }).start(wireless = true)
    }

    private fun offer(label: String, pick: () -> Unit) {
        found.addView(Button(this).apply { text = label; setOnClickListener { pick() } })
    }

    private fun pairing(receiverId: String) = Pairing(applicationContext, receiverId, pin.text.toString().trim())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) discovery?.refreshUsb()
    }

    // 2. Android's own USB permission for the accessory the user picked.

    private fun openUsb(accessory: UsbAccessory) {
        val usb = getSystemService(UsbManager::class.java)
        val project = { askForCapture(Routes(pairing("usb:${accessory.manufacturer}")::authorize).usb(usb, accessory)) }
        if (usb.hasPermission(accessory)) return project()
        permissionReceiver?.let(::unregisterReceiver)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                unregisterReceiver(this)
                permissionReceiver = null
                if (usb.hasPermission(accessory)) project() else status.text = "USB access was refused"
            }
        }
        permissionReceiver = receiver
        val filter = IntentFilter(USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(accessory, PendingIntent.getBroadcast(this, 0, Intent(USB_PERMISSION).setPackage(packageName), mutable))
    }

    // 3. Consent to capture the screen, fresh for every projection. The foreground service takes over from there.

    private fun askForCapture(endpoint: Endpoint) {
        selected = endpoint
        val manager = getSystemService(MediaProjectionManager::class.java)
        val ask = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent()
        Log.i(TAG, "consent requested")
        @Suppress("DEPRECATION") startActivityForResult(ask, CONSENT)
    }

    @Deprecated("platform API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CONSENT) return
        val endpoint = selected
        selected = null
        if (resultCode != RESULT_OK || data == null || endpoint == null) {
            Log.i(TAG, "consent denied: nothing captured")
            status.text = "Screen capture was refused"
            return
        }
        Log.i(TAG, "consent granted")
        if (intent.getIntExtra("capturePort", 0) > 0) animate() else status.text = "Projecting"
        ProjectionService.start(this, endpoint, resultCode, data)
    }

    /**
     * Bench only. A virtual display renders when the screen changes, so a still screen yields almost no encoder
     * frames. A counter redrawn every 33 ms gives the real encoder a steady 30 fps of content.
     */
    private fun animate() {
        val view = TextView(this).apply { textSize = 64f; gravity = Gravity.CENTER }
        setContentView(view)
        var n = 0
        view.post(object : Runnable {
            override fun run() {
                if (isDestroyed) return
                n++
                view.text = "frame $n"
                view.setBackgroundColor(Color.rgb(n * 7 % 256, n * 13 % 256, n * 29 % 256))
                view.postDelayed(this, 33)
            }
        })
    }

    override fun onDestroy() {
        permissionReceiver?.let(::unregisterReceiver)
        discovery?.close()
        session?.close()
        session?.diagnostics()?.let { Log.i(TAG, "diagnostics $it") }
        super.onDestroy()
    }

    private companion object {
        const val CONSENT = 35
        const val PERMISSIONS = 36
        const val USB_PERMISSION = "carlinkpro.example.USB_PERMISSION"
    }
}

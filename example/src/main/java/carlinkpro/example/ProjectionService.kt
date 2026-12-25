package carlinkpro.example

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.Log
import carlinkpro.sdk.*

/**
 * The foreground service Android requires for screen capture. It goes to the foreground with type mediaProjection
 * after the user's consent, hands the projection to [ScreenCapture] and stops itself when the session ends.
 */
class ProjectionService : Service() {
    private var session: ProjectionSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val endpoint = next.also { next = null }
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>("data")
        if (endpoint == null || data == null) { stopSelf(); return START_NOT_STICKY }
        session?.close() // One head unit at a time.
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra("code", 0), data)
        val audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        session = ScreenCapture(projection, resources.displayMetrics.densityDpi, playback = audio).start(endpoint, object : Listener {
            override fun onEvent(event: Event) {
                Log.i(TAG, "capture event ${event.phase} attempt ${event.attempt} ${event.reason ?: ""}")
                if (event.phase == Phase.CLOSED) stopSelf(startId)
            }
            override fun onStream(output: Output) { Log.i(TAG, "capture stream ${output.format}") }
            override fun onTouch(touch: Touch) {
                // Map the touch to your content and deliver it to your own views. The SDK never injects global input.
                Log.i(TAG, "touch ${touch.fit(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)}")
            }
        })
        Log.i(TAG, "capture started")
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("projection", "Projection", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, ProjectionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "projection").setContentTitle("Projecting to the head unit")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }

    override fun onDestroy() {
        session?.close()
        session?.diagnostics()?.let { Log.i(TAG, "capture diagnostics $it") }
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"

        /** An endpoint is a live object, not data, so it is handed over inside the process. */
        private var next: Endpoint? = null

        fun start(context: Context, endpoint: Endpoint, code: Int, data: Intent) {
            next = endpoint
            context.startForegroundService(Intent(context, ProjectionService::class.java).putExtra("code", code).putExtra("data", data))
        }
    }
}

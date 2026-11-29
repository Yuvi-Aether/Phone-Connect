package application.phoneconnect.control

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import application.phoneconnect.MainActivity
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.R
import application.phoneconnect.connection.Controller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Each service session consumes exactly one fresh Android screen-capture consent token. */
class ScreenCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var capture: ScreenCapture? = null
    private var peer: String? = null
    private var controller: Controller? = null
    private var stopping = false

    @Volatile
    private var sessionId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when {
            intent?.action == STOP -> stopSelf()
            capture != null || stopping -> Unit
            else -> startCapture(intent)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent?) {
        val current = (application as PhoneConnectApplication).startup.getOrNull()
        val recipient = intent?.getStringExtra(PEER)
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, CONSENT, Intent::class.java) }
        if (current == null || recipient == null || consent == null) {
            stopSelf()
            return
        }
        val request = intent.getStringExtra(REQUEST)
        if (!current.state.value.canStartCapture(recipient, RemoteFeature.Screen, request)) {
            stopSelf()
            return
        }
        controller = current
        peer = recipient
        sessionId = request
        try {
            showForeground()
            capture =
                ScreenCapture(this, { sessionId }) { bytes, session ->
                    current.sendScreenFrame(recipient, bytes, session)
                }
            checkNotNull(capture).start(consent)
            current.startScreen(recipient)
            sessionId =
                checkNotNull(
                    current.state.value
                        .remoteSession(recipient, RemoteFeature.Screen)
                        ?.takeIf { it.phase == RemotePhase.Active }
                        ?.id,
                ) { "Screen sharing session expired" }
            scope.launch {
                current.state.collect { state ->
                    if (recipient !in state.remotePeers ||
                        !state.isRemoteSessionActive(recipient, RemoteFeature.Screen, sessionId)
                    ) {
                        stopSelf()
                    }
                }
            }
        } catch (_: Exception) {
            current.reportError("Screen sharing could not start. Open Screen and approve a new capture session.")
            stopSelf()
        }
    }

    private fun showForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Phone screen sharing", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, ScreenCaptureService::class.java).setAction(STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val open =
            PendingIntent.getActivity(
                this,
                1,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_connection)
                .setContentTitle("Phone screen sharing active")
                .setContentText("Your screen is visible on your paired PC.")
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(R.drawable.ic_connection, "Stop sharing", stop)
                .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        capture?.onConfigurationChanged()
    }

    override fun onDestroy() {
        stopping = true
        capture?.close()
        capture = null
        peer?.let { id ->
            if (controller
                    ?.state
                    ?.value
                    ?.remoteSession(id, RemoteFeature.Screen)
                    ?.let { it.id == sessionId } == true
            ) {
                controller?.stopRemote(id, RemoteFeature.Screen)
            }
        }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "screen_sharing"
        private const val NOTIFICATION = 1002
        private const val PEER = "peer"
        private const val CONSENT = "consent"
        private const val REQUEST = "request"
        private const val STOP = "stop"
        private const val MAX_CAPTURE_EDGE = 960.0

        internal fun captureSize(
            width: Int,
            height: Int,
        ): Pair<Int, Int> {
            val scale = minOf(1.0, MAX_CAPTURE_EDGE / maxOf(width, height))
            return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
        }

        fun start(
            context: Context,
            peer: String,
            consent: Intent,
            request: String?,
        ) {
            val intent =
                Intent(context, ScreenCaptureService::class.java)
                    .putExtra(PEER, peer)
                    .putExtra(CONSENT, consent)
                    .putExtra(REQUEST, request)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

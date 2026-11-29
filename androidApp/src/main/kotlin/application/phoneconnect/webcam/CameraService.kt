package application.phoneconnect.webcam

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import application.phoneconnect.MainActivity
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.R
import application.phoneconnect.connection.Controller
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.canStartCapture
import application.phoneconnect.control.isRemoteSessionActive
import application.phoneconnect.control.remoteSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class CameraService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: Controller? = null
    private var peer: String? = null
    private var sessionId: String? = null
    private var capture: CameraCapture? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when {
            intent?.action == STOP -> {
                stopSelf()
            }

            peer != null -> {
                controller?.reportError(
                    "Finish stopping the current webcam before starting another camera.",
                )
            }

            else -> {
                startCapture(intent)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent?) {
        val current = (application as PhoneConnectApplication).startup.getOrNull()
        val recipient = intent?.getStringExtra(PEER)
        if (current == null || recipient == null) {
            stopSelf()
            return
        }
        val request = intent.getStringExtra(REQUEST)
        if (!current.state.value.canStartCapture(recipient, RemoteFeature.Webcam, request)) {
            stopSelf()
            return
        }
        controller = current
        peer = recipient
        sessionId = request
        try {
            showForeground()
            current.startWebcam(recipient)
            val activeId =
                checkNotNull(
                    current.state.value
                        .remoteSession(recipient, RemoteFeature.Webcam)
                        ?.id,
                ) {
                    "Camera session expired"
                }
            sessionId = activeId
            capture = CameraCapture(this, current, recipient, activeId, ::fail)
            current.setWebcamCamera(intent.getBooleanExtra(FRONT, true))
            checkNotNull(capture).start()
            scope.launch {
                current.state
                    .map { state ->
                        state.isRemoteSessionActive(recipient, RemoteFeature.Webcam, sessionId) to
                            state.webcamFrontCamera
                    }.distinctUntilChanged()
                    .collect { (active, _) ->
                        if (!active) stopSelf() else capture?.refresh()
                    }
            }
        } catch (_: Exception) {
            fail()
        }
    }

    private fun showForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Phone webcam", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, CameraService::class.java).setAction(STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_connection)
                .setContentTitle("Phone webcam active")
                .setContentText("Your camera is shared with your paired PC.")
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .addAction(R.drawable.ic_connection, "Stop webcam", stop)
                .build()
        ServiceCompat.startForeground(this, NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
    }

    private fun fail() {
        Handler(mainLooper).post {
            controller?.reportError(
                "Camera unavailable. Check camera permission, close other camera apps, and try again.",
            )
            stopSelf()
        }
    }

    override fun onDestroy() {
        capture?.close()
        peer?.let { id ->
            if (controller
                    ?.state
                    ?.value
                    ?.remoteSession(id, RemoteFeature.Webcam)
                    ?.let { it.id == sessionId } == true
            ) {
                controller?.stopRemote(id, RemoteFeature.Webcam)
            }
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "phone_connect_webcam"
        private const val NOTIFICATION = 1003
        private const val STOP = "stop_webcam"
        private const val PEER = "peer"
        private const val REQUEST = "request"
        private const val FRONT = "front"

        fun start(
            context: Context,
            peer: String,
            front: Boolean,
            request: String?,
        ) {
            val intent =
                Intent(context, CameraService::class.java)
                    .putExtra(PEER, peer)
                    .putExtra(FRONT, front)
                    .putExtra(REQUEST, request)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

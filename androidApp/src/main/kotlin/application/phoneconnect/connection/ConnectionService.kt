package application.phoneconnect.connection

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import application.phoneconnect.MainActivity
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.R
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.pairing.PairingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun PairingState.needsConnectionService(): Boolean =
    busy || connections.any { it.status == ConnectionStatus.Connected }

/** Keeps an explicitly started connection alive when the user switches to another app. */
class ConnectionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitor: Job? = null
    private var controller: Controller? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "Device connection",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val current = (application as PhoneConnectApplication).startup.getOrNull()
        controller = current
        if (current == null || intent?.action == DISCONNECT) {
            disconnectDevices()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val status = notificationState(current.state.value)
            val notification = notification(status.text, status.canDisconnect)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION, notification)
            }
        } catch (_: RuntimeException) {
            current.reportError("Background connection unavailable. Keep Phone Connect open and reconnect.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitor == null) {
            monitor =
                scope.launch {
                    current.state.map(::notificationState).distinctUntilChanged().collect { status ->
                        if (!status.active) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        } else if (Build.VERSION.SDK_INT < 33 ||
                            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            getSystemService(NotificationManager::class.java).notify(
                                NOTIFICATION,
                                notification(status.text, status.canDisconnect),
                            )
                        }
                    }
                }
        }
        return START_NOT_STICKY
    }

    private fun notificationState(state: PairingState): ConnectionNotification {
        val peers =
            state.connections.filter { it.status == ConnectionStatus.Connected }.map { connection ->
                state.trustedDevices
                    .find { it.identity.id == connection.deviceId }
                    ?.identity
                    ?.name
                    ?: "device"
            }
        val sharing =
            state.remoteSessions
                .filter { it.phase == RemotePhase.Active }
                .map {
                    when (it.feature) {
                        RemoteFeature.Control -> "PC control active"
                        RemoteFeature.GameMode -> "GameMode active"
                        else -> "Screen sharing active"
                    }
                }.distinct()
                .joinToString(" · ")
        val connection =
            if (peers.isEmpty()) "Connecting to your device…" else "Connected to ${peers.joinToString()}"
        return ConnectionNotification(
            state.needsConnectionService(),
            if (sharing.isEmpty()) connection else "$sharing · $connection",
            peers.isNotEmpty(),
        )
    }

    private fun notification(
        text: String,
        canDisconnect: Boolean,
    ): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val builder = NotificationCompat.Builder(this, CHANNEL)
        builder
            .setSmallIcon(R.drawable.ic_connection)
            .setColor(getColor(R.color.notification_icon_color))
            .setContentTitle("Phone Connect")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (canDisconnect) {
            val disconnect =
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, ConnectionService::class.java).setAction(DISCONNECT),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            builder.addAction(R.drawable.ic_connection, "Disconnect", disconnect)
        }
        return builder.build()
    }

    private fun disconnectDevices() {
        controller?.let { current ->
            current.state.value.connections
                .filter { it.status == ConnectionStatus.Connected }
                .forEach { current.disconnect(it.deviceId) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        disconnectDevices()
        super.onDestroy()
    }

    private data class ConnectionNotification(
        val active: Boolean,
        val text: String,
        val canDisconnect: Boolean,
    )

    companion object {
        private const val CHANNEL = "device_connection"
        private const val NOTIFICATION = 1001
        private const val DISCONNECT = "application.phoneconnect.DISCONNECT"

        /** Call only while an Activity is resumed, following the user's connection action. */
        internal fun start(context: Context) {
            val intent = Intent(context, ConnectionService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

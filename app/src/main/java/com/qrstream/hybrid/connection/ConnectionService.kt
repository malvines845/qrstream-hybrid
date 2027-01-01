package com.qrstream.hybrid.connection

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import com.qrstream.hybrid.MainActivity
import com.qrstream.hybrid.R
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.transfer.SelectedFile
import com.qrstream.hybrid.transfer.TransferProgress
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHANNEL_ID = "connection"
private const val NOTIFICATION_ID = 1
private const val ACTION_STOP = "com.qrstream.hybrid.STOP"

/** Safety net so a forgotten session cannot keep the CPU awake all day. */
private const val WAKE_LOCK_LIMIT_MS = 60 * 60 * 1000L

enum class Phase { PREPARING, WAITING, CONNECTING, TRANSFERRING, DONE, FAILED, STOPPED }

data class ConnectionState(
    val status: String = "Preparing…",
    /** True when this session is over and Retry would not help. */
    val finished: Boolean = false,
    val phase: Phase = Phase.PREPARING,
    val peerName: String? = null,
    val progress: TransferProgress? = null,
    /** SystemClock.elapsedRealtime at which an unused sender gives up, or null. */
    val idleDeadline: Long? = null,
)

typealias StateUpdate = ((ConnectionState) -> ConnectionState) -> Unit

data class ConnectionRequest(
    val session: PairingPayload,
    val host: Boolean,
    /** Sender only. */
    val files: List<SelectedFile> = emptyList(),
    /** Receiver only. */
    val folder: Uri? = null,
)

/** Owns the connection, so it keeps running in the background and with the screen off. */
@RequiresApi(29)
class ConnectionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastStartId = 0

    @Suppress("DEPRECATION") // Termux holds this mode. Android 14+ usually weakens it.
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Connection", NotificationManager.IMPORTANCE_LOW)
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "qrstream:connection")
            .apply { setReferenceCounted(false) }
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "qrstream:connection")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) {
            stop()
            // A running attempt stops the service itself once its cleanup is done.
            if (job?.isCompleted != false) stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(
            NOTIFICATION_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        val current = target
        if (current == null) {
            // Stopped before this call arrived.
            if (job?.isCompleted != false) stopSelf(startId)
        } else {
            wakeLock?.acquire(WAKE_LOCK_LIMIT_MS)
            wifiLock?.acquire()
            attempt(current)
        }
        return START_NOT_STICKY
    }

    /** Swiped from recents: leave the group instead of leaving it behind in the system. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        stop()
    }

    override fun onDestroy() {
        job?.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    /** Attempts never overlap: each one waits for the previous cleanup. */
    private fun attempt(request: ConnectionRequest) {
        val previous = job
        previous?.cancel()
        val next = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext.job
            try {
                withContext(NonCancellable) { previous?.join() }
                ensureActive()
                val summary = WifiDirect(applicationContext).connect(request) { change ->
                    // Also called from I/O threads: a stopped attempt must not change the state.
                    _state.update { old -> if (self.isActive) change(old) else old }
                }
                ensureActive()
                _state.update {
                    it.copy(status = summary, finished = true, phase = Phase.DONE, idleDeadline = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SenderGoneException) {
                ensureActive()
                _state.update {
                    it.copy(
                        status = "Sender disconnected. Scan the QR code now on the sender's phone.",
                        finished = true,
                        phase = Phase.FAILED,
                        idleDeadline = null,
                    )
                }
            } catch (e: Exception) {
                ensureActive()
                _state.update {
                    it.copy(
                        status = "Failed: ${e.message}. Press Retry.",
                        phase = Phase.FAILED,
                        idleDeadline = null,
                    )
                }
            } finally {
                // A newer attempt keeps the service; otherwise this one ends it.
                if (job === self) stopSelf(lastStartId)
            }
        }
        job = next
        next.start()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ConnectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_close),
            "Stop",
            stopIntent,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qr)
            .setContentTitle("QRStream Hybrid")
            .setContentText("Connection active")
            .setContentIntent(open)
            .addAction(stopAction)
            .setOngoing(true)
            .build()
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var job: Job? = null
        private var target: ConnectionRequest? = null

        private val _state = MutableStateFlow(ConnectionState())
        val state = _state.asStateFlow()

        /** The session the user asked for. Stop clears it, and only a user action sets it. */
        private val _openSession = MutableStateFlow<String?>(null)
        val openSession = _openSession.asStateFlow()

        /** The session being hosted, so a recreated screen can show its QR again. */
        val hostSession: PairingPayload?
            get() = target?.takeIf { it.host }?.session

        /** Call from a user action only: creating a QR code, or accepting one. */
        fun open(sessionId: String) {
            stop()
            _openSession.value = sessionId
            _state.value = ConnectionState()
        }

        /** Ignores stopped sessions and, for example after rotation, repeated requests. */
        fun start(context: Context, request: ConnectionRequest) {
            if (request.session.sessionId != _openSession.value) return
            if (target?.session != request.session || target?.host != request.host) {
                launchService(context, request)
            }
        }

        fun retry(context: Context) {
            target?.let { launchService(context, it) }
        }

        /** Ends the session: sockets close now, and the service stops after cleanup. */
        fun stop() {
            _openSession.value = null
            target = null
            job?.cancel()
            _state.value = ConnectionState("Stopped.", finished = true, phase = Phase.STOPPED)
        }

        private fun launchService(context: Context, request: ConnectionRequest) {
            target = request
            _state.value = ConnectionState()
            try {
                context.startForegroundService(Intent(context, ConnectionService::class.java))
            } catch (e: IllegalStateException) {
                _state.value = ConnectionState("Failed: ${e.message}. Press Retry.", phase = Phase.FAILED)
            }
        }
    }
}

package com.qrstream.hybrid.connection

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.annotation.RequiresApi
import com.qrstream.hybrid.MainActivity
import com.qrstream.hybrid.R
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.transfer.SelectedFile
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CHANNEL_ID = "connection"
private const val NOTIFICATION_ID = 1

/** Safety net so a forgotten session cannot keep the CPU awake all day. */
private const val WAKE_LOCK_LIMIT_MS = 60 * 60 * 1000L

data class ConnectionState(
    val status: String = "Preparing…",
    /** True when this session is over and Retry would not help. */
    val finished: Boolean = false,
)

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
        startForeground(
            NOTIFICATION_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        val current = target
        if (current == null) {
            stopSelf(startId) // The screen was left before this call arrived.
        } else {
            wakeLock?.acquire(WAKE_LOCK_LIMIT_MS)
            wifiLock?.acquire()
            attempt(current, startId)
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
    private fun attempt(request: ConnectionRequest, startId: Int) {
        val previous = job
        previous?.cancel()
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(NonCancellable) { previous?.join() }
                ensureActive()
                val summary = WifiDirect(applicationContext).connect(request) {
                    _state.value = ConnectionState(it)
                }
                _state.value = ConnectionState(summary, finished = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SenderGoneException) {
                ensureActive()
                _state.value = ConnectionState(
                    "Sender disconnected. Scan the QR code now on the sender's phone.",
                    finished = true,
                )
            } catch (e: Exception) {
                ensureActive()
                _state.value = ConnectionState("Failed: ${e.message}. Press Retry.")
            } finally {
                stopSelf(startId) // Ignored by the system if a newer start was requested.
            }
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qr)
            .setContentTitle("QRStream Hybrid")
            .setContentText("Connection active")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var job: Job? = null
        private var target: ConnectionRequest? = null

        private val _state = MutableStateFlow(ConnectionState())
        val state = _state.asStateFlow()

        /** The session being hosted, so a recreated screen can show its QR again. */
        val hostSession: PairingPayload?
            get() = target?.takeIf { it.host }?.session

        /** Does nothing if this session was already requested, for example after rotation. */
        fun start(context: Context, request: ConnectionRequest) {
            if (target?.session != request.session || target?.host != request.host) {
                launchService(context, request)
            }
        }

        fun retry(context: Context) {
            target?.let { launchService(context, it) }
        }

        /** The cancelled attempt leaves the group first, then stops the service itself. */
        fun stop() {
            target = null
            job?.cancel()
        }

        private fun launchService(context: Context, request: ConnectionRequest) {
            target = request
            _state.value = ConnectionState()
            try {
                context.startForegroundService(Intent(context, ConnectionService::class.java))
            } catch (e: IllegalStateException) {
                _state.value = ConnectionState("Failed: ${e.message}. Press Retry.")
            }
        }
    }
}

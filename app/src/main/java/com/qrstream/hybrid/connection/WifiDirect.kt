package com.qrstream.hybrid.connection

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import androidx.annotation.RequiresApi
import com.qrstream.hybrid.pairing.PairingPayload
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The receiver lost a verified sender, so it has to scan again. */
class SenderGoneException : Exception("Sender disconnected")

/** One instance serves one attempt. The sender owns the group described by the QR session. */
@RequiresApi(29)
@SuppressLint("MissingPermission")
class WifiDirect(private val app: Context) {
    private val manager = app.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        ?: error("Wi-Fi Direct is not supported on this phone")
    private val channel = manager.initialize(app, app.mainLooper, null)
        ?: error("Could not start Wi-Fi Direct")
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var enabled = true
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION) {
                val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
            }
            changes.trySend(Unit)
        }
    }

    /** Runs until cancelled or the link fails, then removes the group before returning. */
    suspend fun connect(session: PairingPayload, host: Boolean, onStatus: (String) -> Unit) {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        app.registerReceiver(receiver, filter)
        try {
            leaveGroup()
            if (host) host(session, onStatus) else join(session, onStatus)
        } finally {
            app.unregisterReceiver(receiver)
            withContext(NonCancellable) {
                leaveGroup()
                channel.close()
            }
        }
    }

    private fun config(session: PairingPayload) = WifiP2pConfig.Builder()
        .setNetworkName("DIRECT-qs-${session.sessionId}")
        .setPassphrase(session.token)
        .build()

    private suspend fun host(session: PairingPayload, onStatus: (String) -> Unit) {
        var failure: Int? = null
        for (attempt in 1..3) {
            delay(1000)
            failure = action { manager.createGroup(channel, config(session), it) }
            if (failure == null) break
        }
        check(failure == null) { "Could not create group (code $failure). Check that Wi-Fi is on" }
        val formed = withTimeoutOrNull(10_000) {
            while (!isOwner()) awaitChange()
            true
        }
        check(formed == true) { "The group did not form" }

        val server = ServerSocket()
        try {
            server.listen()
            coroutineScope {
                onStatus("Waiting for the receiver…")
                launch {
                    var peer: Job? = null
                    while (true) {
                        val socket = acceptReceiver(server, session) ?: continue
                        // Newest verified connection wins, so a dropped receiver can come back.
                        peer?.cancel()
                        peer = launch(start = CoroutineStart.UNDISPATCHED) {
                            onStatus("Connected. Receiver verified.")
                            keepAlive(socket)
                            onStatus("Receiver disconnected. Waiting…")
                        }
                    }
                }
                while (true) {
                    awaitChange()
                    check(enabled) { "Wi-Fi Direct was turned off" }
                    check(isOwner()) { "The group was removed" }
                }
            }
        } finally {
            server.close()
        }
    }

    private suspend fun join(session: PairingPayload, onStatus: (String) -> Unit) {
        var address: InetAddress? = null
        var reason = ""
        for (attempt in 1..3) {
            onStatus("Connecting, attempt $attempt of 3…")
            delay(1500)
            val failure = action { manager.connect(channel, config(session), it) }
            if (failure == null) address = awaitOwnerAddress() else reason = " (code $failure)"
            if (address != null) break
            leaveGroup()
        }
        val socket = joinHandshake(checkNotNull(address) { "Sender not found$reason" }, session)
        socket.use {
            onStatus("Connected to the sender.")
            coroutineScope {
                var beating = true
                val heartbeat = launch(start = CoroutineStart.UNDISPATCHED) {
                    keepAlive(socket)
                    beating = false
                    changes.trySend(Unit)
                }
                while (beating && enabled && isClient()) awaitChange()
                heartbeat.cancel()
            }
        }
        delay(1000) // Lets a Wi-Fi-off broadcast arrive before blaming the sender.
        check(enabled && wifi.isWifiEnabled) { "Wi-Fi Direct was turned off" }
        throw SenderGoneException()
    }

    private suspend fun awaitOwnerAddress(): InetAddress? = withTimeoutOrNull(15_000) {
        var address: InetAddress? = null
        while (address == null) {
            val info = connectionInfo()
            if (info != null && info.groupFormed && !info.isGroupOwner) {
                address = info.groupOwnerAddress
            }
            if (address == null) awaitChange()
        }
        address
    }

    /** Cancels negotiation, removes the group, and waits until the system reports it gone. */
    private suspend fun leaveGroup() {
        withTimeoutOrNull(5000) {
            action { manager.cancelConnect(channel, it) }
            action { manager.removeGroup(channel, it) }
            while (connectionInfo()?.groupFormed == true) delay(300)
        }
    }

    /** Wakes on a broadcast, or after two seconds in case one was missed. */
    private suspend fun awaitChange() {
        withTimeoutOrNull(2000) { changes.receive() }
    }

    private suspend fun isOwner(): Boolean {
        val info = connectionInfo()
        return info != null && info.groupFormed && info.isGroupOwner
    }

    private suspend fun isClient(): Boolean {
        val info = connectionInfo()
        return info != null && info.groupFormed && !info.isGroupOwner
    }

    private suspend fun connectionInfo(): WifiP2pInfo? = suspendCancellableCoroutine { cont ->
        manager.requestConnectionInfo(channel) { cont.resume(it) }
    }

    /** Returns null on success, otherwise the framework's failure code. */
    private suspend fun action(start: (WifiP2pManager.ActionListener) -> Unit): Int? =
        suspendCancellableCoroutine { cont ->
            start(object : WifiP2pManager.ActionListener {
                override fun onSuccess() = cont.resume(null)
                override fun onFailure(reason: Int) = cont.resume(reason)
            })
        }
}

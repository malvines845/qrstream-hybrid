package com.qrstream.hybrid.connection

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.transfer.ConnectionLostException
import com.qrstream.hybrid.transfer.TransferProgress
import com.qrstream.hybrid.transfer.acknowledge
import com.qrstream.hybrid.transfer.receiveFiles
import com.qrstream.hybrid.transfer.sendFiles
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val GROUP_PREFIX = "DIRECT-qs-"
internal const val IDLE_LIMIT_MS = 3 * 60 * 1000L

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
    @Volatile private var delivered = false
    @Volatile private var saved = false
    private var peer: Job? = null
    private var lastReceiver = 0L
    private var update: StateUpdate = {}
    /** A create or join request whose group has not been seen yet. */
    private var pendingCreate = false
    private var pendingJoin = false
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

    /** Moves the files, then removes the group. Returns a summary once they have all arrived. */
    suspend fun connect(request: ConnectionRequest, update: StateUpdate): String {
        this.update = update
        val onStatus: (String) -> Unit = { text -> update { it.copy(status = text) } }
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        app.registerReceiver(receiver, filter)
        try {
            return coroutineScope {
                var completed = false
                // Stop takes the link down at once, even while a storage call still blocks.
                val onStop = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!completed) {
                            withContext(NonCancellable) {
                                delay(300) // Lets the closing sockets say goodbye first.
                                leaveOwnGroup()
                            }
                        }
                    }
                }
                clearOldGroup()
                val summary =
                    if (request.host) host(request, onStatus) else join(request, onStatus)
                completed = true
                onStop.cancel()
                summary
            }
        } finally {
            app.unregisterReceiver(receiver)
            withContext(NonCancellable) {
                leaveOwnGroup()
                channel.close()
            }
        }
    }

    private fun config(session: PairingPayload) = WifiP2pConfig.Builder()
        .setNetworkName(GROUP_PREFIX + session.sessionId)
        .setPassphrase(session.token)
        .build()

    private suspend fun host(request: ConnectionRequest, onStatus: (String) -> Unit): String {
        val session = request.session
        var failure: Int? = null
        for (attempt in 1..3) {
            delay(1000)
            pendingCreate = true
            failure = action { manager.createGroup(channel, config(session), it) }
            if (failure == null) break
            pendingCreate = false
        }
        check(failure == null) { "Could not create group (code $failure). Check that Wi-Fi is on" }
        val formed = withTimeoutOrNull(10_000) {
            while (!isOwner()) awaitChange()
            true
        }
        check(formed == true) { "The group did not form" }
        pendingCreate = false

        val server = ServerSocket()
        try {
            server.listen()
            coroutineScope {
                waitForReceiver("Waiting for receiver…")
                val acceptor = launch { serve(server, request) }
                while (!delivered) {
                    awaitChange()
                    check(delivered || enabled) { "Wi-Fi Direct was turned off" }
                    check(delivered || isOwner()) { "The group was removed" }
                    val now = SystemClock.elapsedRealtime()
                    if (peer?.isActive == true) lastReceiver = now
                    check(delivered || now - lastReceiver < IDLE_LIMIT_MS) {
                        "No receiver for 3 minutes"
                    }
                }
                acceptor.cancel()
            }
        } finally {
            server.close()
        }
        return "Sent ${request.files.size} file(s)."
    }

    /** Accepts until cancelled. The newest heartbeat connection owns the transfer. */
    private suspend fun serve(
        server: ServerSocket,
        request: ConnectionRequest,
    ): Unit = coroutineScope {
        var transfer: Job? = null
        while (true) {
            val client = acceptReceiver(server, request.session) ?: continue
            if (!client.isData) {
                // A dropped receiver reconnects here, replacing what it had before.
                transfer?.cancel()
                peer?.cancel()
                peer = launch(start = CoroutineStart.UNDISPATCHED) {
                    update {
                        it.copy(
                            status = "Receiver connected",
                            phase = Phase.CONNECTING,
                            peerName = client.name,
                            progress = null,
                            idleDeadline = null,
                        )
                    }
                    keepAlive(client.socket)
                    transfer?.cancelAndJoin()
                    if (!delivered) waitForReceiver("Receiver disconnected. Waiting…")
                }
            } else if (peer?.isActive != true) {
                client.socket.close()
            } else {
                transfer?.cancel()
                transfer = launch(start = CoroutineStart.UNDISPATCHED) {
                    val self = coroutineContext.job
                    client.socket.use { socket ->
                        try {
                            closingOnCancel(socket) {
                                sendFiles(socket, app.contentResolver, request.files) {
                                    if (self.isActive) showProgress(it)
                                }
                                delivered = true
                                changes.trySend(Unit)
                            }
                        } catch (e: IOException) {
                            ensureActive()
                            waitForReceiver("Transfer interrupted. Waiting for the receiver…")
                            // The receiver is still connected, so the idle countdown has not begun.
                            update { it.copy(idleDeadline = null) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun join(request: ConnectionRequest, onStatus: (String) -> Unit): String {
        val session = request.session
        var address: InetAddress? = null
        var reason = ""
        for (attempt in 1..3) {
            update {
                it.copy(
                    status = "Connecting, attempt $attempt of 3…",
                    phase = Phase.CONNECTING,
                    peerName = session.senderName,
                )
            }
            delay(1500)
            pendingJoin = true
            val failure = action { manager.connect(channel, config(session), it) }
            if (failure == null) {
                address = awaitOwnerAddress()
            } else {
                pendingJoin = false // Nothing of ours to cancel.
                reason = " (code $failure)"
            }
            if (address != null) break
            leaveOwnGroup()
        }
        pendingJoin = false
        val owner = checkNotNull(address) { "Sender not found$reason" }
        val folder = checkNotNull(request.folder) { "No destination folder" }
        val control = joinHandshake(owner, session, CHANNEL_CONTROL)
        control.use {
            onStatus("Connected to the sender.")
            coroutineScope {
                var beating = true
                var receiving = true
                val heartbeat = launch(start = CoroutineStart.UNDISPATCHED) {
                    keepAlive(control)
                    beating = false
                    changes.trySend(Unit)
                }
                val transfer = launch {
                    try {
                        receive(owner, session, folder)
                    } catch (e: ConnectionLostException) {
                        beating = false // Same outcome as a silent heartbeat.
                    }
                    receiving = false
                    changes.trySend(Unit)
                }
                while (receiving && beating && enabled && isClient()) awaitChange()
                if (!saved) transfer.cancel()
                transfer.join() // The heartbeat must outlive the acknowledgement.
                heartbeat.cancel()
            }
        }
        if (saved) return "Saved ${session.fileCount} file(s) to the chosen folder."
        delay(1000) // Lets a Wi-Fi-off broadcast arrive before blaming the sender.
        check(enabled && wifi.isWifiEnabled) { "Wi-Fi Direct was turned off" }
        throw SenderGoneException()
    }

    private suspend fun receive(
        owner: InetAddress,
        session: PairingPayload,
        folder: Uri,
    ) {
        val data = try {
            joinHandshake(owner, session, CHANNEL_DATA)
        } catch (e: IOException) {
            throw ConnectionLostException(e)
        }
        data.use { socket ->
            closingOnCancel(socket) {
                receiveFiles(socket, app.contentResolver, folder, session, ::showProgress)
                saved = true
                acknowledge(socket, session.fileCount)
            }
        }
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

    private fun showProgress(progress: TransferProgress) {
        update {
            it.copy(status = "Transferring…", phase = Phase.TRANSFERRING, progress = progress)
        }
    }

    /** Puts the sender back on the QR screen and restarts the three-minute countdown. */
    private fun waitForReceiver(message: String) {
        lastReceiver = SystemClock.elapsedRealtime()
        update {
            it.copy(
                status = message,
                phase = Phase.WAITING,
                progress = null,
                idleDeadline = lastReceiver + IDLE_LIMIT_MS,
            )
        }
    }

    /** Removes a leftover of our own, then refuses to start over somebody else's group. */
    private suspend fun clearOldGroup() {
        leaveOwnGroup()
        val free = withTimeoutOrNull(3000) {
            while (connectionInfo()?.groupFormed == true) delay(300)
            true
        }
        check(free == true) { "Another app is using Wi-Fi Direct. Disconnect it or toggle Wi-Fi" }
    }

    /** Leaves only a group made by QRStream. Anyone else's Wi-Fi Direct group is left alone. */
    private suspend fun leaveOwnGroup() {
        withTimeoutOrNull(6000) {
            if (pendingJoin) action { manager.cancelConnect(channel, it) }
            // A request still in flight can produce its group a moment later, so keep looking.
            var clear = if (pendingJoin || pendingCreate) 10 else 1
            while (clear > 0) {
                if (groupInfo()?.networkName?.startsWith(GROUP_PREFIX) == true) {
                    action { manager.removeGroup(channel, it) }
                } else {
                    clear--
                }
                if (clear > 0) delay(300)
            }
        }
        pendingJoin = false
        pendingCreate = false
    }

    private suspend fun groupInfo(): WifiP2pGroup? = suspendCancellableCoroutine { cont ->
        manager.requestGroupInfo(channel) { cont.resume(it) }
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

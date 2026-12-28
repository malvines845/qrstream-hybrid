package com.qrstream.hybrid.connection

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import androidx.annotation.RequiresApi
import com.qrstream.hybrid.pairing.PairingPayload
import java.net.InetAddress
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/** The sender owns the group. Its name and passphrase come from the QR session. */
@RequiresApi(29)
@SuppressLint("MissingPermission")
class WifiDirect(context: Context) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        ?: error("Wi-Fi Direct is not supported on this phone")
    private val channel = manager.initialize(context, context.mainLooper, null)
        ?: error("Could not start Wi-Fi Direct")

    private fun config(session: PairingPayload) = WifiP2pConfig.Builder()
        .setNetworkName("DIRECT-qs-${session.sessionId}")
        .setPassphrase(session.token)
        .build()

    suspend fun host(session: PairingPayload, onStatus: (String) -> Unit) {
        action { manager.removeGroup(channel, it) }
        var failure: Int? = null
        for (attempt in 1..3) {
            delay(1000)
            failure = action { manager.createGroup(channel, config(session), it) }
            if (failure == null) break
        }
        check(failure == null) { "Could not create group (code $failure)" }
        onStatus("Waiting for the receiver…")
        hostHandshake(session)
        onStatus("Connected. Receiver verified.")
    }

    suspend fun join(session: PairingPayload, onStatus: (String) -> Unit) {
        action { manager.removeGroup(channel, it) }
        var address: InetAddress? = null
        for (attempt in 1..3) {
            onStatus("Connecting, attempt $attempt of 3…")
            delay(1500)
            if (action { manager.connect(channel, config(session), it) } == null) {
                address = awaitOwnerAddress()
            }
            if (address != null) break
            action { manager.cancelConnect(channel, it) }
        }
        joinHandshake(checkNotNull(address) { "Sender not found" }, session)
        onStatus("Connected to the sender.")
    }

    fun close() {
        manager.cancelConnect(channel, null)
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = channel.close()
            override fun onFailure(reason: Int) = channel.close()
        })
    }

    private suspend fun awaitOwnerAddress(): InetAddress? {
        repeat(15) {
            val info = connectionInfo()
            if (info != null && info.groupFormed && !info.isGroupOwner) {
                return info.groupOwnerAddress
            }
            delay(1000)
        }
        return null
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

package com.qrstream.hybrid.connection

import android.os.Build
import com.qrstream.hybrid.pairing.PairingPayload
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PORT = 47531
private const val MAGIC = 0x51525354
internal const val CHANNEL_CONTROL = 0
internal const val CHANNEL_DATA = 1
private const val HEARTBEAT = 0x48
private const val HEARTBEAT_INTERVAL_MS = 2000L
private const val HEARTBEAT_TIMEOUT_MS = 7000

/** Runs blocking socket work. Cancelling the caller closes the socket, which unblocks the work. */
internal suspend fun <T> closingOnCancel(resource: Closeable, block: () -> T): T = coroutineScope {
    var finished = false
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!finished) resource.close()
        }
    }
    try {
        withContext(Dispatchers.IO) { block() }
    } finally {
        finished = true
        closer.cancel()
    }
}

suspend fun ServerSocket.listen(): Unit = withContext(Dispatchers.IO) {
    reuseAddress = true
    soTimeout = 1000
    bind(InetSocketAddress(PORT))
}

/** A connection that proved it scanned the QR, for heartbeats or for file data. */
class Client(val socket: Socket, val isData: Boolean, val name: String)

/** Waits up to one second for a verified client. */
suspend fun acceptReceiver(server: ServerSocket, session: PairingPayload): Client? {
    var socket: Socket? = null
    var client: Client? = null
    try {
        withContext(Dispatchers.IO) {
            try {
                socket = server.accept()
            } catch (e: SocketTimeoutException) {
                // Nobody yet.
            }
        }
        val accepted = socket
        if (accepted != null) {
            try {
                client = closingOnCancel(accepted) { verify(accepted, session) }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
            }
        }
    } finally {
        if (client == null) socket?.close() // Also covers a Stop right after accept.
    }
    return client
}

private fun verify(socket: Socket, session: PairingPayload): Client? {
    socket.soTimeout = 5000
    val input = DataInputStream(socket.getInputStream())
    if (input.readInt() != MAGIC) return null
    val proof = input.readUTF().toByteArray()
    val kind = input.read()
    // Shown on screen only, so it is trimmed and stripped of control characters.
    val name = input.readUTF().filter { !it.isISOControl() }.toString().take(40)
        .ifBlank { "Receiver" }
    val expected = (session.sessionId + session.token).toByteArray()
    val valid = MessageDigest.isEqual(proof, expected) &&
        (kind == CHANNEL_CONTROL || kind == CHANNEL_DATA)
    socket.getOutputStream().write(if (valid) 1 else 0)
    return if (valid) Client(socket, kind == CHANNEL_DATA, name) else null
}

/** Returns the open socket once the sender has accepted the pairing. */
suspend fun joinHandshake(host: InetAddress, session: PairingPayload, kind: Int): Socket {
    var failure: IOException? = null
    repeat(10) {
        val socket = Socket()
        var accepted = false
        try {
            closingOnCancel(socket) {
                socket.connect(InetSocketAddress(host, PORT), 3000)
                socket.soTimeout = 5000
                val output = DataOutputStream(socket.getOutputStream())
                output.writeInt(MAGIC)
                output.writeUTF(session.sessionId + session.token)
                output.writeByte(kind)
                output.writeUTF(Build.MODEL.take(40))
                output.flush()
                when (socket.getInputStream().read()) {
                    1 -> Unit
                    0 -> error("Sender rejected the pairing")
                    else -> throw IOException("Sender closed the connection")
                }
            }
            accepted = true
            return socket
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            failure = e
            delay(1000)
        } finally {
            if (!accepted) socket.close()
        }
    }
    throw failure ?: IOException("Could not reach the sender")
}

/**
 * Sends one byte every two seconds and expects the same from the other phone. Returns once that
 * phone closes the socket or stays silent for seven seconds. Always closes the socket.
 */
suspend fun keepAlive(socket: Socket): Unit = coroutineScope {
    val beat = launch(Dispatchers.IO) {
        try {
            val output = socket.getOutputStream()
            while (true) {
                output.write(HEARTBEAT)
                delay(HEARTBEAT_INTERVAL_MS)
            }
        } catch (e: IOException) {
            socket.close() // Unblocks the read below.
        }
    }
    try {
        closingOnCancel(socket) {
            socket.soTimeout = HEARTBEAT_TIMEOUT_MS
            val input = socket.getInputStream()
            while (input.read() == HEARTBEAT) Unit
        }
    } catch (e: IOException) {
        ensureActive()
    } finally {
        beat.cancel()
        socket.close()
    }
}

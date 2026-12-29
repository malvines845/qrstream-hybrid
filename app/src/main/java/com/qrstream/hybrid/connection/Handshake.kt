package com.qrstream.hybrid.connection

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
private const val HEARTBEAT = 0x48
private const val HEARTBEAT_INTERVAL_MS = 2000L
private const val HEARTBEAT_TIMEOUT_MS = 7000

/** Runs blocking socket work. Cancelling the caller closes the socket, which unblocks the work. */
private suspend fun <T> closingOnCancel(resource: Closeable, block: () -> T): T = coroutineScope {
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

/** Waits up to one second for a client. Returns its open socket once it proves it scanned the QR. */
suspend fun acceptReceiver(server: ServerSocket, session: PairingPayload): Socket? {
    val socket = withContext(Dispatchers.IO) {
        try {
            server.accept()
        } catch (e: SocketTimeoutException) {
            null
        }
    } ?: return null
    var verified = false
    return try {
        verified = closingOnCancel(socket) { verify(socket, session) }
        socket.takeIf { verified }
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        null
    } finally {
        if (!verified) socket.close()
    }
}

private fun verify(socket: Socket, session: PairingPayload): Boolean {
    socket.soTimeout = 5000
    val input = DataInputStream(socket.getInputStream())
    if (input.readInt() != MAGIC) return false
    val proof = input.readUTF().toByteArray()
    val expected = (session.sessionId + session.token).toByteArray()
    val valid = MessageDigest.isEqual(proof, expected)
    socket.getOutputStream().write(if (valid) 1 else 0)
    return valid
}

/** Returns the open socket once the sender has accepted the pairing. */
suspend fun joinHandshake(host: InetAddress, session: PairingPayload): Socket {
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

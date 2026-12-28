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

/** Runs blocking socket work and closes the socket as soon as the caller is cancelled. */
private suspend fun <T> closingOnCancel(resource: Closeable, block: () -> T): T = coroutineScope {
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            resource.close()
        }
    }
    try {
        withContext(Dispatchers.IO) { block() }
    } finally {
        closer.cancel()
    }
}

suspend fun ServerSocket.listen(): Unit = withContext(Dispatchers.IO) {
    reuseAddress = true
    soTimeout = 1000
    bind(InetSocketAddress(PORT))
}

/** Waits up to one second for a client. Returns true once a client proves it scanned the QR. */
suspend fun acceptReceiver(server: ServerSocket, session: PairingPayload): Boolean {
    val socket = withContext(Dispatchers.IO) {
        try {
            server.accept()
        } catch (e: SocketTimeoutException) {
            null
        }
    } ?: return false
    return try {
        closingOnCancel(socket) { verify(socket, session) }
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        false
    } finally {
        socket.close()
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

suspend fun joinHandshake(host: InetAddress, session: PairingPayload) {
    var failure: IOException? = null
    repeat(10) {
        val socket = Socket()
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
            return
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            failure = e
            delay(1000)
        } finally {
            socket.close()
        }
    }
    throw failure ?: IOException("Could not reach the sender")
}

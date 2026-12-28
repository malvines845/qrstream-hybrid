package com.qrstream.hybrid.connection

import com.qrstream.hybrid.pairing.PairingPayload
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val PORT = 47531
private const val MAGIC = 0x51525354

suspend fun hostHandshake(session: PairingPayload): Unit = withContext(Dispatchers.IO) {
    ServerSocket().use { server ->
        server.reuseAddress = true
        server.bind(InetSocketAddress(PORT))
        server.soTimeout = 1000
        while (true) {
            ensureActive()
            val socket = try {
                server.accept()
            } catch (e: SocketTimeoutException) {
                continue
            }
            val accepted = runCatching { socket.use { verify(it, session) } }.getOrDefault(false)
            if (accepted) break
        }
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

suspend fun joinHandshake(host: InetAddress, session: PairingPayload): Unit =
    withContext(Dispatchers.IO) {
        var failure: IOException? = null
        repeat(10) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, PORT), 3000)
                    socket.soTimeout = 5000
                    val output = DataOutputStream(socket.getOutputStream())
                    output.writeInt(MAGIC)
                    output.writeUTF(session.sessionId + session.token)
                    output.flush()
                    check(socket.getInputStream().read() == 1) { "Sender rejected the pairing" }
                }
                return@withContext
            } catch (e: IOException) {
                failure = e
                delay(1000)
            }
        }
        throw failure ?: IOException("Could not reach the sender")
    }

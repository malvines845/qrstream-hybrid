package com.qrstream.hybrid.transfer

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.qrstream.hybrid.pairing.PairingPayload
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket

// Stream layout: int fileCount, then per file: UTF name, long size (-1 = unknown) and chunks of
// (int length, bytes), closed by length 0. The receiver answers with fileCount once all are saved.
private const val CHUNK = 64 * 1024
private const val END_OF_FILE = 0
private const val SENDER_FAILED = -1
private const val MAX_NAME = 80

/** The data connection died, unlike a storage or file error. */
class ConnectionLostException(cause: IOException) : Exception("Connection lost", cause)

/** A file could not be read or written. */
class TransferException(message: String) : Exception(message)

data class TransferProgress(
    val fileName: String,
    val fileSize: Long?,
    val fileNumber: Int,
    val fileCount: Int,
    /** Bytes moved across all files. */
    val doneBytes: Long,
    /** Null when a file size is unknown. */
    val totalBytes: Long?,
    val bytesPerSecond: Long,
)

/** Streams every file, then waits for the receiver to confirm. Blocking. */
fun sendFiles(
    socket: Socket,
    resolver: ContentResolver,
    files: List<SelectedFile>,
    onProgress: (TransferProgress) -> Unit,
) {
    socket.soTimeout = 0 // The heartbeat connection is what detects a dead peer.
    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), CHUNK))
    val buffer = ByteArray(CHUNK)
    val total = if (files.all { it.sizeBytes != null }) files.sumOf { it.sizeBytes ?: 0L } else null
    val meter = TransferMeter(files.size, total, onProgress)
    output.writeInt(files.size)
    files.forEachIndexed { index, file ->
        output.writeUTF(file.name.take(255))
        output.writeLong(file.sizeBytes ?: -1L)
        fun fail(): Nothing {
            output.writeInt(SENDER_FAILED)
            output.flush()
            throw TransferException("Could not read ${file.name}")
        }
        meter.startFile(index + 1, file.name, file.sizeBytes)
        val source = runCatching { resolver.openInputStream(file.uri) }.getOrNull() ?: fail()
        source.use {
            while (true) {
                val count = try {
                    source.read(buffer)
                } catch (e: Exception) {
                    fail()
                }
                if (count < 0) break
                if (count == 0) continue
                output.writeInt(count)
                output.write(buffer, 0, count)
                meter.add(count)
            }
        }
        output.writeInt(END_OF_FILE)
        output.flush()
    }
    meter.publish()
    if (DataInputStream(socket.getInputStream()).readInt() != files.size) {
        throw IOException("The receiver did not confirm")
    }
}

/** Saves every announced file into the chosen folder without overwriting. Blocking. */
fun receiveFiles(
    socket: Socket,
    resolver: ContentResolver,
    folder: Uri,
    offer: PairingPayload,
    onProgress: (TransferProgress) -> Unit,
) {
    val meter = TransferMeter(offer.fileCount, offer.totalBytes, onProgress)
    socket.soTimeout = 0
    val input = DataInputStream(BufferedInputStream(socket.getInputStream(), CHUNK))
    val parent = DocumentsContract.buildDocumentUriUsingTree(
        folder,
        DocumentsContract.getTreeDocumentId(folder),
    )
    val buffer = ByteArray(CHUNK)
    check(network { input.readInt() } == offer.fileCount) { "File count does not match the QR code" }
    var total = 0L
    repeat(offer.fileCount) { index ->
        val name = safeName(network { input.readUTF() })
        val size = network { input.readLong() }
        check(size >= -1) { "Invalid file size" }
        val document = createDocument(resolver, parent, name)
        var complete = false
        try {
            meter.startFile(index + 1, name, size.takeIf { it >= 0 })
            val output = resolver.openOutputStream(document)
                ?: throw TransferException("Could not write $name")
            var written = 0L
            output.use {
                while (true) {
                    val count = network { input.readInt() }
                    if (count == END_OF_FILE) break
                    if (count == SENDER_FAILED) {
                        throw TransferException("The sender could not read $name")
                    }
                    check(count in 1..CHUNK) { "Invalid chunk" }
                    network { input.readFully(buffer, 0, count) }
                    written += count
                    total += count
                    check(size < 0 || written <= size) { "$name is larger than announced" }
                    check(offer.totalBytes == null || total <= offer.totalBytes) {
                        "More data than the QR code announced"
                    }
                    it.write(buffer, 0, count)
                    meter.add(count)
                }
            }
            check(size < 0 || written == size) { "$name is incomplete" }
            complete = true
        } finally {
            // Until resume exists, a partial file is only clutter.
            if (!complete) runCatching { DocumentsContract.deleteDocument(resolver, document) }
        }
    }
    meter.publish()
}

/** Tells the sender everything is saved, then waits briefly so the message is not cut off. */
fun acknowledge(socket: Socket, count: Int) {
    try {
        DataOutputStream(socket.getOutputStream()).writeInt(count)
        socket.soTimeout = 3000
        socket.getInputStream().read() // Returns once the sender closes.
    } catch (e: IOException) {
        // The files are already saved, so there is nothing left to undo.
    }
}

private inline fun <T> network(block: () -> T): T =
    try {
        block()
    } catch (e: IOException) {
        throw ConnectionLostException(e)
    }

private fun createDocument(resolver: ContentResolver, parent: Uri, name: String): Uri {
    val extension = name.substringAfterLast('.', "").lowercase()
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: "application/octet-stream"
    // The provider picks a free name when this one is taken.
    return DocumentsContract.createDocument(resolver, parent, type, name)
        ?: throw TransferException("Could not create $name in that folder")
}

/** Reduces a name from the network to a plain file name that cannot leave the folder. */
private fun safeName(raw: String): String {
    val plain = raw.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
        .joinToString("")
        .trim()
        .trimStart('.')
    val dot = plain.lastIndexOf('.')
    val extension = if (dot > 0 && plain.length - dot <= 10) plain.substring(dot) else ""
    val base = plain.dropLast(extension.length).take(MAX_NAME - extension.length)
    return (base + extension).ifEmpty { "file" }
}

/** Counts bytes and reports them at most five times a second. */
private class TransferMeter(
    private val fileCount: Int,
    private val totalBytes: Long?,
    private val onProgress: (TransferProgress) -> Unit,
) {
    private var done = 0L
    private var speed = 0L
    private var markBytes = 0L
    private var markTime = SystemClock.elapsedRealtime()
    private var published = 0L
    private var name = ""
    private var size: Long? = null
    private var number = 0

    fun startFile(number: Int, name: String, size: Long?) {
        this.number = number
        this.name = name
        this.size = size
        publish()
    }

    fun add(count: Int) {
        done += count
        val now = SystemClock.elapsedRealtime()
        if (now - markTime >= 500) {
            val current = (done - markBytes) * 1000 / (now - markTime)
            speed = if (speed == 0L) current else (speed + current) / 2
            markTime = now
            markBytes = done
        }
        if (now - published >= 200) publish()
    }

    fun publish() {
        published = SystemClock.elapsedRealtime()
        onProgress(TransferProgress(name, size, number, fileCount, done, totalBytes, speed))
    }
}

package com.qrstream.hybrid.transfer

import android.content.ContentResolver
import android.net.Uri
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

/** Streams every file, then waits for the receiver to confirm. Blocking. */
fun sendFiles(
    socket: Socket,
    resolver: ContentResolver,
    files: List<SelectedFile>,
    onStatus: (String) -> Unit,
) {
    socket.soTimeout = 0 // The heartbeat connection is what detects a dead peer.
    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), CHUNK))
    val buffer = ByteArray(CHUNK)
    output.writeInt(files.size)
    files.forEachIndexed { index, file ->
        output.writeUTF(file.name.take(255))
        output.writeLong(file.sizeBytes ?: -1L)
        fun fail(): Nothing {
            output.writeInt(SENDER_FAILED)
            output.flush()
            throw TransferException("Could not read ${file.name}")
        }
        val label = "Sending ${index + 1}/${files.size}: ${file.name}"
        val progress = Progress(label, file.sizeBytes, onStatus)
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
                progress.add(count)
            }
        }
        output.writeInt(END_OF_FILE)
        output.flush()
    }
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
    onStatus: (String) -> Unit,
) {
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
            val label = "Receiving ${index + 1}/${offer.fileCount}: $name"
            val progress = Progress(label, size.takeIf { it >= 0 }, onStatus)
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
                    progress.add(count)
                }
            }
            check(size < 0 || written == size) { "$name is incomplete" }
            complete = true
        } finally {
            // Until resume exists, a partial file is only clutter.
            if (!complete) runCatching { DocumentsContract.deleteDocument(resolver, document) }
        }
    }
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

/** Reports progress only when the visible text changes. */
private class Progress(
    private val label: String,
    private val size: Long?,
    private val onStatus: (String) -> Unit,
) {
    private var done = 0L
    private var shown = ""

    init {
        add(0)
    }

    fun add(count: Int) {
        done += count
        val amount = if (size != null && size > 0) {
            "${done * 100 / size}%"
        } else {
            "${done / 1_000_000} MB"
        }
        if (amount != shown) {
            shown = amount
            onStatus("$label ($amount)")
        }
    }
}

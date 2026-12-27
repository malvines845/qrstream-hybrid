package com.qrstream.hybrid.transfer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SelectedFile(val uri: Uri, val name: String, val sizeBytes: Long?)

suspend fun ContentResolver.readSelectedFile(uri: Uri): SelectedFile? =
    withContext(Dispatchers.IO) {
        runCatching {
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            query(uri, columns, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameColumn >= 0) cursor.getString(nameColumn) else null
                val size = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
                    cursor.getLong(sizeColumn)
                } else {
                    null
                }
                SelectedFile(uri, name ?: "Unnamed file", size)
            }
        }.getOrNull()
    }

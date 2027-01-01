package com.qrstream.hybrid.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionState
import com.qrstream.hybrid.connection.Phase
import com.qrstream.hybrid.transfer.TransferProgress

@Composable
fun TransferScreen(
    title: String,
    direction: String,
    state: ConnectionState,
    notice: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val palette = LocalPalette.current
    val progress = state.progress
    val done = state.phase == Phase.DONE
    val failed = state.phase == Phase.FAILED

    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.card)
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    if (progress != null) Amounts(progress, done, failed)
                    val message =
                        notice ?: if (progress == null || failed) state.status else null
                    if (message != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (notice == null && !failed && !state.finished) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = palette.blue,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                message,
                                Modifier.weight(1f, fill = false),
                                color = if (failed) MaterialTheme.colorScheme.error else palette.muted,
                            )
                        }
                    }
                }
                HorizontalDivider(color = palette.outline)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_phone), null, tint = palette.muted)
                    Spacer(Modifier.width(12.dp))
                    Text(direction, Modifier.weight(1f), color = palette.muted)
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(palette.secondary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_wifi),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = palette.muted,
                        )
                    }
                }
            }
            if (progress != null) {
                Spacer(Modifier.height(16.dp))
                FileCard(progress, done, failed)
            }
        }
        if (onRetry != null && (notice != null || (failed && !state.finished))) {
            ActionButton(
                R.drawable.ic_retry,
                "Retry",
                onClick = onRetry,
                fill = palette.background,
                content = palette.blue,
                border = palette.outline,
            )
            Spacer(Modifier.height(12.dp))
        }
        ActionButton(
            R.drawable.ic_close,
            when {
                done -> "Done"
                state.finished -> "Close"
                else -> "Cancel"
            },
            onClick = onClose,
            fill = palette.cancel,
            content = palette.cancelText,
        )
    }
}

/** Percentage, remaining time, byte counts and the bar. */
@Composable
private fun Amounts(progress: TransferProgress, done: Boolean, failed: Boolean) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    fun readable(bytes: Long): String = Formatter.formatFileSize(context, bytes)

    val total = progress.totalBytes
    val fraction = when {
        done -> 1f
        total != null && total > 0 -> (progress.doneBytes.toFloat() / total).coerceIn(0f, 1f)
        else -> null
    }
    val counted = if (total != null) {
        "${readable(progress.doneBytes)} of ${readable(total)}"
    } else {
        readable(progress.doneBytes)
    }
    val speed = progress.bytesPerSecond
    val detail = when {
        done -> "Completed, $counted"
        failed -> "Stopped, $counted"
        speed <= 0 -> counted
        total == null -> "$counted (${readable(speed)}/s)"
        else -> {
            val left = duration((total - progress.doneBytes).coerceAtLeast(0L) / speed)
            "$left remaining, $counted (${readable(speed)}/s)"
        }
    }

    Text(
        if (fraction != null) "${(fraction * 100).toInt()}%" else readable(progress.doneBytes),
        style = MaterialTheme.typography.displayMedium,
        color = palette.text,
    )
    Text(detail, style = MaterialTheme.typography.bodyMedium, color = palette.blue)
    Spacer(Modifier.height(14.dp))
    val bar = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
    if (fraction == null) {
        LinearProgressIndicator(modifier = bar, color = palette.blue, trackColor = palette.outline)
    } else {
        Box(bar.background(palette.outline)) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.blue)
            )
        }
    }
}

@Composable
private fun FileCard(progress: TransferProgress, done: Boolean, failed: Boolean) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val extension = progress.fileName.substringAfterLast('.', "").lowercase()
    val archive = extension in setOf("zip", "rar", "7z", "tar", "gz")
    val word = when {
        done -> "Completed"
        failed -> "Stopped"
        else -> "Transferring…"
    }
    val count = if (progress.fileCount > 1) {
        " (${progress.fileNumber} of ${progress.fileCount})"
    } else {
        ""
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.card)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(palette.secondary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (archive) R.drawable.ic_archive else R.drawable.ic_file),
                contentDescription = null,
                tint = palette.muted,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                progress.fileName,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(word + count, style = MaterialTheme.typography.bodySmall, color = palette.pastel)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            progress.fileSize?.let { Formatter.formatFileSize(context, it) } ?: "Unknown",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
    }
}

private fun duration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
}

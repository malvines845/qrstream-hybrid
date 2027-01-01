package com.qrstream.hybrid.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionRequest
import com.qrstream.hybrid.connection.ConnectionService
import com.qrstream.hybrid.connection.Phase

@Composable
fun SendScreen(onBack: () -> Unit, viewModel: SendViewModel = viewModel()) {
    val files by viewModel.files.collectAsState()
    val failedCount by viewModel.failedCount.collectAsState()
    val context = LocalContext.current
    val palette = LocalPalette.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.add(uris)
    }

    val session by viewModel.session.collectAsState()
    val current = session
    if (current != null) {
        val link = rememberLink(ConnectionRequest(current, host = true, files = files))
        val state by ConnectionService.state.collectAsState()
        if (state.phase == Phase.TRANSFERRING || state.phase == Phase.DONE) {
            TransferScreen(
                title = "Transferring",
                direction = "Sending to ${state.peerName ?: "the receiver"}",
                state = state,
                notice = null,
                onBack = onBack,
                onRetry = null,
                onClose = viewModel::cancelSession,
            )
        } else {
            PairingQr(current, state, link, onBack = onBack, onCancel = viewModel::cancelSession)
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Send Files", onBack)
        LazyColumn(Modifier.weight(1f)) {
            if (files.isEmpty()) {
                item {
                    Text(
                        "Select the files you want to send.",
                        Modifier.padding(vertical = 16.dp),
                        color = palette.muted,
                    )
                }
            }
            items(files, key = { it.uri.toString() }) { file ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name)
                        Text(
                            file.sizeBytes?.let { Formatter.formatFileSize(context, it) }
                                ?: "Unknown size",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                        )
                    }
                    TextButton(onClick = { viewModel.remove(file) }) {
                        ButtonLabel(R.drawable.ic_close, "Remove")
                    }
                }
                HorizontalDivider(color = palette.outline)
            }
        }
        if (failedCount > 0) {
            Text(
                "Could not read $failedCount file(s). Try selecting them again.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        ActionButton(
            R.drawable.ic_folder,
            "Select files",
            onClick = { picker.launch(arrayOf("*/*")) },
        )
        Spacer(Modifier.height(12.dp))
        ActionButton(
            R.drawable.ic_qr,
            "Generate pairing QR",
            onClick = viewModel::createSession,
            fill = palette.blue,
            content = Color.White,
            enabled = files.isNotEmpty(),
        )
    }
}

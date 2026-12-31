package com.qrstream.hybrid.ui

import android.text.format.Formatter
import com.qrstream.hybrid.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun SendScreen(viewModel: SendViewModel = viewModel()) {
    val files by viewModel.files.collectAsState()
    val failedCount by viewModel.failedCount.collectAsState()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.add(uris)
    }

    val session by viewModel.session.collectAsState()
    val current = session
    if (current != null) {
        PairingQr(current, files, onCancel = viewModel::cancelSession)
        return
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            if (files.isEmpty()) {
                item { Text("Select the files you want to send.") }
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
                        )
                    }
                    TextButton(onClick = { viewModel.remove(file) }) { ButtonLabel(R.drawable.ic_close, "Remove") }
                }
                HorizontalDivider()
            }
        }
        if (failedCount > 0) {
            Text(
                "Could not read $failedCount file(s). Try selecting them again.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedButton(
            onClick = { picker.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth(),
        ) { ButtonLabel(R.drawable.ic_folder, "Select files") }
        Button(onClick = viewModel::createSession, enabled = files.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            ButtonLabel(R.drawable.ic_qr, "Generate pairing QR")
        }
    }
}

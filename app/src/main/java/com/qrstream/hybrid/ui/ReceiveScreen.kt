package com.qrstream.hybrid.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionRequest
import com.qrstream.hybrid.connection.ConnectionService
import com.qrstream.hybrid.pairing.PairingPayload

@Composable
fun ReceiveScreen() {
    val context = LocalContext.current
    var scanned by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraDenied by rememberSaveable { mutableStateOf(false) }
    var accepted by rememberSaveable { mutableStateOf(false) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        cameraDenied =
            result.originalIntent?.hasExtra(Intents.Scan.MISSING_CAMERA_PERMISSION) == true
        result.contents?.let {
            ConnectionService.stop()
            scanned = it
            accepted = false
        }
    }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val picked = scanned?.let { PairingPayload.parse(it) }
        if (uri != null && picked != null) {
            folder = uri.toString()
            ConnectionService.open(picked.sessionId)
            accepted = true
        }
    }
    val offer = scanned?.let { PairingPayload.parse(it) }
    val openSession by ConnectionService.openSession.collectAsState()
    val state by ConnectionService.state.collectAsState()
    // Stopped from the notification, or the app process restarted: forget the old offer.
    LaunchedEffect(openSession, accepted) {
        if (accepted && ConnectionService.openSession.value != offer?.sessionId) {
            accepted = false
            scanned = null
        }
    }
    val running = accepted && offer?.sessionId == openSession && !state.finished

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (offer != null) {
            val total = offer.totalBytes?.let { Formatter.formatFileSize(context, it) }
            Text("Sender: ${offer.senderName}")
            Text("Files: ${offer.fileCount}")
            Text("Total size: ${total ?: "Unknown"}")
            Spacer(Modifier.height(16.dp))
            val destination = folder
            if (accepted && destination != null) {
                ConnectionStatus(
                    ConnectionRequest(offer, host = false, folder = Uri.parse(destination))
                )
            } else {
                Text("Pick or create a subfolder. Android does not allow the Download folder itself.")
                Button(onClick = { folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                    ButtonLabel(R.drawable.ic_folder, "Accept and choose folder")
                }
            }
        } else if (scanned != null) {
            Text(
                "This is not a valid QRStream code, or the app versions differ.",
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Text("Scan the QR code shown on the sender's phone.")
        }
        if (cameraDenied) {
            Text(
                "Allow camera access in Android settings to scan.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(16.dp))
        if (running) {
            OutlinedButton(
                onClick = {
                    ConnectionService.stop()
                    accepted = false
                    scanned = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel(R.drawable.ic_close, "Stop") }
        } else {
            Button(
                onClick = {
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan the sender's QR code")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel(R.drawable.ic_qr, "Scan QR") }
        }
    }
}

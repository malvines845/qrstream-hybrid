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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
fun ReceiveScreen(onBack: () -> Unit) {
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
    val palette = LocalPalette.current
    val askBackground = rememberBackgroundRequest()

    val destination = folder
    if (accepted && destination != null && offer != null && offer.sessionId == openSession) {
        val link = rememberLink(
            ConnectionRequest(offer, host = false, folder = Uri.parse(destination))
        )
        TransferScreen(
            title = "Receiving",
            direction = "Receiving from ${offer.senderName}",
            state = state,
            notice = when {
                !link.supported -> "Connecting needs Android 10 or newer."
                !link.granted -> "Permission is needed to connect."
                else -> null
            },
            onBack = onBack,
            onRetry = link.retry,
            onClose = {
                ConnectionService.stop()
                accepted = false
                scanned = null
            },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Receive Files", onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(16.dp))
            if (offer != null) {
                val total = offer.totalBytes?.let { Formatter.formatFileSize(context, it) }
                Text("Sender: ${offer.senderName}")
                Text("Files: ${offer.fileCount}")
                Text("Total size: ${total ?: "Unknown"}")
                Spacer(Modifier.height(16.dp))
                Text(
                    "Pick or create a subfolder. Android does not allow the Download folder itself.",
                    color = palette.muted,
                )
            } else if (scanned != null) {
                Text(
                    "This is not a valid QRStream code, or the app versions differ.",
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text("Scan the QR code shown on the sender's phone.", color = palette.muted)
            }
            if (cameraDenied) {
                Text(
                    "Allow camera access in Android settings to scan.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (offer != null) {
            if (askBackground != null) {
                ActionButton(R.drawable.ic_settings, "Allow background activity", askBackground)
                Spacer(Modifier.height(12.dp))
            }
            ActionButton(
                R.drawable.ic_folder,
                "Accept and choose folder",
                onClick = { folderPicker.launch(null) },
                fill = palette.blue,
                content = Color.White,
            )
            Spacer(Modifier.height(12.dp))
        }
        ActionButton(
            R.drawable.ic_scan,
            "Scan QR",
            onClick = {
                scanner.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan the sender's QR code")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false)
                )
            },
            fill = if (offer == null) palette.blue else palette.background,
            content = if (offer == null) Color.White else palette.text,
            border = if (offer == null) null else palette.outline,
        )
    }
}

package com.qrstream.hybrid.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionRequest
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.pairing.encodeQr
import com.qrstream.hybrid.transfer.SelectedFile

@Composable
fun PairingQr(session: PairingPayload, files: List<SelectedFile>, onCancel: () -> Unit) {
    val qr = remember(session) { encodeQr(session.encode()).asImageBitmap() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Image(
            bitmap = qr,
            contentDescription = "Pairing QR code",
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            filterQuality = FilterQuality.None,
        )
        Spacer(Modifier.height(16.dp))
        Text("Let the receiver scan this code.")
        ConnectionStatus(ConnectionRequest(session, host = true, files = files))
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            ButtonLabel(R.drawable.ic_close, "Cancel")
        }
    }
}

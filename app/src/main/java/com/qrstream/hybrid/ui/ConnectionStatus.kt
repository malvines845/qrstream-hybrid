package com.qrstream.hybrid.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.WifiDirect
import com.qrstream.hybrid.pairing.PairingPayload
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.awaitCancellation

@Composable
fun ConnectionStatus(session: PairingPayload, host: Boolean) {
    if (Build.VERSION.SDK_INT < 29) {
        Text("Connecting needs Android 10 or newer.")
        return
    }
    val context = LocalContext.current.applicationContext
    val needed = if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
    fun allGranted() = needed.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember { mutableStateOf(allGranted()) }
    var attempt by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("Preparing…") }
    val ask = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = allGranted() }

    LaunchedEffect(session, granted, attempt) {
        if (!granted) {
            status = "Permission is needed to connect."
            ask.launch(needed)
            return@LaunchedEffect
        }
        var wifi: WifiDirect? = null
        try {
            val direct = WifiDirect(context)
            wifi = direct
            if (host) direct.host(session) { status = it }
            else direct.join(session) { status = it }
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Failed: ${e.message}. Check that Wi-Fi is on."
        } finally {
            wifi?.close()
        }
    }

    Text(status)
    OutlinedButton(
        onClick = { if (granted) attempt++ else ask.launch(needed) },
        modifier = Modifier.fillMaxWidth(),
    ) { ButtonLabel(R.drawable.ic_history, "Retry") }
}

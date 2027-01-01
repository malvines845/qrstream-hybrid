package com.qrstream.hybrid.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qrstream.hybrid.connection.ConnectionRequest

/** What a screen needs to know about its connection. Retry also asks for a missing permission. */
class Link(val supported: Boolean, val granted: Boolean, val retry: () -> Unit)

/** Asks for permissions, then starts the connection for [request]. */
@Composable
fun rememberLink(
    request: ConnectionRequest,
    viewModel: ConnectionViewModel = viewModel(),
): Link {
    if (Build.VERSION.SDK_INT < 29) return Link(supported = false, granted = false, retry = {})
    val context = LocalContext.current
    val needed = if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
    // Notifications are asked for too, but connecting never depends on that answer.
    val wanted = if (Build.VERSION.SDK_INT >= 33) {
        needed + Manifest.permission.POST_NOTIFICATIONS
    } else {
        needed
    }
    fun allGranted() = needed.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember { mutableStateOf(allGranted()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = allGranted() }

    LaunchedEffect(request.session, request.host, granted) {
        val missing = wanted.any {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing && !asked) {
            asked = true
            ask.launch(wanted)
        }
        if (granted) viewModel.start(request)
    }
    return Link(
        supported = true,
        granted = granted,
        retry = { if (granted) viewModel.retry() else ask.launch(wanted) },
    )
}

/** Returns a way to ask for the battery exemption, or null when it is already granted. */
@Composable
fun rememberBackgroundRequest(): (() -> Unit)? {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    var exempt by remember {
        mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName))
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { exempt = power.isIgnoringBatteryOptimizations(context.packageName) }
    if (exempt) return null
    return {
        launcher.launch(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            )
        )
    }
}

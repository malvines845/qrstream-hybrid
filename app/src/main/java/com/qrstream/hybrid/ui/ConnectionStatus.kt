package com.qrstream.hybrid.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionRequest

@Composable
fun ConnectionStatus(
    request: ConnectionRequest,
    viewModel: ConnectionViewModel = viewModel(),
) {
    if (Build.VERSION.SDK_INT < 29) {
        Text("Connecting needs Android 10 or newer.")
        return
    }
    val context = LocalContext.current
    val activity = context as? ComponentActivity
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
    val state by viewModel.state.collectAsState()
    val ask = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = allGranted() }

    val power = context.getSystemService(PowerManager::class.java)
    var exempt by remember {
        mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName))
    }
    val askBattery = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { exempt = power.isIgnoringBatteryOptimizations(context.packageName) }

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
    DisposableEffect(request.session, request.host) {
        onDispose {
            // Only a person leaving this screen ends the session. When the system destroys or
            // rotates the activity it is no longer started, and the service carries on.
            val started = activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED)
            if (started == true) viewModel.stop()
        }
    }

    Text(if (granted) state.status else "Permission is needed to connect.")
    if (!state.finished) {
        OutlinedButton(
            onClick = { if (granted) viewModel.retry() else ask.launch(wanted) },
            modifier = Modifier.fillMaxWidth(),
        ) { ButtonLabel(R.drawable.ic_history, "Retry") }
    }
    // Termux asks for this too. A button keeps it apart from the permission dialogs.
    if (!exempt) {
        OutlinedButton(
            onClick = {
                askBattery.launch(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}"),
                    )
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { ButtonLabel(R.drawable.ic_settings, "Allow background activity") }
    }
}

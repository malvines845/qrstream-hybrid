package com.qrstream.hybrid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private enum class Screen(val title: String) {
    Home("QRStream Hybrid"),
    Send("Send Files"),
    Receive("Receive Files"),
    History("Transfer History"),
    Settings("Settings"),
}

@Composable
fun AppRoot() {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFF9DB7FF), onPrimary = Color(0xFF002B75))
    } else {
        lightColorScheme(primary = Color(0xFF1748C9), onPrimary = Color.White)
    }
    MaterialTheme(colorScheme = colors) {
        var screen by rememberSaveable { mutableStateOf(Screen.Home) }
        BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
                if (screen != Screen.Home) {
                    TextButton(onClick = { screen = Screen.Home }) { Text("Back") }
                }
                Text(screen.title, style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(24.dp))
                when (screen) {
                    Screen.Home -> HomeScreen(onOpen = { screen = it })
                    Screen.Send -> SendScreen()
                    Screen.Receive -> ReceiveScreen()
                    Screen.History -> Text("No transfers yet.")
                    Screen.Settings -> Text("Nothing to configure yet.")
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(onOpen: (Screen) -> Unit) {
    val wide = Modifier.fillMaxWidth()
    Button(onClick = { onOpen(Screen.Send) }, modifier = wide.height(72.dp)) {
        Text(Screen.Send.title)
    }
    Spacer(Modifier.height(12.dp))
    OutlinedButton(onClick = { onOpen(Screen.Receive) }, modifier = wide.height(72.dp)) {
        Text(Screen.Receive.title)
    }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { onOpen(Screen.History) }, modifier = wide) {
        Text(Screen.History.title)
    }
    TextButton(onClick = { onOpen(Screen.Settings) }, modifier = wide) {
        Text(Screen.Settings.title)
    }
}

@Composable
private fun ReceiveScreen() {
    Text("Scan the QR code shown on the sender's phone.")
    Spacer(Modifier.height(16.dp))
    Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
        Text("Scan QR")
    }
    Text("QR scanning is not built yet.", style = MaterialTheme.typography.bodySmall)
}

package com.qrstream.hybrid.ui

import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionService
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
        // Back ends the session for good. Home and screen off never pass through here.
        val leave = {
            if (screen == Screen.Send || screen == Screen.Receive) ConnectionService.stop()
            screen = Screen.Home
        }
        BackHandler(enabled = screen != Screen.Home) { leave() }

        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
                if (screen != Screen.Home) {
                    TextButton(onClick = leave) { ButtonLabel(R.drawable.ic_back, "Back") }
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
        ButtonLabel(R.drawable.ic_send, Screen.Send.title)
    }
    Spacer(Modifier.height(12.dp))
    OutlinedButton(onClick = { onOpen(Screen.Receive) }, modifier = wide.height(72.dp)) {
        ButtonLabel(R.drawable.ic_receive, Screen.Receive.title)
    }
    Spacer(Modifier.height(24.dp))
    TextButton(onClick = { onOpen(Screen.History) }, modifier = wide) {
        ButtonLabel(R.drawable.ic_history, Screen.History.title)
    }
    TextButton(onClick = { onOpen(Screen.Settings) }, modifier = wide) {
        ButtonLabel(R.drawable.ic_settings, Screen.Settings.title)
    }
}

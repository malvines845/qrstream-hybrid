package com.qrstream.hybrid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionService

private enum class Screen { Home, Send, Receive, History, Settings }

@Composable
fun AppRoot() {
    AppTheme {
        var screen by rememberSaveable { mutableStateOf(Screen.Home) }
        // Back ends the session for good. Home and screen off never pass through here.
        val leave = {
            if (screen == Screen.Send || screen == Screen.Receive) ConnectionService.stop()
            screen = Screen.Home
        }
        BackHandler(enabled = screen != Screen.Home) { leave() }

        Surface(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                when (screen) {
                    Screen.Home -> HomeScreen(onOpen = { screen = it })
                    Screen.Send -> SendScreen(onBack = leave)
                    Screen.Receive -> ReceiveScreen(onBack = leave)
                    Screen.History -> PlainScreen("Transfer History", "No transfers yet.", leave)
                    Screen.Settings -> PlainScreen("Settings", "Nothing to configure yet.", leave)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(onOpen: (Screen) -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = { onOpen(Screen.History) }) {
                Icon(painterResource(R.drawable.ic_history), "Transfer history", tint = palette.muted)
            }
            IconButton(onClick = { onOpen(Screen.Settings) }) {
                Icon(painterResource(R.drawable.ic_settings), "Settings", tint = palette.muted)
            }
        }
        Spacer(Modifier.weight(1f))
        Icon(
            painterResource(R.drawable.ic_logo),
            contentDescription = "QRStream Hybrid",
            modifier = Modifier.size(180.dp),
            tint = palette.blue,
        )
        Spacer(Modifier.weight(1.4f))
        ActionButton(
            R.drawable.ic_send,
            "Send",
            onClick = { onOpen(Screen.Send) },
            fill = palette.blue,
            content = Color.White,
        )
        Spacer(Modifier.height(12.dp))
        ActionButton(
            R.drawable.ic_scan,
            "Receive",
            onClick = { onOpen(Screen.Receive) },
            fill = palette.background,
            border = palette.outline,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PlainScreen(title: String, message: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack)
        Spacer(Modifier.height(16.dp))
        Text(message, color = LocalPalette.current.muted)
    }
}

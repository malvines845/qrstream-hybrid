package com.qrstream.hybrid.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qrstream.hybrid.R

@Immutable
class Palette(
    val background: Color,
    val card: Color,
    val secondary: Color,
    val cancel: Color,
    val outline: Color,
    val text: Color,
    val muted: Color,
    val blue: Color,
    val pastel: Color,
    val cancelText: Color,
)

private val DarkPalette = Palette(
    background = Color.Black,
    card = Color(0xFF1C1C1F),
    secondary = Color(0xFF222225),
    cancel = Color(0xFF2A2A2E),
    outline = Color(0xFF3C4043),
    text = Color(0xFFE8EAED),
    muted = Color(0xFFBDC1C6),
    blue = Color(0xFF4285F4),
    pastel = Color(0xFF8AB4F8),
    cancelText = Color(0xFFBCC6DC),
)

private val LightPalette = Palette(
    background = Color.White,
    card = Color(0xFFF1F3F4),
    secondary = Color(0xFFE6E8EB),
    cancel = Color(0xFFE2E5EC),
    outline = Color(0xFFDADCE0),
    text = Color(0xFF202124),
    muted = Color(0xFF5F6368),
    blue = Color(0xFF1A73E8),
    pastel = Color(0xFF1967D2),
    cancelText = Color(0xFF44506B),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val palette = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = palette.blue,
        onPrimary = Color.White,
        background = palette.background,
        onBackground = palette.text,
        surface = palette.background,
        onSurface = palette.text,
        onSurfaceVariant = palette.muted,
        outline = palette.outline,
    )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = palette.muted)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = palette.muted,
        )
    }
}

/** A flat rounded button: no shadow, optional thin outline. */
@Composable
fun ActionButton(
    @DrawableRes icon: Int,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    fill: Color = LocalPalette.current.secondary,
    content: Color = LocalPalette.current.text,
    border: Color? = null,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = content),
        elevation = null,
        border = border?.let { BorderStroke(1.dp, it) },
    ) { ButtonLabel(icon, text) }
}

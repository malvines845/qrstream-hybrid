package com.qrstream.hybrid.ui

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.qrstream.hybrid.R
import com.qrstream.hybrid.connection.ConnectionState
import com.qrstream.hybrid.connection.IDLE_LIMIT_MS
import com.qrstream.hybrid.connection.Phase
import com.qrstream.hybrid.pairing.PairingPayload
import com.qrstream.hybrid.pairing.encodeQr
import kotlinx.coroutines.delay

@Composable
fun PairingQr(
    session: PairingPayload,
    state: ConnectionState,
    link: Link,
    onBack: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalPalette.current
    val qr = remember(session) { encodeQr(session.encode()).asImageBitmap() }
    val askBackground = rememberBackgroundRequest()
    val status = when {
        !link.supported -> "Connecting needs Android 10 or newer."
        !link.granted -> "Permission is needed to connect."
        else -> state.status
    }
    val busy = link.granted &&
        (state.phase == Phase.PREPARING || state.phase == Phase.WAITING ||
            state.phase == Phase.CONNECTING)

    Column(Modifier.fillMaxSize()) {
        TopBar("Send Files", onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            TimeoutFrame(rememberRemaining(state)) {
                Image(
                    bitmap = qr,
                    contentDescription = "Pairing QR code",
                    modifier = Modifier.fillMaxSize(),
                    filterQuality = FilterQuality.None,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = palette.muted,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(status, Modifier.weight(1f, fill = false), color = palette.muted)
            }
        }
        if (askBackground != null) {
            ActionButton(R.drawable.ic_settings, "Allow background activity", askBackground)
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                R.drawable.ic_retry,
                "Retry",
                onClick = link.retry,
                modifier = Modifier.weight(1f),
                fill = palette.background,
                content = palette.blue,
                border = palette.outline,
                enabled = link.supported,
            )
            ActionButton(
                R.drawable.ic_close,
                "Cancel",
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                fill = palette.cancel,
                content = palette.cancelText,
            )
        }
    }
}

/** Share of the waiting time that is left: 1 is full, 0 means the sender gave up. */
@Composable
private fun rememberRemaining(state: ConnectionState): Float {
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.idleDeadline) {
        while (state.idleDeadline != null) {
            now = SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    val deadline = state.idleDeadline
    return when {
        state.phase == Phase.FAILED || state.finished -> 0f
        deadline == null -> 1f
        else -> ((deadline - now).toFloat() / IDLE_LIMIT_MS).coerceIn(0f, 1f)
    }
}

/** A white card whose yellow rim drains, starting at the top right, as time runs out. */
@Composable
private fun TimeoutFrame(remaining: Float, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth(0.9f)
            .aspectRatio(1f)
            .drawBehind { drawRim(remaining) }
            .padding(12.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .padding(8.dp)
    ) { content() }
}

private fun DrawScope.drawRim(remaining: Float) {
    if (remaining <= 0f) return
    val stroke = 4.dp.toPx()
    val corner = 56.dp.toPx()
    val start = stroke / 2
    val right = size.width - start
    val bottom = size.height - start
    // Clockwise from the top centre, so the top right is the first part to disappear.
    val rim = Path().apply {
        moveTo(size.width / 2, start)
        arcTo(Rect(right - corner, start, right, start + corner), -90f, 90f, false)
        arcTo(Rect(right - corner, bottom - corner, right, bottom), 0f, 90f, false)
        arcTo(Rect(start, bottom - corner, start + corner, bottom), 90f, 90f, false)
        arcTo(Rect(start, start, start + corner, start + corner), 180f, 90f, false)
        lineTo(size.width / 2, start)
    }
    val measure = PathMeasure()
    measure.setPath(rim, false)
    val visible = Path()
    measure.getSegment(measure.length * (1f - remaining), measure.length, visible, true)
    drawPath(visible, Color(0xFFFDD835), style = Stroke(width = stroke, cap = StrokeCap.Round))
}

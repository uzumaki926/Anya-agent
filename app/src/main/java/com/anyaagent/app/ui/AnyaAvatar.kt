package com.anyaagent.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawArc
import androidx.compose.ui.graphics.drawscope.drawCircle
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.AnyaStatus

@Composable
fun AnyaAvatar(
    status: AnyaStatus,
    size: Dp = 120.dp,
    modifier: Modifier = Modifier
) {
    val color = when (status) {
        AnyaStatus.IDLE -> Color(0xFF00D2A0)
        AnyaStatus.LISTENING -> Color(0xFF00D2A0)
        AnyaStatus.THINKING -> Color(0xFFFFD54F)
        AnyaStatus.ACTING -> Color(0xFFFF9100)
        AnyaStatus.SPEAKING -> Color(0xFF00B8D4)
        AnyaStatus.ERROR -> Color(0xFFFF5252)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        Card(
            modifier = Modifier
                .size(size)
                .align(Alignment.CenterHorizontally),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            shape = CircleShape
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(
                        com.anyaagent.app.R.drawable.ic_anya_face
                    ),
                    contentDescription = "Anya",
                    tint = color,
                    modifier = Modifier.size(size * 0.6f)
                )
                // Pulse ring when busy
                if (status != AnyaStatus.IDLE) {
                    PulseRing(color)
                }
            }
        }
        Text(
            text = statusWord(status),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun PulseRing(color: Color) {
    var pulse by remember { mutableFloatArrayOf(0f, 0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            pulse = floatArrayOf(0f, 1f)
            androidx.compose.runtime.withFrameNanos {
                // simple pulse
            }
            delay(1200)
        }
    }
    // Simple visual: a growing arc pulse drawn via Box
    Box(
        Modifier
            .matchParentSize()
            .drawBehind {
                val center = size.center
                val min = min(size.width, size.height)
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = Offset((size.width - min) / 2, (size.height - min) / 2),
                    size = min,
                    style = androidx.compose.ui.graphics.DrawStyle(
                        Cap.Round,
                        StrokeWidth(4f)
                    )
                )
            }
    )
}

private fun statusWord(status: AnyaStatus): String = when (status) {
    AnyaStatus.IDLE -> "ready"
    AnyaStatus.LISTENING -> "sun rahi hoon"
    AnyaStatus.THINKING -> "soch rahi hoon"
    AnyaStatus.ACTING -> "kaam kar rahi hoon"
    AnyaStatus.SPEAKING -> "bol rahi hoon"
    AnyaStatus.ERROR -> "dikkat"
}

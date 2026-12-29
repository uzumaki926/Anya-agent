package com.anyaagent.app.ui

import com.anyaagent.app.ui.theme.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.AnyaStatus
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Anya's face. This is the "body" she lives in inside the app: it breathes when
 * idle, glows while listening, orbits while thinking and moves its mouth while
 * speaking.
 */
@Composable
fun AnyaAvatar(
    status: AnyaStatus,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.avatarDefault
) {
    val transition = rememberInfiniteTransition(label = "anya")
    val breathe by transition.animateFloat(
        initialValue = 0.985f,
        targetValue = 1.015f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    var eyesClosed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3200)
            eyesClosed = true
            delay(140)
            eyesClosed = false
        }
    }

    // Colours are read here, in the composable, because the Canvas draw lambda is not
    // @Composable and cannot call MaterialTheme.
    val scheme = MaterialTheme.colorScheme
    val accent = when (status) {
        AnyaStatus.LISTENING -> scheme.secondary
        AnyaStatus.THINKING -> scheme.tertiary
        AnyaStatus.ACTING -> scheme.primary
        AnyaStatus.SPEAKING -> scheme.inversePrimary
        AnyaStatus.ERROR -> scheme.error
        AnyaStatus.IDLE -> scheme.primary
    }
    val headColor = scheme.onSurface
    val cutout = scheme.background

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f * breathe

        // soft multi-layer glow behind the head
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.30f), Color.Transparent),
                center = Offset(cx, cy),
                radius = r * 1.15f
            ),
            radius = r * 1.15f,
            center = Offset(cx, cy)
        )

        // outer frosted halo (glass rim)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.10f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = r * 0.94f
            ),
            radius = r * 0.94f,
            center = Offset(cx, cy)
        )

        // halo rings, brighter while she listens
        val ringAlpha = when (status) {
            AnyaStatus.LISTENING -> 0.35f + 0.45f * pulse
            AnyaStatus.THINKING -> 0.45f
            else -> 0.35f
        }
        drawCircle(
            color = accent.copy(alpha = ringAlpha),
            radius = r * 0.86f,
            center = Offset(cx, cy),
            style = Stroke(width = r * 0.012f)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.12f),
            radius = r * 0.92f,
            center = Offset(cx, cy),
            style = Stroke(width = r * 0.006f)
        )

        // hair
        val hair = Path().apply {
            moveTo(cx - r * 0.40f, cy + r * 0.06f)
            cubicTo(
                cx - r * 0.44f, cy - r * 0.62f,
                cx + r * 0.44f, cy - r * 0.62f,
                cx + r * 0.40f, cy + r * 0.06f
            )
            cubicTo(
                cx + r * 0.30f, cy - r * 0.26f,
                cx - r * 0.30f, cy - r * 0.26f,
                cx - r * 0.40f, cy + r * 0.06f
            )
            close()
        }
        drawPath(hair, color = accent.copy(alpha = 0.85f))

        // head
        drawOval(
            color = headColor,
            topLeft = Offset(cx - r * 0.34f, cy - r * 0.40f),
            size = Size(r * 0.68f, r * 0.80f)
        )

        // eyes
        val eyeHeight = if (eyesClosed) r * 0.012f else r * 0.10f
        val eyeWidth = r * 0.085f
        val eyeTop = cy - r * 0.06f
        drawOval(
            color = cutout,
            topLeft = Offset(cx - r * 0.20f, eyeTop),
            size = Size(eyeWidth, eyeHeight)
        )
        drawOval(
            color = cutout,
            topLeft = Offset(cx + r * 0.115f, eyeTop),
            size = Size(eyeWidth, eyeHeight)
        )

        // mouth: a calm smile that opens a little while speaking
        val mouthOpen = if (status == AnyaStatus.SPEAKING) 0.5f + 0.5f * pulse else 0f
        if (mouthOpen > 0.05f) {
            drawOval(
                color = cutout,
                topLeft = Offset(cx - r * 0.10f, cy + r * 0.14f),
                size = Size(r * 0.20f, r * 0.05f + r * 0.05f * mouthOpen)
            )
        } else {
            drawArc(
                color = cutout,
                startAngle = 25f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = Offset(cx - r * 0.13f, cy + r * 0.09f),
                size = Size(r * 0.26f, r * 0.14f),
                style = Stroke(width = r * 0.014f, cap = StrokeCap.Round)
            )
        }

        // orbiting dots while she thinks
        if (status == AnyaStatus.THINKING) {
            val radius = r * 0.98f
            for (i in 0 until 3) {
                val angle = (pulse * 2 * Math.PI + i * 2 * Math.PI / 3).toFloat()
                drawCircle(
                    color = accent.copy(alpha = 0.9f),
                    radius = r * 0.035f,
                    center = Offset(
                        cx + radius * cos(angle),
                        cy + radius * sin(angle)
                    )
                )
            }
        }

        // sound bars while she speaks
        if (status == AnyaStatus.SPEAKING) {
            val baseY = cy + r * 0.72f
            for (i in 0 until 5) {
                val factor = 0.35f + 0.65f * kotlin.math.abs(
                    sin((pulse * 2 * Math.PI + i).toFloat())
                )
                val barHeight = r * 0.16f * factor
                drawLine(
                    color = accent.copy(alpha = 0.9f),
                    start = Offset(cx - r * 0.24f + i * r * 0.12f, baseY - barHeight / 2),
                    end = Offset(cx - r * 0.24f + i * r * 0.12f, baseY + barHeight / 2),
                    strokeWidth = r * 0.026f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

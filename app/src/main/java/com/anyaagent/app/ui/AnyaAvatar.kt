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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.AnyaStatus
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Anya's presence — a luminous orb with a calm face, breathing halo and status
 * rings. It breathes when idle, pulses mint while listening, orbits iris while
 * thinking, moves its mouth while speaking and warms to ember while acting.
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
            animation = tween(2800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )
    var eyesClosed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3400)
            eyesClosed = true
            delay(140)
            eyesClosed = false
        }
    }

    val scheme = MaterialTheme.colorScheme
    val accent = when (status) {
        AnyaStatus.LISTENING -> scheme.tertiary       // mint
        AnyaStatus.THINKING -> scheme.secondary       // iris
        AnyaStatus.ACTING -> scheme.primary           // ember
        AnyaStatus.SPEAKING -> scheme.inversePrimary  // ember bright
        AnyaStatus.ERROR -> scheme.error
        AnyaStatus.IDLE -> scheme.primary             // ember
    }
    val accentAlt = lerp(accent, scheme.secondary, 0.38f)
    val cutout = scheme.background

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f * breathe

        // Soft aurora bloom behind the orb.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.34f),
                    accentAlt.copy(alpha = 0.12f),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = r * 1.18f
            ),
            radius = r * 1.18f,
            center = Offset(cx, cy)
        )

        // Halo ring — breathes brighter while listening or thinking.
        val ringAlpha = when (status) {
            AnyaStatus.LISTENING -> 0.32f + 0.48f * pulse
            AnyaStatus.THINKING -> 0.42f
            else -> 0.30f
        }
        drawCircle(
            color = accent.copy(alpha = 0.55f),
            radius = r * 0.92f,
            center = Offset(cx, cy),
            style = Stroke(width = r * 0.014f)
        )
        drawCircle(
            color = accent.copy(alpha = ringAlpha),
            radius = r * 0.84f,
            center = Offset(cx, cy),
            style = Stroke(width = r * 0.022f)
        )

        // Rotating comet arc for active states.
        if (status == AnyaStatus.LISTENING || status == AnyaStatus.THINKING ||
            status == AnyaStatus.ACTING
        ) {
            val start = (pulse * 360f) % 360f
            drawArc(
                color = accentAlt.copy(alpha = 0.95f),
                startAngle = start,
                sweepAngle = 78f,
                useCenter = false,
                topLeft = Offset(cx - r * 0.92f, cy - r * 0.92f),
                size = Size(r * 1.84f, r * 1.84f),
                style = Stroke(width = r * 0.028f, cap = StrokeCap.Round)
            )
        }

        // Core orb with a warm directional light.
        val orb = r * 0.64f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    lerp(accent, Color.White, 0.28f),
                    accent,
                    accentAlt.copy(alpha = 0.92f)
                ),
                center = Offset(cx - orb * 0.32f, cy - orb * 0.36f),
                radius = orb * 1.65f
            ),
            radius = orb,
            center = Offset(cx, cy)
        )
        // Rim light.
        drawCircle(
            color = Color.White.copy(alpha = 0.30f),
            radius = orb,
            center = Offset(cx, cy),
            style = Stroke(width = r * 0.012f)
        )
        // Gloss highlight.
        drawOval(
            color = Color.White.copy(alpha = 0.22f),
            topLeft = Offset(cx - orb * 0.62f, cy - orb * 0.80f),
            size = Size(orb * 0.72f, orb * 0.40f)
        )

        // Eyes — calm, blinking; dark cutouts keep contrast on every status tint.
        val eyeHeight = if (eyesClosed) r * 0.016f else r * 0.115f
        val eyeWidth = r * 0.085f
        val eyeTop = cy - r * 0.07f - eyeHeight / 2f
        drawOval(
            color = cutout,
            topLeft = Offset(cx - r * 0.215f, eyeTop),
            size = Size(eyeWidth, eyeHeight)
        )
        drawOval(
            color = cutout,
            topLeft = Offset(cx + r * 0.130f, eyeTop),
            size = Size(eyeWidth, eyeHeight)
        )
        if (!eyesClosed) {
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = r * 0.020f,
                center = Offset(cx - r * 0.185f, eyeTop + eyeHeight * 0.32f)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = r * 0.020f,
                center = Offset(cx + r * 0.160f, eyeTop + eyeHeight * 0.32f)
            )
        }

        // Mouth: a calm smile that opens while speaking.
        val mouthOpen = if (status == AnyaStatus.SPEAKING) 0.5f + 0.5f * pulse else 0f
        if (mouthOpen > 0.05f) {
            drawOval(
                color = cutout,
                topLeft = Offset(cx - r * 0.11f, cy + r * 0.15f),
                size = Size(r * 0.22f, r * 0.055f + r * 0.06f * mouthOpen)
            )
        } else {
            drawArc(
                color = cutout,
                startAngle = 28f,
                sweepAngle = 124f,
                useCenter = false,
                topLeft = Offset(cx - r * 0.14f, cy + r * 0.08f),
                size = Size(r * 0.28f, r * 0.15f),
                style = Stroke(width = r * 0.018f, cap = StrokeCap.Round)
            )
        }

        // Orbit particles while planning.
        if (status == AnyaStatus.THINKING) {
            val radius = r * 0.98f
            for (i in 0 until 3) {
                val angle = (pulse * 2 * Math.PI + i * 2 * Math.PI / 3).toFloat()
                drawCircle(
                    color = accentAlt.copy(alpha = 0.95f),
                    radius = r * 0.036f,
                    center = Offset(cx + radius * cos(angle), cy + radius * sin(angle))
                )
            }
        }

        // Voice bars while speaking.
        if (status == AnyaStatus.SPEAKING) {
            val baseY = cy + r * 0.86f
            for (i in 0 until 5) {
                val factor = 0.35f + 0.65f * kotlin.math.abs(
                    sin((pulse * 2 * Math.PI + i).toFloat())
                )
                val barHeight = r * 0.13f * factor
                drawLine(
                    color = accent.copy(alpha = 0.95f),
                    start = Offset(cx - r * 0.24f + i * r * 0.12f, baseY - barHeight / 2),
                    end = Offset(cx - r * 0.24f + i * r * 0.12f, baseY + barHeight / 2),
                    strokeWidth = r * 0.026f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

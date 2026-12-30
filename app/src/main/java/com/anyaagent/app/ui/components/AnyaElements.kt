package com.anyaagent.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyaagent.app.ui.theme.AnyaEmber
import com.anyaagent.app.ui.theme.AnyaLine
import com.anyaagent.app.ui.theme.AnyaPill
import com.anyaagent.app.ui.theme.AnyaText
import com.anyaagent.app.ui.theme.AnyaTextMuted

/** Small tracked section label with a short ember accent bar. */
@Composable
fun AnyaSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AnyaEmber
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 16.dp, height = 3.dp)
                .background(color, AnyaPill)
        )
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.4.sp),
            color = AnyaTextMuted,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** Compact status capsule with a coloured dot. */
@Composable
fun AnyaPillTag(
    text: String,
    color: Color = AnyaEmber,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(color.copy(alpha = 0.14f), AnyaPill)
            .border(1.dp, color.copy(alpha = 0.40f), AnyaPill)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

/** Quiet hairline separator used between settings groups. */
@Composable
fun AnyaDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(1.dp)
            .background(AnyaLine.copy(alpha = 0.55f))
    )
}

/** Small circular status glyph used in permission and doctor rows. */
@Composable
fun AnyaCheckDot(ok: Boolean, modifier: Modifier = Modifier) {
    val color = if (ok) MaterialTheme.colorScheme.tertiary else AnyaTextMuted
    Box(
        modifier = modifier
            .size(22.dp)
            .background(color.copy(alpha = 0.16f), CircleShape)
            .border(1.dp, color.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (ok) "✓" else "•",
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

/** Subtle card row used for clickable settings / special-access entries. */
@Composable
fun AnyaLinkRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String = "›"
) {
    GlassSurface(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        fillColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderColor = AnyaLine
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AnyaText
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = AnyaTextMuted
                    )
                }
            }
            Text(
                text = trailing,
                style = MaterialTheme.typography.titleMedium,
                color = AnyaEmber
            )
        }
    }
}

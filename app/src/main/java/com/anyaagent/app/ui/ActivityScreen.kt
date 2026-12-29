package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.GlassCard
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.theme.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anyaagent.app.service.RecentEvents
import com.anyaagent.app.service.RecentNotifications

/**
 * What Anya saw today: calls, messages and notifications. Improved card layout,
 * clearer status colors, better spacing — same data, same features.
 */
@Composable
fun ActivityScreen(tick: Int) {
    val context = LocalContext.current
    val events = remember(tick) { RecentEvents.all().sortedByDescending { it.at } }
    val notes = remember(tick) { RecentNotifications.all() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = LocalSpacing.current.md),
        verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)
    ) {
        item {
            AnyaTopBar(
                title = "Activity",
                subtitle = "Calls, messages and notifications Anya saw. Stays on this phone."
            )
        }

        if (events.isEmpty()) {
            item {
                EmptyState(
                    title = "No calls or messages yet",
                    body = "When someone calls or a message arrives, it will be listed here."
                )
            }
        } else {
            item { SectionLabel("Calls and messages") }
            items(events) { event -> EventCard(event) }
        }

        if (notes.isNotEmpty()) {
            item {
                Spacer(Modifier.height(LocalSpacing.current.md))
                Text(
                    "Recent notifications",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
                )
            }
            items(notes) { note ->
                NotificationCard(note)
            }
        }

        item { Spacer(Modifier.height(LocalSpacing.current.md)) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
    )
}

@Composable
private fun EventCard(event: RecentEvents.Event) {
    val isCall = event.kind == "call"
    val outcome = when (event.outcome) {
        "answered" -> "Answered"
        "declined" -> "Declined"
        "missed" -> "Missed"
        "ringing" -> "Ringing"
        "outgoing" -> "Outgoing"
        else -> ""
    }
    val accent = when (event.outcome) {
        "missed", "declined" -> MaterialTheme.colorScheme.error
        "answered" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        fillColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier.padding(LocalSpacing.current.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isCall) "CALL" else "MSG",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
            )
            Spacer(Modifier.width(LocalSpacing.current.sm))
            Column(Modifier.weight(1f)) {
                Text(
                    text = event.who.ifBlank { "Unknown" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (event.text.isNotBlank()) {
                    Text(
                        text = event.text,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = (if (outcome.isNotBlank()) "$outcome · " else "") + ago(event.at),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NotificationCard(note: RecentNotifications.Item) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        fillColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    ) {
        Column(Modifier.padding(LocalSpacing.current.sm)) {
            Text(
                text = note.title.ifBlank { note.pkg },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (note.text.isNotBlank()) {
                Text(
                    text = note.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(LocalSpacing.current.xs))
            Text(
                text = note.pkg.substringAfterLast('.') + "  ·  " + ago(note.at),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LocalSpacing.current.lg)
            .align(Alignment.CenterHorizontally)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(LocalSpacing.current.xs))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "2 min ago" / "3 h ago" / "24 Dec" — short enough for a one-line meta row. */
fun ago(at: Long): String {
    val diff = System.currentTimeMillis() - at
    return when {
        diff < 60_000L -> "just now"
        diff < 3_600_000L -> "${diff / 60_000L} min ago"
        diff < 86_400_000L -> "${diff / 3_600_000L} h ago"
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(at))
    }
}

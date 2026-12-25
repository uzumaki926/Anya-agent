package com.anyaagent.app.ui

import androidx.compose.foundation.background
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
 * What Anya saw today: the calls and messages she logged, and the notifications that came
 * in. This is the same data the "report" command reads, shown so the user can check it.
 */
@Composable
fun ActivityScreen(tick: Int) {
    val context = LocalContext.current
    val events = remember(tick) { RecentEvents.all().sortedByDescending { it.at } }
    val notes = remember(tick) { RecentNotifications.all() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AnyaBg)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column(Modifier.padding(top = 14.dp, bottom = 4.dp)) {
                Text("Activity", style = MaterialTheme.typography.headlineSmall, color = AnyaInk)
                Text(
                    "Calls, messages and notifications Anya saw. Stays on this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AnyaMuted
                )
            }
        }

        if (events.isEmpty()) {
            item {
                EmptyNote(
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
                Text(
                    "Recent notifications",
                    style = MaterialTheme.typography.titleMedium,
                    color = AnyaInk,
                    modifier = Modifier.padding(top = 16.dp, bottom = 2.dp)
                )
            }
            items(notes) { note ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AnyaSurface),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            text = note.title.ifBlank { note.pkg },
                            style = MaterialTheme.typography.bodyMedium,
                            color = AnyaInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (note.text.isNotBlank()) {
                            Text(
                                text = note.text,
                                style = MaterialTheme.typography.labelSmall,
                                color = AnyaMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = note.pkg.substringAfterLast('.') + "  ·  " + ago(note.at),
                            style = MaterialTheme.typography.labelSmall,
                            color = AnyaMuted
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = AnyaInk,
        modifier = Modifier.padding(bottom = 2.dp)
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
        "missed", "declined" -> AnyaDanger
        "answered" -> AnyaAccent
        else -> AnyaMuted
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = AnyaSurface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isCall) "CALL" else "MSG",
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = event.who.ifBlank { "Unknown" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = AnyaInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (event.text.isNotBlank()) {
                    Text(
                        text = event.text,
                        style = MaterialTheme.typography.labelSmall,
                        color = AnyaMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = (if (outcome.isNotBlank()) "$outcome · " else "") + ago(event.at),
                style = MaterialTheme.typography.labelSmall,
                color = AnyaMuted
            )
        }
    }
}

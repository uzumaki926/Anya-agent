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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.RecipeStore
import com.anyaagent.app.core.TaskTabs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every task Anya has run, newest first, and the recipes she learned from the ones the
 * user marked as working. Read-only: nothing here starts a task, it only shows history.
 */
@Composable
fun TasksScreen(tick: Int) {
    val context = LocalContext.current
    val tabs = remember(tick) { TaskTabs.list(context) }
    val recipes = remember(tick) { RecipeStore(context).list() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(AnyaBg)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column(Modifier.padding(top = 14.dp, bottom = 4.dp)) {
                Text("Tasks", style = MaterialTheme.typography.headlineSmall, color = AnyaInk)
                Text(
                    text = if (tabs.isEmpty()) "Nothing yet" else "${tabs.size} task${if (tabs.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AnyaMuted
                )
            }
        }

        if (tabs.isEmpty()) {
            item {
                EmptyNote(
                    title = "No tasks yet",
                    body = "Ask Anya something from Home — \"WhatsApp par Riya ko message bhejo\" — and it will show up here."
                )
            }
        } else {
            items(tabs) { tab -> TaskCard(tab) }
        }

        if (recipes.isNotEmpty()) {
            item {
                Text(
                    "What Anya learned",
                    style = MaterialTheme.typography.titleMedium,
                    color = AnyaInk,
                    modifier = Modifier.padding(top = 16.dp, bottom = 2.dp)
                )
            }
            items(recipes) { recipe ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AnyaSurface),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = if (recipe.ok) "✓" else "✕",
                            color = if (recipe.ok) AnyaAccent else AnyaDanger,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = recipe.goal,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AnyaInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (recipe.note.isNotBlank()) {
                                Text(
                                    text = recipe.note,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AnyaMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun TaskCard(tab: TaskTabs.Tab) {
    val statusColor = when (tab.status) {
        "done" -> AnyaAccent
        "not done" -> AnyaDanger
        else -> AnyaMuted
    }
    val statusText = when (tab.status) {
        "done" -> "Done"
        "not done" -> "Not done"
        else -> "Still open"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = AnyaSurface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = tab.goal,
                style = MaterialTheme.typography.bodyLarge,
                color = AnyaInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
                Text(
                    text = "  ·  " + (tab.app.ifBlank { "phone" }) + "  ·  " + ago(tab.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = AnyaMuted
                )
            }
            if (tab.note.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(tab.note, style = MaterialTheme.typography.labelSmall, color = AnyaMuted)
            }
            if (tab.steps.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tab.steps.last(),
                    style = MaterialTheme.typography.labelSmall,
                    color = AnyaMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun EmptyNote(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = AnyaInk)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = AnyaMuted)
    }
}

/** "2 min ago" / "3 h ago" / "24 Dec" — short enough for a one-line meta row. */
fun ago(at: Long): String {
    val diff = System.currentTimeMillis() - at
    return when {
        diff < 60_000L -> "just now"
        diff < 3_600_000L -> "${diff / 60_000L} min ago"
        diff < 86_400_000L -> "${diff / 3_600_000L} h ago"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(at))
    }
}

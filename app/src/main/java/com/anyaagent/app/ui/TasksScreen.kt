package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.theme.*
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.RecipeStore
import com.anyaagent.app.core.TaskTabs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every task Anya has run, newest first, and learned recipes. Improved card layout and
 * status indicators — read-only, nothing here starts a task, all features unchanged.
 */
@Composable
fun TasksScreen(tick: Int) {
    val context = LocalContext.current
    val tabs = remember(tick) { TaskTabs.list(context) }
    val recipes = remember(tick) { RecipeStore(context).list() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = LocalSpacing.current.md),
        verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)
    ) {
        item {
            AnyaTopBar(
                title = "Tasks",
                subtitle = if (tabs.isEmpty()) "Nothing yet" else "${tabs.size} task${if (tabs.size == 1) "" else "s"}"
            )
        }

        if (tabs.isEmpty()) {
            item {
                EmptyState(
                    title = "No tasks yet",
                    body = "Ask Anya something from Home — \"WhatsApp par Riya ko message bhejo\" — and it will show up here."
                )
            }
        } else {
            items(tabs) { tab -> TaskCard(tab) }
        }

        if (recipes.isNotEmpty()) {
            item {
                Spacer(Modifier.height(LocalSpacing.current.md))
                Text(
                    "What Anya learned",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
                )
            }
            items(recipes) { recipe ->
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    fillColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
                    borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ) {
                    Row(
                        modifier = Modifier.padding(LocalSpacing.current.sm),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = if (recipe.ok) "✓" else "✕",
                            color = if (recipe.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.width(LocalSpacing.current.sm))
                        Column {
                            Text(
                                text = recipe.goal,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (recipe.note.isNotBlank()) {
                                Text(
                                    text = recipe.note,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(LocalSpacing.current.md)) }
    }
}

@Composable
private fun TaskCard(tab: TaskTabs.Tab) {
    val statusColor = when (tab.status) {
        "done" -> MaterialTheme.colorScheme.primary
        "not done" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when (tab.status) {
        "done" -> "Done"
        "not done" -> "Not done"
        else -> "Still open"
    }
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        fillColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
        borderColor = statusColor.copy(alpha = 0.4f)
    ) {
        Column(Modifier.padding(LocalSpacing.current.sm)) {
            Text(
                text = tab.goal,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(LocalSpacing.current.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
                Text(
                    text = "  ·  " + (tab.app.ifBlank { "phone" }) + "  ·  " + ago(tab.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (tab.note.isNotBlank()) {
                Spacer(Modifier.height(LocalSpacing.current.xs))
                Text(tab.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (tab.steps.isNotEmpty()) {
                Spacer(Modifier.height(LocalSpacing.current.xs))
                Text(
                    text = tab.steps.last(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LocalSpacing.current.lg)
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
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(at))
    }
}

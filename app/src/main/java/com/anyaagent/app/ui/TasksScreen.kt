package com.anyaagent.app.ui

import com.anyaagent.app.ui.components.AnyaBackdrop
import com.anyaagent.app.ui.components.AnyaPillTag
import com.anyaagent.app.ui.components.GlassSurface
import com.anyaagent.app.ui.theme.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anyaagent.app.core.RecipeStore
import com.anyaagent.app.core.TaskTabs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every task Anya has run, newest first, and learned recipes. Read-only, nothing here
 * starts a task, all features unchanged.
 */
@Composable
fun TasksScreen(tick: Int) {
    val context = LocalContext.current
    val tabs = remember(tick) { TaskTabs.list(context) }
    val recipes = remember(tick) { RecipeStore(context).list() }

    Box(modifier = Modifier.fillMaxSize()) {
        AnyaBackdrop(modifier = Modifier.fillMaxSize())
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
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
                        body = "Ask Anya something from Home — for example \"Message Riya on WhatsApp\" — and it will show up here."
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
                        color = AnyaText,
                        modifier = Modifier.padding(bottom = LocalSpacing.current.xs)
                    )
                }
                items(recipes) { recipe ->
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        fillColor = AnyaSurfaceRaised,
                        borderColor = if (recipe.ok) AnyaMint.copy(alpha = 0.30f) else AnyaLine
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(LocalSpacing.current.sm),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = if (recipe.ok) "✓" else "✕",
                                color = if (recipe.ok) AnyaMint else AnyaError,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.width(LocalSpacing.current.sm))
                            Column {
                                Text(
                                    text = recipe.goal,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AnyaText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (recipe.note.isNotBlank()) {
                                    Text(
                                        text = recipe.note,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AnyaTextMuted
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
}

@Composable
private fun TaskCard(tab: TaskTabs.Tab) {
    val statusColor = when (tab.status) {
        "done" -> AnyaMint
        "not done" -> AnyaError
        else -> AnyaTextMuted
    }
    val statusText = when (tab.status) {
        "done" -> "Done"
        "not done" -> "Not done"
        else -> "Still open"
    }
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        fillColor = AnyaSurfaceRaised,
        borderColor = if (tab.status == "done" || tab.status == "not done") statusColor.copy(alpha = 0.32f) else AnyaLine
    ) {
        Column(Modifier.fillMaxWidth().padding(LocalSpacing.current.md)) {
            Text(
                text = tab.goal,
                style = MaterialTheme.typography.bodyLarge,
                color = AnyaText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(LocalSpacing.current.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnyaPillTag(text = statusText, color = statusColor)
                Text(
                    text = "  ·  " + (tab.app.ifBlank { "phone" }) + "  ·  " + ago(tab.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = AnyaTextMuted
                )
            }
            if (tab.note.isNotBlank()) {
                Spacer(Modifier.height(LocalSpacing.current.xs))
                Text(tab.note, style = MaterialTheme.typography.labelSmall, color = AnyaTextMuted)
            }
            if (tab.steps.isNotEmpty()) {
                Spacer(Modifier.height(LocalSpacing.current.xs))
                Text(
                    text = tab.steps.last(),
                    style = MaterialTheme.typography.labelSmall,
                    color = AnyaTextFaint,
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
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = AnyaText,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(LocalSpacing.current.xs))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = AnyaTextMuted)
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

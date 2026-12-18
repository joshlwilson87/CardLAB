package com.cardlab.android.tutorial

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import com.cardlab.android.Butter
import com.cardlab.android.Ink
import com.cardlab.android.Lavender
import com.cardlab.android.Mint
import com.cardlab.android.Sky
import androidx.compose.ui.unit.dp

data class GuideMenuEntry(
    val definition: GuideDefinition,
    val title: String,
    val description: String,
    val category: String
)

/** Only registered, implemented guides should be supplied by the application host. */
@Composable
fun GuidesScreen(
    entries: List<GuideMenuEntry>,
    progress: Map<String, GuideProgress>,
    onStart: (String) -> Unit,
    onResume: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("CardLAB Guides", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text("Close") }
        }
        Text("Choose a guide to follow using your own cards and content.", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.weight(1f)) {
            val columns = if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.4f) 1 else 2
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                entries.groupBy { it.category }.forEach { (category, guides) ->
                    item(key = "category:" + category) {
                        Text(category, style = MaterialTheme.typography.titleMedium)
                    }
                    guides.chunked(columns).forEachIndexed { index, row ->
                        item(key = "row:$category:$index") {
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { entry ->
                                    val saved = progress[entry.definition.id]
                                    val resumable = saved?.status in setOf(GuideStatus.ACTIVE, GuideStatus.PAUSED)
                                    val (title, subtitle, color) = when {
                                        entry.definition.id == SpotifyGuide.ID -> Triple("Spotify playlists", "Import music and create a card", Sky)
                                        entry.definition.id == PodcastGuide.ID -> Triple("Podcasts", "Create a podcast card", Mint)
                                        entry.title.contains("Print", ignoreCase = true) -> Triple("Print labels", "Prepare a label sheet", Butter)
                                        else -> Triple("Design a card", "Create front and rear artwork", Lavender)
                                    }
                                    Card(onClick = {
                                        if (resumable) onResume(entry.definition.id) else onStart(entry.definition.id)
                                    }, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 144.dp),
                                        colors = CardDefaults.cardColors(containerColor = color, contentColor = Ink),
                                        shape = MaterialTheme.shapes.large) {
                                        Column(Modifier.fillMaxHeight().padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(title, style = MaterialTheme.typography.titleMedium)
                                            Text(subtitle, style = MaterialTheme.typography.bodySmall)
                                            Spacer(Modifier.weight(1f))
                                            Text(if (resumable) "Resume →" else if (saved?.status == GuideStatus.COMPLETED)
                                                "Replay →" else "Start →", style = MaterialTheme.typography.labelLarge)
                                            if (resumable) TextButton(onClick = { onStart(entry.definition.id) },
                                                colors = ButtonDefaults.textButtonColors(contentColor = Ink),
                                                contentPadding = PaddingValues(0.dp)) { Text("Start again") }
                                        }
                                    }
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                if (entries.isEmpty()) item { Text("No guides are available yet.") }
            }
        }
    }
}

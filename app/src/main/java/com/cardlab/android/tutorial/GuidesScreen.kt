package com.cardlab.android.tutorial

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("CardLAB Guides", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text("Close") }
        }
        Text("Choose what you want to do. Follow the steps using your own cards and content.",
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            entries.groupBy { it.category }.forEach { (category, guides) ->
                item(key = "category:" + category) {
                    Text(category, style = MaterialTheme.typography.titleMedium)
                }
                items(guides, key = { "guide:" + it.definition.id }) { entry ->
                    val saved = progress[entry.definition.id]
                    val resumable = saved?.status in setOf(GuideStatus.ACTIVE, GuideStatus.PAUSED)
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(entry.title, style = MaterialTheme.typography.titleMedium)
                            Text(entry.description, style = MaterialTheme.typography.bodyMedium)
                            if (saved?.status == GuideStatus.COMPLETED) {
                                Text("Completed", style = MaterialTheme.typography.labelMedium)
                            }
                            if (resumable) {
                                Button(onClick = { onResume(entry.definition.id) }) { Text("Resume guide") }
                                TextButton(onClick = { onStart(entry.definition.id) }) { Text("Start again") }
                            } else {
                                Button(onClick = { onStart(entry.definition.id) }) {
                                    Text(if (saved?.status == GuideStatus.COMPLETED) "Replay guide" else "Start guide")
                                }
                            }
                        }
                    }
                }
            }
            if (entries.isEmpty()) item { Text("No guides are available yet.") }
        }
    }
}

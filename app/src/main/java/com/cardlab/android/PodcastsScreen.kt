package com.cardlab.android

import com.cardlab.android.tutorial.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun PodcastsScreen(app: CardLabApp, account: String, onExit: () -> Unit, onJobs: () -> Unit, onSettings: (() -> Unit)? = null, spotify: SpotifyBrowserAdapter, sharedLink: String?, guideAttemptId: String? = null) {
    val store = remember(account) { PodcastStore(app, account) }
    val feeds = remember { PodcastFeeds() }
    val snapshots by app.playlistProcessing.manager.snapshots.collectAsState()
    val library by app.yoto.library.collectAsState()
    val scope = rememberCoroutineScope()
    var recipes by remember(account) { mutableStateOf(emptyList<PodcastRecipe>()) }
    var selectedId by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var busy by remember(account) { mutableStateOf("Loading saved feeds…") }
    var error by remember(account) { mutableStateOf<String?>(null) }
    var saved by remember(account) { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var queueConfirm by remember { mutableStateOf(false) }
    var linkTarget by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }

    fun task(label: String, failure: String, action: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        error = null
        scope.launch {
            try {
                check(app.yoto.processingAccount.value == account)
                action()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = failure }
            finally { busy = "" }
        }
    }
    suspend fun persist(updated: List<PodcastRecipe>) {
        check(app.yoto.processingAccount.value == account)
        withContext(Dispatchers.IO) { store.save(updated) }
        check(app.yoto.processingAccount.value == account)
        recipes = updated
    }
    suspend fun replace(next: PodcastRecipe) = persist(recipes.map { if (it.id == next.id) next else it })
    fun update(next: PodcastRecipe) = task("Saving…", "Podcast settings could not be saved.") { replace(next) }

    LaunchedEffect(store) {
        try {
            recipes = withContext(Dispatchers.IO) { store.load() }
            saved = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "Saved podcast feeds could not be opened." }
        finally { busy = "" }
    }
    val recipe = recipes.firstOrNull { it.id == selectedId }
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    LaunchedEffect(recipe?.id, guideProgress) {
        if (recipe != null && guide?.ownsAttempt(PodcastGuide.ID, guideAttemptId) == true && guideProgress?.stepId == "feed") {
            guide?.ticket()?.let { guide.accept(it, "podcast.feed.ready") }
        }
    }
    val job = snapshots[recipe?.pendingJob]?.takeIf { it.job.accountKey == account }?.job
    val verifiedTarget = job?.takeIf { it.stage == AudioStage.COMPLETE && it.verified }?.playlist?.reference
    val effectiveTarget = verifiedTarget ?: recipe?.target
    val pending = job != null && verifiedTarget == null
    val publicationSelection = recipe?.selected().orEmpty()
    LaunchedEffect(recipe?.id, verifiedTarget) {
        if (recipe != null && verifiedTarget != null && busy.isEmpty() && recipe.pendingJob != null) {
            update(recipe.copy(target = verifiedTarget, pendingJob = null))
        }
    }

    var episodeLimit by remember(recipe?.id) { mutableIntStateOf(40) }
    fun refresh(recipe: PodcastRecipe) {
        task("Refreshing feed…", "Could not refresh this feed. Saved episodes are still available.") {
            replace(recipe.refreshed(feeds.fetch(recipe.url)))
        }
    }
    LaunchedEffect(recipe?.id) {
        if (recipe != null && System.currentTimeMillis() - recipe.refreshedAt > java.util.concurrent.TimeUnit.HOURS.toMillis(6)) {
            refresh(recipe)
        }
    }

    fun back() { if (recipe != null) selectedId = null else onExit() }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HubHeader("Podcasts", ::back, onSettings)
        if (busy.isNotEmpty()) { Text(busy); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (recipe == null) {
            YotoPodcastHandoff()
            Column(Modifier.guideTarget(PodcastGuide.FEED)) {
            key(sharedLink) {
            SpotifyPodcastImport(spotify, sharedLink, feeds, saved && busy.isEmpty() && recipes.size < 12) { match ->
                task("Saving feed…", "Could not save the discovered feed.") {
                    val existing = recipes.firstOrNull { it.url == match.url }
                    if (existing != null) selectedId = existing.id else {
                        val added = PodcastRecipe(match.url, match.feed.title, match.feed.episodes,
                            refreshedAt = System.currentTimeMillis())
                        persist(recipes + added)
                        selectedId = added.id
                    }
                }
            }
            }
            Text("Curated collections")
            Button(onClick = { adding = true }, enabled = saved && busy.isEmpty() && recipes.size < 12) { Text("Add RSS feed") }
            }
            if (recipes.isEmpty() && saved) Text("No podcast feeds saved yet.")
            recipes.forEach { savedFeed ->
                OutlinedButton(onClick = { selectedId = savedFeed.id }, modifier = Modifier.fillMaxWidth()) { Text(savedFeed.title) }
            }
            return@Column
        }

        Text(recipe.title, style = MaterialTheme.typography.titleLarge)
        YotoPodcastHandoff(recipe.url)
        Text("Episodes saved from the last successful refresh.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { refresh(recipe) }, enabled = busy.isEmpty()) { Text("Refresh episodes") }
            TextButton(onClick = { removing = true }, enabled = busy.isEmpty() && !pending) { Text("Remove feed") }
        }
        Text("Listening model", style = MaterialTheme.typography.titleMedium, modifier = Modifier.guideTarget(PodcastGuide.MODE))
        FilterChip(recipe.mode == PodcastMode.FAVOURITES, { update(recipe.copy(mode = PodcastMode.FAVOURITES)) },
            { Text("Familiar favourites") }, enabled = busy.isEmpty())
        FilterChip(recipe.mode == PodcastMode.DISCOVERY, { update(recipe.copy(mode = PodcastMode.DISCOVERY)) },
            { Text("Fresh discoveries") }, enabled = busy.isEmpty())
        Text(if (recipe.mode == PodcastMode.FAVOURITES) "Pin the episodes you want to keep."
            else "New unmarked episodes fill the list after pinned episodes.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { update(recipe.copy(maximum = recipe.maximum - 1)) }, enabled = busy.isEmpty() && recipe.maximum > 1) { Text("−") }
            Text("Up to ${recipe.maximum} episodes", modifier = Modifier.padding(top = 12.dp))
            OutlinedButton(onClick = { update(recipe.copy(maximum = recipe.maximum + 1)) }, enabled = busy.isEmpty() && recipe.maximum < 40) { Text("+") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(recipe.newestFirst, { update(recipe.copy(newestFirst = !recipe.newestFirst)) }, { Text(if (recipe.newestFirst) "Newest first" else "Oldest first") }, enabled = busy.isEmpty())
            FilterChip(recipe.shuffle, { update(recipe.copy(shuffle = !recipe.shuffle)) }, { Text("Shuffle") }, enabled = busy.isEmpty())
        }
        Text("Already listened is a manual marker. CardLAB does not receive player listening history.")
        if (pending) {
            Text("A podcast sync job is awaiting completion.")
            Button(onClick = onJobs) { Text("Open playlist jobs") }
        } else {
            val targetTitle = library.playlists.firstOrNull { it.id == effectiveTarget }?.title
            Text(if (effectiveTarget == null) "The first sync creates a MYO playlist."
                else "Sync updates ${targetTitle ?: "the linked MYO playlist"}.")
            if (effectiveTarget == null) TextButton(onClick = { linkTarget = true }, enabled = busy.isEmpty() && library.playlists.isNotEmpty()) {
                Text("Link existing MYO playlist")
            }
            Button(onClick = { queueConfirm = true }, enabled = busy.isEmpty() && publicationSelection.isNotEmpty(), modifier = Modifier.guideTarget(PodcastGuide.QUEUE)) {
                Text("Queue ${publicationSelection.size} episodes")
            }
        }
        Text("Episodes", style = MaterialTheme.typography.titleMedium)
        recipe.episodes.take(episodeLimit).forEach { episode ->
            key(episode.id) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(episode.title, style = MaterialTheme.typography.titleMedium)
                        if (publicationSelection.any { it.id == episode.id }) Text("In next sync")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val pinned = episode.id in recipe.pinned
                            FilterChip(pinned, {
                                update(recipe.copy(pinned = if (pinned) recipe.pinned - episode.id else recipe.pinned + episode.id))
                            }, { Text("Pin") }, enabled = busy.isEmpty() && (pinned || recipe.pinned.size < 40))
                            val listened = episode.id in recipe.listened
                            FilterChip(listened, {
                                update(recipe.copy(listened = if (listened) recipe.listened - episode.id else recipe.listened + episode.id))
                            }, { Text("Already listened") }, enabled = busy.isEmpty() && (listened || recipe.listened.size < 2_000))
                        }
                    }
                }
            }
        }
        if (episodeLimit < recipe.episodes.size) TextButton(onClick = { episodeLimit += 40 }) { Text("Show more episodes") }
    }
    if (adding) {
        var url by remember { mutableStateOf("") }
        val validated = url.trim().toHttpUrlOrNull()?.takeIf(::publicDownloadUrl)
        AlertDialog(onDismissRequest = { adding = false }, title = { Text("Add podcast RSS feed") },
            text = { Column {
                OutlinedTextField(url, { url = it.take(4_096) }, label = { Text("HTTPS RSS feed URL") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Text("Only add feeds you are allowed to access and use for personal listening.")
            } }, dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
            confirmButton = { TextButton(enabled = validated != null, onClick = {
                adding = false
                val reference = requireNotNull(validated).toString()
                task("Opening feed…", "Could not open this feed. Check the HTTPS RSS URL and access.") {
                    val existing = recipes.firstOrNull { it.url == reference }
                    if (existing != null) selectedId = existing.id else {
                        val feed = feeds.fetch(reference)
                        val added = PodcastRecipe(reference, feed.title, feed.episodes, refreshedAt = System.currentTimeMillis())
                        persist(recipes + added)
                        selectedId = added.id
                    }
                }
            }) { Text("Add permitted feed") } })
    }
    if (recipe != null && removing) AlertDialog(onDismissRequest = { removing = false }, title = { Text("Remove saved feed?") },
        text = { Text("This removes the saved feed and locally marked episodes. Yoto keeps its saved playlist.") },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = {
            removing = false
            task("Removing feed…", "Could not remove this feed.") { persist(recipes.filterNot { it.id == recipe.id }); selectedId = null }
        }) { Text("Remove feed") } })
    if (recipe != null && linkTarget) AlertDialog(onDismissRequest = { linkTarget = false }, title = { Text("Link a personal MYO playlist") },
        text = {
            Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState())) {
                Text("Future podcast syncs can replace the tracks in the selected playlist.")
                library.playlists.forEach { item ->
                    TextButton(onClick = { linkTarget = false; update(recipe.copy(target = item.id)) }) { Text(item.title) }
                }
            }
        }, confirmButton = { TextButton(onClick = { linkTarget = false }) { Text("Cancel") } })
    if (recipe != null && queueConfirm) AlertDialog(onDismissRequest = { queueConfirm = false }, title = { Text("Queue permitted episodes?") },
        text = { Text(if (effectiveTarget == null) "Confirm you can upload these episodes for personal listening. Start the job from Playlist jobs."
            else "Confirm you can upload these episodes for personal listening and replace the tracks in the linked MYO playlist.") },
        dismissButton = { TextButton(onClick = { queueConfirm = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = {
            queueConfirm = false
            task("Saving sync job…", "Could not save this sync job. Check the episode selection or open Playlist jobs.") {
                val id = if (verifiedTarget != null) UUID.randomUUID().toString() else recipe.pendingJob ?: UUID.randomUUID().toString()
                val registry = app.playlistProcessing.permittedAudio
                val references = withContext(Dispatchers.IO) {
                    registry.register(account, publicationSelection.map(PodcastEpisode::url))
                }
                val items = publicationSelection.zip(references).mapIndexed { index, (episode, reference) ->
                    AudioWorkItem(index, episode.title, AudioCandidate(episode.title, emptyList(), null,
                        AudioOrigin.AUTHORIZED_DOWNLOAD, reference))
                }
                val target = effectiveTarget?.let(::CloudPlaylistReceipt)
                val targetTitle = library.playlists.firstOrNull { it.id == effectiveTarget }?.title ?: recipe.title
                replace(recipe.copy(target = effectiveTarget, pendingJob = id))
                val guideTicket = guide?.ticket()?.takeIf { guide.ownsAttempt(PodcastGuide.ID, guideAttemptId) && it.stepId == "submit" }
                app.playlistProcessing.submission.submit(account, AudioCollection(targetTitle, items), id, target)
                if (guideTicket != null) guide?.acceptSubmission(guideTicket, id)
                onJobs()
            }
        }) { Text("Confirm and queue") } })
}

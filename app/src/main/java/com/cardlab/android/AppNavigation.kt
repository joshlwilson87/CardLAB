package com.cardlab.android

internal enum class AppPage(val title: String) {
    Home("Home"), Library("Library"), CreateHub("Create"), Cards("Cards"), Studio("Studio"),
    PlaylistDetail("Playlist details"), Review("Create a playlist"), Podcasts("Podcasts"),
    Jobs("Playlist jobs"), CardManagement("Card management"), History("Write history"), Settings("Settings");

    companion object {
        val destinations = listOf(Home, Library, CreateHub, Cards, Studio)
    }
}

/** A tab selection starts a new path. Shortcuts retain the screen they were opened from. */
internal data class AppNavigation(private val path: List<AppPage> = listOf(AppPage.Home)) {
    val current get() = path.last()
    val canGoBack get() = path.size > 1 || current != AppPage.Home

    fun open(page: AppPage): AppNavigation =
        if (page == current) this else AppNavigation(path + page)

    fun select(page: AppPage): AppNavigation {
        require(page in AppPage.destinations)
        return AppNavigation(listOf(page))
    }

    fun back(): AppNavigation = if (path.size > 1) AppNavigation(path.dropLast(1)) else AppNavigation()

    fun contains(page: AppPage): Boolean = page in path

    fun save(): ArrayList<String> = ArrayList(path.map(AppPage::name))

    companion object {
        fun restore(saved: List<String>?): AppNavigation {
            val pages = saved.orEmpty().map { name -> AppPage.entries.firstOrNull { it.name == name } }
            return if (pages.isEmpty() || pages.any { it == null }) AppNavigation()
            else AppNavigation(pages.filterNotNull())
        }
    }
}

/** Both library and job details use the current account's library to authorize writing. */
internal data class PlaylistCardActions(val canUseDonor: Boolean, val directPayload: ByteArray? = null)

internal fun playlistCardActions(id: String?, connected: Boolean, library: List<Playlist>): PlaylistCardActions {
    if (id == null || !connected || library.none { it.id == id }) return PlaylistCardActions(false)
    val candidate = try {
        com.cardlab.android.nfc.Payload.candidate(id)
    } catch (_: IllegalArgumentException) {
        null
    }
    return PlaylistCardActions(true, candidate)
}

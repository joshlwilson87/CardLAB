package com.cardlab.android

enum class PlaylistImportFormat { CSV, M3U, TEXT }
data class ImportWarning(val row: Int, val message: String)
data class PlaylistImportResult(val playlist: ImportedPlaylist, val warnings: List<ImportWarning>)

object AlternativePlaylistImporter {
    fun parse(title: String, input: String, format: PlaylistImportFormat): PlaylistImportResult {
        require(title.isNotBlank())
        require(input.length <= 5_000_000) { "Playlist exceeds import size limit" }
        val warnings = mutableListOf<ImportWarning>()
        val clean = input.removePrefix("\uFEFF")
        val tracks = when (format) {
            PlaylistImportFormat.CSV -> csv(clean, warnings)
            PlaylistImportFormat.M3U -> m3u(clean, warnings)
            PlaylistImportFormat.TEXT -> clean.lineSequence().mapIndexedNotNull { i, line ->
                val value = line.trim()
                if (value.isEmpty() || value.startsWith("#")) null else named(value, null)
            }.toList()
        }
        return PlaylistImportResult(ImportedPlaylist(title, tracks), warnings)
    }
    private fun named(value: String, duration: Long?): ImportedTrack {
        val parts = value.split(" - ", limit = 2)
        return if (parts.size == 2 && parts.all { it.isNotBlank() })
            ImportedTrack(parts[1].trim(), listOf(parts[0].trim()), duration)
        else ImportedTrack(value.trim(), emptyList(), duration)
    }
    private fun m3u(input: String, warnings: MutableList<ImportWarning>): List<ImportedTrack> {
        val result = mutableListOf<ImportedTrack>()
        var pending: ImportedTrack? = null
        input.lineSequence().forEachIndexed { i, raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:", true) -> {
                    if (pending != null) warnings.add(ImportWarning(i + 1, "Previous EXTINF has no media entry"))
                    val data = line.substringAfter(':')
                    val name = data.substringAfter(',', "").trim()
                    val duration = data.substringBefore(',').toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1000 }?.times(1000)
                    pending = name.takeIf { it.isNotBlank() }?.let { named(it, duration) }
                }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> {
                    val filename = line.substringBefore('?').substringBefore('#').replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')
                    val track = pending ?: filename.takeIf { it.isNotBlank() }?.let { named(it, null) }
                    if (track == null) warnings.add(ImportWarning(i + 1, "Missing track title")) else result.add(track)
                    pending = null
                }
            }
        }
        if (pending != null) warnings.add(ImportWarning(input.lines().size, "EXTINF has no media entry"))
        return result
    }
    private fun csv(input: String, warnings: MutableList<ImportWarning>): List<ImportedTrack> {
        val rows = csvRows(input)
        if (rows.isEmpty()) return emptyList()
        val headers = rows.first().map { it.trim().lowercase(java.util.Locale.ROOT) }
        fun column(vararg names: String) = headers.indexOfFirst { it in names }
        val title = column("title", "track", "track name", "name")
        require(title >= 0) { "CSV requires a title or track name column" }
        val artist = column("artist", "artists", "artist name(s)", "artist name")
        val duration = column("duration_ms", "duration (ms)", "duration ms")
        val id = column("spotify id", "track id", "track uri", "spotify uri")
        return rows.drop(1).mapIndexedNotNull { i, row ->
            fun cell(index: Int) = row.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
            if (row.all { it.isBlank() }) return@mapIndexedNotNull null
            val name = cell(title)
            if (name == null) {
                warnings.add(ImportWarning(i + 2, "Missing track title"))
                null
            } else {
                val rawDuration = cell(duration)
                val ms = rawDuration?.toLongOrNull()?.takeIf { it >= 0 }
                if (rawDuration != null && ms == null) warnings.add(ImportWarning(i + 2, "Invalid duration"))
                ImportedTrack(name, cell(artist)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(), ms, cell(id))
            }
        }
    }
    internal fun csvRows(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var closed = false
        var i = 0
        fun endField() { row.add(field.toString()); field.clear(); closed = false }
        fun endRow() { endField(); rows.add(row.toList()); row.clear() }
        while (i < input.length) {
            val c = input[i++]
            when {
                quoted && c == '"' && input.getOrNull(i) == '"' -> { field.append('"'); i++ }
                quoted && c == '"' -> { quoted = false; closed = true }
                quoted -> field.append(c)
                c == ',' -> endField()
                c == '\r' || c == '\n' -> { if (c == '\r' && input.getOrNull(i) == '\n') i++; endRow() }
                closed -> throw IllegalArgumentException("Unexpected character after quoted CSV field")
                c == '"' -> { require(field.isEmpty()) { "Unexpected CSV quote" }; quoted = true }
                else -> field.append(c)
            }
        }
        require(!quoted) { "Unterminated CSV quoted field" }
        if (field.isNotEmpty() || row.isNotEmpty() || closed) endRow()
        return rows
    }
}

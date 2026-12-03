package com.cardlab.android

import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class AudioFormatInfo(val containerMime: String?, val codecMime: String,
                           val sampleRate: Int?, val channels: Int?, val bitrate: Int?)

fun interface AudioCompatibilityPolicy {
    fun accepts(format: AudioFormatInfo): Boolean
}

interface AudioConverter {
    /** Must produce a complete audio file at destination or throw.
     * Never modify input; remove partial output on failure.
     */
    suspend fun convert(input: File, destination: File, format: AudioFormatInfo)
}

class AndroidAudioPreparation(
    private val compatibility: AudioCompatibilityPolicy,
    private val converter: AudioConverter
) : AudioPreparation {
    private val inspector = AndroidAudioInspector()
    override suspend fun inspect(input: File) = inspector.inspect(input)

    suspend fun format(input: File): AudioFormatInfo = withContext(Dispatchers.IO) {
        val metadata = inspector.inspect(input)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            val tracks = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val audio = tracks.filter { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            check(audio.size == 1) { "Expected exactly one audio track." }
            check(tracks.none { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }) {
                "Video files are not supported for audio import."
            }
            val track = audio.single()
            fun integer(key: String): Int? = if (track.containsKey(key)) track.getInteger(key) else null
            AudioFormatInfo(metadata.mimeType, requireNotNull(track.getString(MediaFormat.KEY_MIME)),
                integer(MediaFormat.KEY_SAMPLE_RATE), integer(MediaFormat.KEY_CHANNEL_COUNT),
                integer(MediaFormat.KEY_BIT_RATE))
        } finally {
            extractor.release()
        }
    }

    override suspend fun prepare(input: File, destination: File): File = withContext(Dispatchers.IO) {
        require(input.canonicalFile != destination.canonicalFile)
        val original = format(input)
        if (compatibility.accepts(original)) return@withContext input
        check(!destination.exists()) { "Prepared destination already exists." }
        try {
            converter.convert(input, destination, original)
            check(destination.isFile && destination.length() > 0)
            check(compatibility.accepts(format(destination))) { "Converted audio is not compatible." }
            destination
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }
}


/** Pass through the cloud-ready containers; other Android-decodable audio is prepared as AAC in MP4. */
internal fun yotoPreparedAudioMime(format: AudioFormatInfo): String? = when {
    format.codecMime == "audio/mpeg" && format.containerMime == "audio/mpeg" -> "audio/mpeg"
    format.codecMime == "audio/mp4a-latm" &&
        format.containerMime in setOf("audio/mp4", "audio/m4a", "audio/x-m4a") -> "audio/mp4"
    else -> null
}

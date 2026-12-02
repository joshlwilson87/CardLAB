package com.cardlab.android

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class PreviewStatus { IDLE, LOADING, READY, PLAYING, PAUSED, ENDED, FAILED }
data class PreviewState(val status: PreviewStatus = PreviewStatus.IDLE, val durationMs: Int = 0)

/** Main-thread controller. The owning screen must close it on disposal.
 * Remote previews must first be acquired through an authorised provider.
 */
class AudioPreview(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private var player: MediaPlayer? = null
    private val mutable = MutableStateFlow(PreviewState())
    val state = mutable.asStateFlow()

    private fun mainThread() = check(Looper.myLooper() == Looper.getMainLooper())
    private fun release() {
        val old = player
        player = null
        old?.release()
    }

    fun load(uri: Uri) {
        require(uri.scheme == "content")
        open { it.setDataSource(app, uri) }
    }
    fun load(file: File) {
        require(file.isFile)
        open { it.setDataSource(file.absolutePath) }
    }
    private fun open(source: (MediaPlayer) -> Unit) {
        mainThread()
        release()
        mutable.value = PreviewState(PreviewStatus.LOADING)
        try {
            val next = MediaPlayer()
            player = next
            next.setOnPreparedListener {
                if (player === it) mutable.value = PreviewState(PreviewStatus.READY, it.duration.coerceAtLeast(0))
            }
            next.setOnCompletionListener {
                if (player === it) mutable.value = mutable.value.copy(status = PreviewStatus.ENDED)
            }
            next.setOnErrorListener { p, _, _ ->
                if (player === p) {
                    release()
                    mutable.value = PreviewState(PreviewStatus.FAILED)
                }
                true
            }
            source(next)
            next.prepareAsync()
        } catch (error: Exception) {
            release()
            mutable.value = PreviewState(PreviewStatus.FAILED)
        }
    }
    fun play() {
        mainThread()
        if (mutable.value.status !in setOf(PreviewStatus.READY, PreviewStatus.PAUSED, PreviewStatus.ENDED)) return
        val p = player ?: return
        if (mutable.value.status == PreviewStatus.ENDED) p.seekTo(0)
        p.start()
        mutable.value = mutable.value.copy(status = PreviewStatus.PLAYING)
    }
    fun pause() {
        mainThread()
        if (mutable.value.status != PreviewStatus.PLAYING) return
        player?.pause()
        mutable.value = mutable.value.copy(status = PreviewStatus.PAUSED)
    }
    fun seek(positionMs: Int) {
        mainThread()
        if (mutable.value.status !in setOf(PreviewStatus.READY, PreviewStatus.PLAYING, PreviewStatus.PAUSED, PreviewStatus.ENDED)) return
        player?.seekTo(positionMs.coerceIn(0, mutable.value.durationMs))
        if (mutable.value.status == PreviewStatus.ENDED) mutable.value = mutable.value.copy(status = PreviewStatus.PAUSED)
    }
    fun positionMs(): Int {
        mainThread()
        return if (mutable.value.status in setOf(PreviewStatus.READY, PreviewStatus.PLAYING, PreviewStatus.PAUSED, PreviewStatus.ENDED))
            player?.currentPosition ?: 0 else 0
    }
    override fun close() {
        mainThread()
        release()
        mutable.value = PreviewState()
    }
}

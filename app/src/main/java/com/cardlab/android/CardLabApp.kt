package com.cardlab.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicBoolean

class CardLabApp : Application(), ImageLoaderFactory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val scanning = AtomicBoolean()
    val updates by lazy { Updates(this) }
    private val artwork by lazy {
        ImageLoader.Builder(this).diskCache {
            DiskCache.Builder().directory(cacheDir.resolve("playlist-artwork")).build()
        }.build()
    }
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    val yoto by lazy {
        YotoClient(this) {
            artwork.memoryCache?.clear()
            artwork.diskCache?.clear()
        }
    }
    // Lazily initialized so ordinary NFC and library use do not require management access.
    val playlistProcessing by lazy {
        val inspector = AndroidAudioInspector()
        PlaylistProcessingServices(
            this, scope, yoto.processingAccount,
            AudioCompatibilityPolicy { format ->
                format.codecMime == "audio/mpeg" && format.containerMime == "audio/mpeg" ||
                    format.codecMime == "audio/mp4a-latm" &&
                    format.containerMime in setOf("audio/mp4", "audio/m4a", "audio/x-m4a")
            },
            { key ->
                YotoAudioGateway(yoto.managementTokenSupplier(key), { file ->
                    val mime = inspector.inspect(file).mimeType
                    when (mime) {
                        "audio/mpeg" -> "audio/mpeg"
                        "audio/mp4", "audio/m4a", "audio/x-m4a" -> "audio/mp4"
                        else -> error("Unsupported prepared audio format.")
                    }
                })
            }
        )
    }

    /** Explicit entry point; never resume uploads merely by opening the app. */
    suspend fun preparePlaylistProcessing() {
        yoto.resolveProcessingAccount()
        playlistProcessing.restore()
    }

    override fun newImageLoader(): ImageLoader = artwork
}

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
    internal val playlistProcessing by lazy {
        val preparation = AndroidAudioPreparation(
            AudioCompatibilityPolicy { yotoPreparedAudioMime(it) != null }, NativeAacConverter()
        )
        PlaylistProcessingServices(
            this, scope, yoto.processingAccount,
            preparation,
            { key ->
                val token = yoto.managementTokenSupplier(key)
                YotoAudioGateway(token, { file ->
                    requireNotNull(yotoPreparedAudioMime(preparation.format(file))) {
                        "Unsupported prepared audio format."
                    }
                }, { reference -> uploadSelectedCover(this, reference, token) })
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

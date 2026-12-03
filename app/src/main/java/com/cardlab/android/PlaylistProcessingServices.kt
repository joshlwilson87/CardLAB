package com.cardlab.android

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** One instance per application. Cloud authorization and format policy must be
 * supplied by the production host; no permissive fallback or mock gateway. */
class PlaylistProcessingServices(
    context: Context,
    scope: CoroutineScope,
    account: StateFlow<String?>,
    compatibility: AudioCompatibilityPolicy,
    gatewayForAccount: suspend (String) -> AudioCloudGateway
) : AutoCloseable {
    private val app = context.applicationContext
    private val store = PrivateAudioJobStore(app)
    private val engine = AudioProcessingEngine(
        store,
        app.noBackupFilesDir.resolve("audio-working"),
        listOf(LocalAudioAcquisition(app)),
        AndroidAudioPreparation(compatibility, NativeAacConverter()),
        { key ->
            check(account.value == key) { "Reconnect the original Yoto account." }
            gatewayForAccount(key)
        }
    )
    val manager = AudioJobManager(store, engine, scope)
    val jobs = PlaylistJobsAdapter(manager, account, scope)
    val submission = PlaylistSubmissionCoordinator(manager, account)

    suspend fun restore() = manager.restore()
    override fun close() = manager.close()
}

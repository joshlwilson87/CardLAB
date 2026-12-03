package com.cardlab.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Work starts only after a visible user action. Durable checkpoints survive service loss. */
class PlaylistProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requested = mutableSetOf<String>()
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val active = AtomicBoolean(true)
    private val app get() = application as CardLabApp
    private val processing get() = app.playlistProcessing

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: Exception) {
            processing.jobs.report("Android could not start foreground processing.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == CANCEL) {
            cancelled.addAll(requested)
            requested.toList().forEach { processing.manager.cancel(it) }
            if (requested.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(JOB)
        val account = intent?.getStringExtra(ACCOUNT)
        if (id == null || account == null || app.yoto.processingAccount.value != account) {
            if (requested.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        if (!requested.add(id)) return START_NOT_STICKY

        val reconcile = intent.getBooleanExtra(RECONCILE, false)
        scope.launch {
            try {
                if (processing.manager.start(id, account, reconcile) { active.get() && id !in cancelled }) {
                    if (id in cancelled || !active.get()) processing.manager.cancel(id)
                    processing.manager.snapshots.first { it[id]?.running != true }
                } else {
                    processing.jobs.report("This job cannot be started. Check its status and active Yoto account.")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                processing.jobs.report("Could not open this saved playlist job.")
            } finally {
                requested.remove(id)
                cancelled.remove(id)
                if (requested.isEmpty()) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        active.set(false)
        requested.toList().forEach { processing.manager.cancel(it) }
        processing.jobs.report("Android paused background processing. Open CardLAB to resume from the last checkpoint.")
        stopSelf()
    }

    override fun onDestroy() {
        active.set(false)
        requested.toList().forEach { processing.manager.cancel(it) }
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Playlist processing", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val cancel = PendingIntent.getService(this, 1, Intent(this, PlaylistProcessingService::class.java).setAction(CANCEL), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("CardLAB playlist processing")
            .setContentText("Open CardLAB to see progress.")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancel processing", cancel).build())
            .build()
    }

    companion object {
        private const val JOB = "job"
        private const val ACCOUNT = "account"
        private const val CANCEL = "cancel"
        private const val RECONCILE = "reconcile"
        private const val CHANNEL = "cardlab-playlist-processing"
        private const val NOTIFICATION_ID = 301
        fun start(context: Context, id: String, account: String, reconcile: Boolean) {
            val intent = Intent(context, PlaylistProcessingService::class.java)
                .putExtra(JOB, id).putExtra(ACCOUNT, account).putExtra(RECONCILE, reconcile)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

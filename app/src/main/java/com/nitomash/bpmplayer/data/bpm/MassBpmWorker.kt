package com.nitomash.bpmplayer.data.bpm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.nitomash.bpmplayer.MainActivity
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.db.BpmDatabase
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

@Singleton
class MassBpmNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var visible = false

    @Synchronized
    fun setVisible(value: Boolean) {
        visible = value
        if (value) manager.cancel(DONE_ID)
    }

    private fun notification(id: String, done: Boolean, progress: Int, total: Int, bars: Boolean) =
        NotificationCompat.Builder(context, CHANNEL).apply {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN
                putExtra(EXTRA_SESSION, id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            setSmallIcon(R.drawable.ic_bpm_processing)
            setContentTitle(context.getString(if (bars) {
                if (done) R.string.bars_notification_done else R.string.bars_detection
            } else {
                if (done) R.string.mass_notification_done else R.string.mass_notification_title
            }))
            setContentText(context.getString(if (done) R.string.mass_notification_review else R.string.mass_notification_progress, progress, total))
            setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            setAutoCancel(done)
            setOngoing(!done)
            setOnlyAlertOnce(true)
            if (!done) setProgress(total, progress, total == 0)
        }.build()

    private fun channel(bars: Boolean) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(if (bars) R.string.bars_detection else R.string.mass_notification_title), NotificationManager.IMPORTANCE_LOW))
    }

    suspend fun foreground(id: String, progress: Int, total: Int): ForegroundInfo {
        val bars = settingsRepository.current().tempoInBars
        channel(bars)
        val notification = notification(id, false, progress, total, bars)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(FOREGROUND_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(FOREGROUND_ID, notification)
    }

    suspend fun completed(id: String) {
        val bars = settingsRepository.current().tempoInBars
        synchronized(this) {
            if (visible) return
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            channel(bars)
            manager.notify(DONE_ID, notification(id, true, 0, 0, bars))
        }
    }

    fun clear() = manager.cancel(DONE_ID)

    companion object {
        const val ACTION_OPEN = "com.nitomash.bpmplayer.OPEN_MASS_BPM"
        const val EXTRA_SESSION = "session_id"
        private const val CHANNEL = "mass_bpm"
        private const val FOREGROUND_ID = 4202
        private const val DONE_ID = 4203
    }
}

@HiltWorker
class MassBpmWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val database: BpmDatabase,
    private val detector: AutoBpmDetector,
    private val notifier: MassBpmNotifier,
    private val gate: MassBpmGate,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_SESSION) ?: return Result.failure()
        val dao = database.massBpmDao()
        if (dao.current()?.let { it.id != id || it.state != "running" } != false) return Result.success()
        val items = dao.items(id)
        val pending = pendingMassBpmItems(items)
        val tracks = database.trackDao().getByIds(pending.map { it.trackId })
        val todo = orderMassBpmItems(pending, tracks)
        val queue = ConcurrentLinkedQueue(todo)
        val completed = AtomicInteger(items.size - todo.size)
        val lastNotification = AtomicLong()
        try {
            setForeground(notifier.foreground(id, completed.get(), items.size))
            coroutineScope {
                repeat(min(BpmDetectionDispatcher.permits, todo.size)) {
                    launch {
                        while (true) {
                            val item = queue.poll() ?: break
                            dao.setItemState(id, item.trackId, "detecting")
                            val caller = currentCoroutineContext()
                            val result = try {
                                detector.detect(item.trackId, item.originalBpm, item.originalSource) {
                                    caller.ensureActive()
                                    true
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                BpmDetectionResult.Failure(BpmDetectionFailure.DECODE_FAILED)
                            }
                            when (result) {
                                is BpmDetectionResult.Success -> dao.setResult(id, item.trackId, result.bpm, BpmSource.AUTO, "done")
                                is BpmDetectionResult.Failure -> dao.setResult(id, item.trackId, null, null, "failed")
                            }
                            val count = completed.incrementAndGet()
                            val now = android.os.SystemClock.elapsedRealtime()
                            val last = lastNotification.get()
                            if (now - last >= 1000 && lastNotification.compareAndSet(last, now)) {
                                setForeground(notifier.foreground(id, count, items.size))
                            }
                        }
                    }
                }
            }
            gate.mutex.withLock {
                if (dao.transition(id, "running", "completed") == 1) {
                    notifier.completed(id)
                }
            }
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.retry()
        }
    }

    companion object { const val KEY_SESSION = "session" }
}

package com.mtrupiano.musicka.data.scan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mtrupiano.musicka.MusickaApp
import com.mtrupiano.musicka.R
import com.mtrupiano.musicka.data.ScanSettings
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Schedules library scans with WorkManager, so music added to a share shows up without a manual rescan:
 * a periodic scan of every source, and a one-off scan of shares when the app opens and they're stale.
 * Shares that can't be reached safely at that moment (not on a trusted network) are skipped quietly by
 * [LibraryScanner.scanNow]; the next run picks them up.
 */
class BackgroundScans(private val context: Context) {
    private val workManager get() = WorkManager.getInstance(context)

    /** Starts, changes or stops the periodic scan to match [settings]. */
    fun apply(settings: ScanSettings) {
        val hours = settings.interval.hours
        if (hours == null) {
            workManager.cancelUniqueWork(PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<LibraryScanWorker>(hours, TimeUnit.HOURS)
            .setConstraints(constraints(settings))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        // UPDATE keeps the current schedule's timing when only the constraints or interval change.
        workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /**
     * Queues a scan of network shares not scanned within [STALE_AFTER_MS], e.g. on app start. Does
     * nothing when background scanning is off or a scan like it is already queued.
     */
    fun scanStaleShares(settings: ScanSettings, sources: List<SourceEntity>, now: Long = System.currentTimeMillis()) {
        if (settings.interval.hours == null || !sharesDue(sources, now)) return
        val request = OneTimeWorkRequestBuilder<LibraryScanWorker>()
            .setConstraints(constraints(settings))
            .setInputData(workDataOf(KEY_SHARES_ONLY to true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(STALE_SHARES, ExistingWorkPolicy.KEEP, request)
    }

    /** When the next periodic scan may run, or null if none is scheduled. */
    fun nextScan(): Flow<Long?> = workManager.getWorkInfosForUniqueWorkFlow(PERIODIC).map { infos ->
        infos.firstOrNull { !it.state.isFinished }?.nextScheduleTimeMillis?.takeIf { it in 1 until Long.MAX_VALUE }
    }

    private fun constraints(settings: ScanSettings) = Constraints.Builder()
        .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresCharging(settings.chargingOnly)
        .setRequiresBatteryNotLow(true)
        .build()

    companion object {
        private const val PERIODIC = "library-scan"
        private const val STALE_SHARES = "library-scan-stale-shares"
        const val KEY_SHARES_ONLY = "sharesOnly"
        private const val RETRY_BACKOFF_MINUTES = 15L
        const val STALE_AFTER_MS = 60 * 60 * 1000L

        /** Whether any enabled share hasn't been scanned within [STALE_AFTER_MS]. */
        fun sharesDue(sources: List<SourceEntity>, now: Long): Boolean = sources.any {
            it.enabled && it.type == SourceType.SMB && (it.lastScanAt ?: 0L) < now - STALE_AFTER_MS
        }
    }
}

/** Runs a background scan; see [BackgroundScans]. */
class LibraryScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as MusickaApp).container
        val sharesOnly = inputData.getBoolean(BackgroundScans.KEY_SHARES_ONLY, false)
        val outcomes = coroutineScope {
            // Small scans finish quietly; a long one shows progress, and as a foreground job it isn't
            // stopped after the usual ten minutes.
            val progress = launch { showProgressOnceLarge(container.scanner) }
            try {
                container.scanner.scanNow(background = true) { !sharesOnly || it.type == SourceType.SMB }
            } finally {
                progress.cancel()
            }
        }
        return when (decide(outcomes, runAttemptCount)) {
            Decision.RETRY -> Result.retry()
            Decision.SUCCESS -> Result.success()
        }
    }

    private suspend fun showProgressOnceLarge(scanner: LibraryScanner) {
        scanner.state.first { it.running && it.total >= FOREGROUND_THRESHOLD }
        while (true) {
            val state = scanner.state.value
            if (state.running) {
                try {
                    setForeground(foregroundInfo(state))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Android may refuse a foreground service from the background; scan on regardless.
                    Log.i(TAG, "Couldn't show scan progress as a foreground job", e)
                    return
                }
            }
            delay(PROGRESS_INTERVAL_MS)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo((applicationContext as MusickaApp).container.scanner.state.value)

    private fun foregroundInfo(state: ScanState): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Library scans", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while new music is added to your library in the background"
            }
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(state.sourceName?.let { "Scanning $it" } ?: "Scanning library")
            .setContentText(state.phase)
            .setProgress(state.total, state.processed, state.total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    enum class Decision { SUCCESS, RETRY }

    companion object {
        private const val TAG = "LibraryScanWorker"
        private const val CHANNEL = "library-scan"
        private const val NOTIFICATION_ID = 0x5CA9
        /** Files to read tags from before a scan counts as long enough to show. */
        private const val FOREGROUND_THRESHOLD = 50
        private const val PROGRESS_INTERVAL_MS = 2_000L
        private const val MAX_ATTEMPTS = 3

        /**
         * Retries (with backoff) only when a share dropped mid-scan, a few times at most. Skipped
         * shares, rejected passwords and other failures wait for the next scheduled run.
         */
        fun decide(outcomes: List<ScanOutcome>, runAttemptCount: Int): Decision =
            if (ScanOutcome.NETWORK_ERROR in outcomes && runAttemptCount + 1 < MAX_ATTEMPTS) Decision.RETRY else Decision.SUCCESS
    }
}

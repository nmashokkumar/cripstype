package com.crisptype.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings

/**
 * Lightweight OS-scheduled watchdog that restarts [CrispOverlayService] after a Recents
 * task removal, reboot, or aggressive background reclaim whenever the user has enabled
 * the overlay and accessibility service.
 */
class OverlayRecoveryJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext
        val settings = SettingsStore(ctx)
        val shouldRun = settings.overlayEnabled &&
            Settings.canDrawOverlays(ctx) &&
            BackgroundPersistenceHelper.isAccessibilityServiceEnabled(ctx)

        if (shouldRun && !CrispOverlayService.isServiceRunning) {
            CrispOverlayService.start(ctx, allowMicForeground = false)
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val JOB_ID_PERIODIC = 9001
        private const val JOB_ID_IMMEDIATE = 9002
        private const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L

        fun schedulePeriodic(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val existing = scheduler.getPendingJob(JOB_ID_PERIODIC)
            if (existing != null) return

            val job = JobInfo.Builder(
                JOB_ID_PERIODIC,
                ComponentName(context, OverlayRecoveryJobService::class.java),
            )
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(job) }
        }

        fun scheduleImmediateRespawn(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return
            val job = JobInfo.Builder(
                JOB_ID_IMMEDIATE,
                ComponentName(context, OverlayRecoveryJobService::class.java),
            )
                .setMinimumLatency(250L)
                .setOverrideDeadline(750L)
                .build()
            runCatching { scheduler.schedule(job) }
        }
    }
}

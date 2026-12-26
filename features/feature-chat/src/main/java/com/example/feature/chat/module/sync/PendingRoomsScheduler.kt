package com.example.feature.chat.module.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Runs [PendingRoomsWorker] once there is a network, to finish pending joins and leaves in the background. */
interface PendingRoomsScheduler {
    /** Queues the job, unless one is already queued or running (it picks up rooms that became pending meanwhile). */
    fun schedule()

    /** Drops the queued job: on sign out and on a server-mode switch. */
    fun cancel()
}

@Singleton
class WorkManagerPendingRoomsScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : PendingRoomsScheduler {
    companion object {
        const val WORK_NAME = "chat-pending-rooms"
        private const val BACKOFF_SECONDS = 30L
    }

    override fun schedule() {
        val request = OneTimeWorkRequestBuilder<PendingRoomsWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            // 30 s, 1 min, 2 min, 4 min between the attempts.
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

}

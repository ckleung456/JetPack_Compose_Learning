package com.example.feature.chat.module.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingRoomsSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scheduler = WorkManagerPendingRoomsScheduler(context)

    @Before
    fun setUp() = WorkManagerTestInitHelper.initializeTestWorkManager(context)

    private fun work(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(WorkManagerPendingRoomsScheduler.WORK_NAME).get()

    @Test
    fun `queues one job that waits for a network, however often it's asked`() {
        scheduler.schedule()
        scheduler.schedule()

        val queued = work().single()
        assertEquals(WorkInfo.State.ENQUEUED, queued.state)
        assertEquals(NetworkType.CONNECTED, queued.constraints.requiredNetworkType)
    }

    @Test
    fun `cancel drops the queued job`() {
        scheduler.schedule()

        scheduler.cancel()

        assertEquals(WorkInfo.State.CANCELLED, work().single().state)
    }
}

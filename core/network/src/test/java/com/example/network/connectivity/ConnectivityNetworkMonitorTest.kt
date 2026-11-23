package com.example.network.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(AndroidJUnit4::class)
class ConnectivityNetworkMonitorTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val monitor = ConnectivityNetworkMonitor(context)

    private fun callback() = shadowOf(manager).networkCallbacks.single()

    private fun setActiveNetworkHasInternet(hasInternet: Boolean) {
        val capabilities = ShadowNetworkCapabilities.newInstance()
        if (hasInternet) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
    }

    @Test
    fun `emits the current state first`() = runTest {
        setActiveNetworkHasInternet(true)
        monitor.isOnline.test { assertEquals(true, awaitItem()) }

        setActiveNetworkHasInternet(false)
        monitor.isOnline.test { assertEquals(false, awaitItem()) }
    }

    @Test
    fun `stays online while any network is up and skips repeats`() = runTest {
        setActiveNetworkHasInternet(false)
        val wifi = ShadowNetwork.newInstance(1)
        val cellular = ShadowNetwork.newInstance(2)

        monitor.isOnline.test {
            assertEquals(false, awaitItem())
            callback().onAvailable(wifi)
            assertEquals(true, awaitItem())
            callback().onAvailable(cellular)
            callback().onLost(wifi)
            expectNoEvents()
            callback().onLost(cellular)
            assertEquals(false, awaitItem())
        }
    }

    @Test
    fun `unregisters its callback when collection stops`() = runTest {
        monitor.isOnline.test {
            awaitItem()
            assertEquals(1, shadowOf(manager).networkCallbacks.size)
        }
        assertTrue(shadowOf(manager).networkCallbacks.isEmpty())
    }
}

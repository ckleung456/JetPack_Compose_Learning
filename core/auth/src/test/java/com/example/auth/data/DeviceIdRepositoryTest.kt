package com.example.auth.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.auth.FakePreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIdRepositoryTest {
    private val key = stringPreferencesKey("auth.deviceId")
    private val sessionStore = FakePreferencesDataStore()
    private val appStore = FakePreferencesDataStore()

    @Test
    fun `creates one id and keeps it, in the session store`() = runTest {
        val id = DeviceIdRepository(sessionStore, appStore).deviceId()
        assertEquals(id, DeviceIdRepository(sessionStore, appStore).deviceId())
        assertEquals(id, sessionStore.data.first()[key])
        assertNull(appStore.data.first()[key])
    }

    @Test
    fun `moves the id an older version kept in the app store`() = runTest {
        appStore.edit { it[key] = "old-install-id" }

        assertEquals("old-install-id", DeviceIdRepository(sessionStore, appStore).deviceId())
        assertEquals("old-install-id", sessionStore.data.first()[key])
        assertNull(appStore.data.first()[key]) // the backed-up store no longer has it
    }

    @Test
    fun `an install restored without the session store gets a new id`() = runTest {
        val first = DeviceIdRepository(sessionStore, appStore).deviceId()
        // Another phone restored from a backup: the app store came along, the session store didn't.
        val restored = DeviceIdRepository(FakePreferencesDataStore(), appStore).deviceId()
        assertNotEquals(first, restored)
    }
}

package com.example.auth.mode

import com.example.auth.FakePreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import javax.inject.Provider

class ServerModeRepositoryTest {
    private val changes = mutableListOf<Pair<AppMode, AppMode>>()
    private val store = FakePreferencesDataStore()
    private fun repository() = ServerModeRepositoryImpl(store, Provider { setOf(ModeChangeHook { from, to -> changes += from to to }) })

    @Test
    fun `starts unset and remembers the choice`() = runTest {
        assertEquals(AppMode.UNSET, repository().current())
        repository().setMode(AppMode.LOCAL)
        assertEquals(AppMode.LOCAL, repository().mode.first())
    }

    @Test
    fun `hooks run only when switching between the server and no server`() = runTest {
        val repo = repository()
        repo.setMode(AppMode.SERVER) // the first answer: nothing to clean up
        repo.setMode(AppMode.SERVER) // no change
        repo.setMode(AppMode.LOCAL)
        repo.setMode(AppMode.UNSET) // back to asking (tests): no clean up either
        assertEquals(listOf(AppMode.SERVER to AppMode.LOCAL), changes)
    }

    @Test
    fun `a failing hook does not stop the switch`() = runTest {
        val repo = ServerModeRepositoryImpl(store, Provider { setOf(ModeChangeHook { _, _ -> error("boom") }) })
        repo.setMode(AppMode.SERVER)
        repo.setMode(AppMode.LOCAL)
        assertEquals(AppMode.LOCAL, repo.current())
    }
}

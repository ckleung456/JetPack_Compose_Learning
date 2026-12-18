package com.example.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushProviderSelectorTest {

    private class FakeProvider(
        override val type: PushType,
        override val priority: Int,
        private val available: Boolean,
    ) : PushProvider {
        override fun isAvailable() = available
        override suspend fun fetchToken(): String? = "token-$type"
    }

    @Test
    fun `picks FCM when Google Play services are available`() {
        val selector = PushProviderSelector(
            setOf(FakeProvider(PushType.HMS, 1, true), FakeProvider(PushType.FCM, 0, true))
        )
        assertEquals(PushType.FCM, selector.select()?.type)
    }

    @Test
    fun `falls back to HMS on a Huawei phone without Google Play services`() {
        val selector = PushProviderSelector(
            setOf(FakeProvider(PushType.FCM, 0, false), FakeProvider(PushType.HMS, 1, true))
        )
        assertEquals(PushType.HMS, selector.select()?.type)
    }

    @Test
    fun `falls back to JPush on a Chinese phone with neither Google Play services nor HMS`() {
        val selector = PushProviderSelector(
            setOf(
                FakeProvider(PushType.FCM, 0, false),
                FakeProvider(PushType.HMS, 1, false),
                FakeProvider(PushType.JPUSH, 2, true),
            )
        )
        assertEquals(PushType.JPUSH, selector.select()?.type)
    }

    @Test
    fun `prefers FCM and HMS over JPush when they are available`() {
        val jpush = FakeProvider(PushType.JPUSH, 2, true)
        assertEquals(
            PushType.FCM,
            PushProviderSelector(setOf(jpush, FakeProvider(PushType.FCM, 0, true))).select()?.type,
        )
        assertEquals(
            PushType.HMS,
            PushProviderSelector(setOf(jpush, FakeProvider(PushType.HMS, 1, true))).select()?.type,
        )
    }

    @Test
    fun `returns null when no channel is available`() {
        val selector = PushProviderSelector(
            setOf(FakeProvider(PushType.FCM, 0, false), FakeProvider(PushType.HMS, 1, false))
        )
        assertNull(selector.select())
    }
}

package com.example.feature.video.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.feature.video.model.domain.PlaybackEngineType
import com.example.feature.video.model.domain.Video
import com.example.feature.video.player.common.MediaSourceFactoryProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Real engines on Robolectric: window bindings, slot reuse and release. Media points at local files that don't exist. */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackEnginesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cache by lazy { SimpleCache(folder.newFolder("cache"), NoOpCacheEvictor(), StandaloneDatabaseProvider(context)) }
    private val factory by lazy { DefaultPlaybackEngineFactory(context, MediaSourceFactoryProvider(context, cache), PreloadConfig()) }

    private fun items(range: IntRange) = range.associateWith { i ->
        Video("video-$i", "Video $i", "@a", "", "file:///nonexistent/$i.mp4", null)
    }

    @After
    fun tearDown() {
        cache.release()
    }

    @Test
    fun `preload manager binds its single player to the current page only`() {
        val engine = factory.create(PlaybackEngineType.PRELOAD_MANAGER)
        engine.updateWindow(0, items(0..4))
        val player = engine.players.value.getValue(0)
        assertEquals(setOf(0), engine.players.value.keys)

        engine.updateWindow(1, items(0..4))
        assertEquals(setOf(1), engine.players.value.keys)
        assertSame(player, engine.players.value.getValue(1))

        engine.play()
        engine.seekTo(500)
        engine.release()
        assertTrue(engine.players.value.isEmpty())
        engine.play() // no-op after release, no crash
    }

    @Test
    fun `player pool keeps previous, current and next, reusing slots as the window moves`() {
        val engine = factory.create(PlaybackEngineType.PLAYER_POOL)
        engine.updateWindow(0, items(0..4))
        assertEquals(setOf(0, 1), engine.players.value.keys)

        engine.updateWindow(1, items(0..4))
        val atOne = engine.players.value
        assertEquals(setOf(0, 1, 2), atOne.keys)

        engine.updateWindow(2, items(0..4))
        val atTwo = engine.players.value
        assertEquals(setOf(1, 2, 3), atTwo.keys)
        // 1 and 2 kept their players (and buffers); 3 took the slot 0 left.
        assertSame(atOne.getValue(1), atTwo.getValue(1))
        assertSame(atOne.getValue(2), atTwo.getValue(2))
        assertSame(atOne.getValue(0), atTwo.getValue(3))
        assertEquals(3, atTwo.values.toSet().size)

        engine.release()
        assertTrue(engine.players.value.isEmpty())
    }

    @Test
    fun `engines skip items that haven't loaded yet`() {
        val engine = factory.create(PlaybackEngineType.PLAYER_POOL)
        engine.updateWindow(5, items(5..5))
        assertEquals(setOf(5), engine.players.value.keys)

        val preload = factory.create(PlaybackEngineType.PRELOAD_MANAGER)
        preload.updateWindow(3, emptyMap())
        assertTrue(preload.players.value.isEmpty())
        engine.release()
        preload.release()
    }
}

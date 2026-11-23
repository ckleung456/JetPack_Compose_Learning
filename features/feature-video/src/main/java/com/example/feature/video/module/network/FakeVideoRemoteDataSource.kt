package com.example.feature.video.module.network

import com.example.feature.video.model.network.VideoDto
import com.example.feature.video.model.network.VideoPageDto
import kotlinx.coroutines.delay
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

/**
 * Tunes the fake API.
 *
 * @param minDelayMillis the shortest pretend network delay.
 * @param maxDelayMillis the longest pretend network delay.
 * @param failureRate the share of calls (0.0 to 1.0) that fail with an [IOException], to exercise retries.
 * @param totalVideos how long the feed is; the sample videos repeat to fill it.
 * @param reportsTotal whether responses include [totalVideos]. Off by default, like most feed APIs (cursor based, no
 *   count): the list then grows page by page and the screen shows a load-more page past the last loaded video. On,
 *   the list knows its length up front and shows placeholders for videos not loaded yet.
 */
data class FakeApiConfig(
    val minDelayMillis: Long = 600,
    val maxDelayMillis: Long = 1_500,
    val failureRate: Double = 0.0,
    val totalVideos: Int = 60,
    val reportsTotal: Boolean = false,
    val random: Random = Random.Default,
) {
    init {
        require(minDelayMillis in 0..maxDelayMillis) { "Delay range is invalid" }
        require(failureRate in 0.0..1.0) { "failureRate must be between 0 and 1" }
        require(totalVideos >= 0) { "totalVideos must not be negative" }
    }
}

/**
 * Pretends to be a remote feed API: it waits a random delay, sometimes fails (see [FakeApiConfig.failureRate]), and
 * pages through a stable catalog built from public sample videos that ExoPlayer can play directly.
 */
@Singleton
class FakeVideoRemoteDataSource @Inject constructor(
    private val config: FakeApiConfig,
) : VideoRemoteDataSource {

    override suspend fun getVideos(offset: Int, limit: Int): VideoPageDto {
        require(offset >= 0 && limit > 0) { "offset must be >= 0 and limit > 0" }
        val wait = if (config.maxDelayMillis == 0L) 0L else config.random.nextLong(config.minDelayMillis, config.maxDelayMillis + 1)
        if (wait > 0) delay(wait.milliseconds)
        if (config.failureRate > 0 && config.random.nextDouble() < config.failureRate) {
            throw IOException("Simulated network failure")
        }
        val end = minOf(offset + limit, config.totalVideos)
        return VideoPageDto(
            videos = (offset until end).map(::videoAt),
            offset = offset,
            nextOffset = end.takeIf { it < config.totalVideos },
            total = config.totalVideos.takeIf { config.reportsTotal },
        )
    }

    private fun videoAt(index: Int): VideoDto {
        val sample = SAMPLES[index % SAMPLES.size]
        val round = index / SAMPLES.size
        return VideoDto(
            id = "video-$index",
            title = if (round == 0) sample.title else "${sample.title} #${round + 1}",
            author = sample.author,
            description = sample.description,
            url = sample.url,
            thumbnailUrl = sample.thumbnail,
        )
    }

    private data class Sample(val title: String, val author: String, val description: String, val url: String, val thumbnail: String?)

    internal companion object {
        private const val MEDIA3 = "https://storage.googleapis.com/exoplayer-test-media-0"
        private const val TEST_VIDEOS = "https://test-videos.co.uk/vids"
        private const val MDN = "https://interactive-examples.mdn.mozilla.net/media/cc0-videos"

        private fun clip(title: String, author: String, description: String, url: String) = Sample(title, author, description, url, thumbnail = null)

        /**
         * Freely hosted test media that ExoPlayer plays directly (checked reachable when written; Google's old
         * gtv-videos-bucket now answers 403). None of these hosts has stable poster images, so thumbnails are null and
         * the page stays black until the first frame.
         */
        private val SAMPLES = listOf(
            // Media3's own short-form demo clips: portrait, a few seconds each, the closest to a real feed.
            clip("Short clip 1", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_1.mp4"),
            clip("Short clip 2", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_2.mp4"),
            clip("Short clip 3", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_3.mp4"),
            clip("Big Buck Bunny (HLS)", "@mux", "Adaptive HLS test stream.", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
            clip("Short clip 4", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_4.mp4"),
            clip("Short clip 5", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_5.mp4"),
            clip("Short clip 6", "@media3", "From Media3's short-form demo set.", "$MEDIA3/shortform_6.mp4"),
            clip("Jellyfish", "@testvideos", "Ten seconds of jellyfish.", "$TEST_VIDEOS/jellyfish/mp4/h264/720/Jellyfish_720_10s_2MB.mp4"),
            clip("Sintel", "@blender", "A lonely young woman searches for her baby dragon.", "$TEST_VIDEOS/sintel/mp4/h264/720/Sintel_720_10s_2MB.mp4"),
            clip("Big Buck Bunny", "@blender", "A giant rabbit with a heart bigger than himself.", "$TEST_VIDEOS/bigbuckbunny/mp4/h264/720/Big_Buck_Bunny_720_10s_2MB.mp4"),
            clip("Bip Bop (HLS)", "@apple", "Basic HLS test stream.", "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/bipbop_4x3_variant.m3u8"),
            clip("Flower", "@mdn", "A flower in the breeze (CC0).", "$MDN/flower.mp4"),
            clip("Friday", "@mdn", "Friday vibes (CC0).", "$MDN/friday.mp4"),
            clip("Tears of Steel (HLS)", "@unified", "Warriors and scientists try to save the world.", "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8"),
            clip("Bip Bop advanced (HLS)", "@apple", "fMP4 HLS with several renditions.", "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8"),
            clip("Big Buck Bunny 180p", "@media3", "A small, quick-loading rendition.", "$MEDIA3/BigBuckBunny_320x180.mp4"),
        )

        val SAMPLE_COUNT: Int get() = SAMPLES.size
    }
}

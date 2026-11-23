package com.example.feature.video.ui.components

object VideoTestTags {
    const val PAGER = "video_pager"
    const val PAGE_PREFIX = "video_page_"
    const val AUTOPLAY_TOGGLE = "video_autoplay_toggle"
    const val SETTINGS_BUTTON = "video_settings_button"
    const val SETTINGS_SHEET = "video_settings_sheet"
    const val SETTINGS_AUTOPLAY_SWITCH = "video_settings_autoplay_switch"
    const val ENGINE_OPTION_PREFIX = "video_engine_"
    const val ENGINE_CHIP = "video_engine_chip"
    const val PLAY_ICON = "video_play_icon"
    const val BUFFERING = "video_buffering"
    const val ITEM_ERROR = "video_item_error"
    const val FEED_ERROR = "video_feed_error"
    const val FEED_LOADING = "video_feed_loading"
    const val OFFLINE = "video_offline"
    const val LOAD_MORE = "video_load_more"
    const val LOAD_MORE_ERROR = "video_load_more_error"
    const val END_OF_FEED = "video_end_of_feed"

    fun page(index: Int) = "$PAGE_PREFIX$index"
}

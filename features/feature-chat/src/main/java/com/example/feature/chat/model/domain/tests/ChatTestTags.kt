package com.example.feature.chat.model.domain.tests

object ChatTestTags {
    const val FAB = "chat_fab"
    const val FAB_BADGE = "chat_fab_badge"
    const val ROOM_LIST = "chat_room_list"
    const val CREATE_ROOM = "chat_create_room"
    const val SEARCH = "chat_search"
    const val ACCOUNT_MENU = "chat_account_menu"
    const val EDIT_NAME = "chat_edit_name"
    const val SIGN_OUT = "chat_sign_out"
    const val SIGN_OUT_EVERYWHERE = "chat_sign_out_everywhere"
    const val DIALOG_INPUT = "chat_dialog_input"
    const val DIALOG_CONFIRM = "chat_dialog_confirm"
    const val DIALOG_DISMISS = "chat_dialog_dismiss"
    const val DELETE_MENU_ITEM = "chat_delete_menu_item"
    const val MESSAGES = "chat_messages"
    const val LOADING_OLDER = "chat_loading_older"
    const val INPUT = "chat_input"
    const val SEND = "chat_send"
    const val OFFLINE_BANNER = "chat_offline_banner"

    fun room(roomId: String) = "chat_room_$roomId"

    /** The open room screen, so end-to-end tests can tell which room is showing. */
    fun roomScreen(roomId: String) = "chat_room_screen_$roomId"
    fun searchResult(roomId: String) = "chat_search_result_$roomId"
    fun roomPending(roomId: String) = "chat_room_pending_$roomId"
    fun roomRetry(roomId: String) = "chat_room_retry_$roomId"
    fun roomBusy(roomId: String) = "chat_room_busy_$roomId"
    fun message(id: String) = "chat_message_$id"
    fun resend(id: String) = "chat_resend_$id"
    fun deletedUser(id: String) = "chat_deleted_user_$id"
}
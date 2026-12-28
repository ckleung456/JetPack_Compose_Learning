package com.example.feature.chat.module.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomPending
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.local.ChatRoomWithUnread
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {

    /** Joined rooms with their unread counts, most recently active first. */
    @Query(
        """
        SELECT r.*, (
            SELECT COUNT(*) FROM chat_messages m
            WHERE m.roomId = r.roomId AND m.isMine = 0 AND m.sentAt > r.lastReadAt
        ) AS unreadCount
        FROM chat_rooms r
        ORDER BY COALESCE(r.lastMessageAt, r.joinedAt) DESC
        """
    )
    fun observeRooms(): Flow<List<ChatRoomWithUnread>>

    @Query(
        """
        SELECT COUNT(*) FROM chat_messages m
        INNER JOIN chat_rooms r ON m.roomId = r.roomId
        WHERE m.isMine = 0 AND m.sentAt > r.lastReadAt
        """
    )
    fun observeTotalUnread(): Flow<Int>

    @Query("SELECT * FROM chat_rooms WHERE roomId = :roomId")
    fun observeRoom(roomId: String): Flow<ChatRoomEntity?>

    @Query("SELECT * FROM chat_rooms WHERE roomId = :roomId")
    suspend fun getRoom(roomId: String): ChatRoomEntity?

    @Query("SELECT * FROM chat_rooms")
    suspend fun getRooms(): List<ChatRoomEntity>

    /** A join or leave is waiting for the server ([pending]), or the server has confirmed it (null). */
    @Query("UPDATE chat_rooms SET pending = :pending WHERE roomId = :roomId")
    suspend fun setPending(roomId: String, pending: RoomPending?)

    /**
     * The newest [limit] messages, newest first, for a bottom-anchored (reversed) list. Messages still on their way (no seq yet) are newest; the
     * rest follow the server's order (seq), and messages from before sequence numbers (null seq) by time, oldest last.
     * While the room has a gap ([ChatRoomEntity.gapBeforeSeq]), messages below it are left out, so the list ends at
     * the gap and scrolling there loads it; they come back once the gap is closed.
     */
    @Query(
        """
        SELECT * FROM chat_messages WHERE roomId = :roomId
            AND (
                (SELECT gapBeforeSeq FROM chat_rooms WHERE roomId = :roomId) IS NULL
                OR (seq IS NULL AND status != 'SENT')
                OR seq >= (SELECT gapBeforeSeq FROM chat_rooms WHERE roomId = :roomId)
            )
        ORDER BY (seq IS NULL AND status != 'SENT') DESC, seq DESC, sentAt DESC
        LIMIT :limit
        """
    )
    fun observeMessages(roomId: String, limit: Int): Flow<List<ChatMessageEntity>>

    /** The accounts [senderIds] were deleted: label every message they sent. */
    @Query("UPDATE chat_messages SET senderDeleted = 1 WHERE senderId IN (:senderIds) AND senderDeleted = 0")
    suspend fun markSendersDeleted(senderIds: List<String>)

    @Query("SELECT * FROM chat_messages WHERE id = :id")
    suspend fun getMessage(id: String): ChatMessageEntity?

    /** Returns -1 when the room already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRoom(room: ChatRoomEntity): Long

    /** Returns -1 when a message with this id is already stored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query(
        """
        UPDATE chat_rooms SET lastMessageAt = :sentAt, lastMessagePreview = :preview
        WHERE roomId = :roomId AND (lastMessageAt IS NULL OR lastMessageAt <= :sentAt)
        """
    )
    suspend fun updateLastMessage(roomId: String, sentAt: Long, preview: String)

    /** Stores a message and moves its room's preview, unless the message is a duplicate. Returns whether it was new. */
    @Transaction
    suspend fun insertMessageAndTouchRoom(message: ChatMessageEntity): Boolean {
        if (insertMessage(message) == -1L) return false
        updateLastMessage(message.roomId, message.sentAt, message.text)
        return true
    }

    /** The server acked (or echoed back) our message: it is sent, at the server's time and position. */
    @Query("UPDATE chat_messages SET status = :status, sentAt = :sentAt, seq = COALESCE(:seq, seq) WHERE id = :id")
    suspend fun updateStatusAndTime(id: String, status: MessageStatus, sentAt: Long, seq: Long?)

    /** Changes the status only if it is still [expected]; returns the rows changed. */
    @Query("UPDATE chat_messages SET status = :status WHERE id = :id AND status = :expected")
    suspend fun updateStatusIf(id: String, expected: MessageStatus, status: MessageStatus): Int

    @Query("UPDATE chat_messages SET status = :to WHERE status = :from")
    suspend fun replaceStatus(from: MessageStatus, to: MessageStatus)

    /** Marks everything currently in the room as read. */
    @Query(
        """
        UPDATE chat_rooms SET lastReadAt = (
            SELECT COALESCE(MAX(sentAt), chat_rooms.lastReadAt) FROM chat_messages WHERE roomId = :roomId
        ) WHERE roomId = :roomId
        """
    )
    suspend fun markRead(roomId: String)

    /** The newest server time seen in the room: where to resume catching up from. */
    @Query("SELECT MAX(sentAt) FROM chat_messages WHERE roomId = :roomId AND status = 'SENT'")
    suspend fun latestServerTime(roomId: String): Long?

    /** The highest sequence number stored for the room: where a sync resumes before the room has a [ChatRoomEntity.syncedSeq]. */
    @Query("SELECT MAX(seq) FROM chat_messages WHERE roomId = :roomId")
    suspend fun latestSeq(roomId: String): Long?

    /** Whether a message with this seq is stored. */
    @Query("SELECT EXISTS(SELECT 1 FROM chat_messages WHERE roomId = :roomId AND seq = :seq)")
    suspend fun hasSeq(roomId: String, seq: Long): Boolean

    /** Moves the room's sync watermark down to [seq] (never up): messages after it may be missing. */
    @Query(
        "UPDATE chat_rooms SET syncedSeq = CASE WHEN syncedSeq IS NULL OR syncedSeq > :seq THEN :seq ELSE syncedSeq END " +
            "WHERE roomId = :roomId"
    )
    suspend fun lowerSyncedSeq(roomId: String, seq: Long)

    /** Moves the room's sync watermark up to [seq] (never down). */
    @Query("UPDATE chat_rooms SET syncedSeq = MAX(COALESCE(syncedSeq, 0), :seq) WHERE roomId = :roomId")
    suspend fun advanceSyncedSeq(roomId: String, seq: Long)

    /**
     * Records that a sync left out messages after [afterSeq] and before [beforeSeq]. An open gap is widened to cover
     * both: loading it again only re-fetches messages already stored, which are ignored.
     */
    @Query(
        """
        UPDATE chat_rooms SET
            gapAfterSeq = CASE WHEN gapBeforeSeq IS NULL THEN :afterSeq ELSE MIN(gapAfterSeq, :afterSeq) END,
            gapBeforeSeq = CASE WHEN gapBeforeSeq IS NULL THEN :beforeSeq ELSE MAX(gapBeforeSeq, :beforeSeq) END
        WHERE roomId = :roomId
        """
    )
    suspend fun openGap(roomId: String, afterSeq: Long, beforeSeq: Long)

    /** History loaded down to [beforeSeq]: the gap now ends there, or is closed (null). */
    @Query(
        """
        UPDATE chat_rooms SET
            gapAfterSeq = CASE WHEN :beforeSeq IS NULL THEN NULL ELSE gapAfterSeq END,
            gapBeforeSeq = :beforeSeq
        WHERE roomId = :roomId
        """
    )
    suspend fun setGapBefore(roomId: String, beforeSeq: Long?)

    @Query("DELETE FROM chat_messages WHERE roomId = :roomId")
    suspend fun deleteMessages(roomId: String)

    @Query("DELETE FROM chat_rooms WHERE roomId = :roomId")
    suspend fun deleteRoomRow(roomId: String)

    @Transaction
    suspend fun deleteRoom(roomId: String) {
        deleteMessages(roomId)
        deleteRoomRow(roomId)
    }

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllMessages()

    @Query("DELETE FROM chat_rooms")
    suspend fun deleteAllRooms()

    /** Everything chat stored: on sign out, so the next account on this device starts empty. */
    @Transaction
    suspend fun clearAll() {
        deleteAllMessages()
        deleteAllRooms()
    }
}

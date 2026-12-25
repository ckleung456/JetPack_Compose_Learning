package com.example.feature.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Database
import androidx.room.RoomDatabase
import com.example.auth.model.AuthError
import com.example.auth.model.AuthUser
import com.example.auth.model.SessionState
import com.example.auth.session.AccountActions
import com.example.auth.session.SessionStateProvider
import com.example.domain.EmptyResult
import com.example.domain.Result
import com.example.feature.chat.model.domain.ChatError
import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.ConnectionState
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomNames
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.network.ChatPushPayload
import com.example.feature.chat.model.network.ClientFrame
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.local.ChatDao
import com.example.feature.chat.module.network.ChatSocket
import com.example.feature.chat.module.push.ChatNotifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import com.example.feature.chat.module.domain.ChatClock
import com.example.auth.mode.AppMode
import com.example.auth.mode.AppModeProvider
import com.example.feature.chat.module.local.LocalChatProfileRepository
import com.example.feature.chat.module.local.ModeAwareChatProfileRepository
import com.example.feature.chat.module.local.NotificationPermissionRepository
import com.example.feature.chat.usecase.SetDisplayNameUseCase

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** Only the chat tables, so repository tests don't need the app's database. */
@Database(entities = [ChatRoomEntity::class, ChatMessageEntity::class], version = 1, exportSchema = false)
abstract class ChatTestDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
}

class FakePreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    private val lock = Mutex()
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        lock.withLock { transform(state.value).also { state.value = it } }
}

/**
 * A socket that records what is sent. [reply] can answer a sent frame right away, like the server would; replies are
 * delivered to whoever is collecting [incoming] at that moment.
 */
class FakeChatSocket : ChatSocket {
    override val state = MutableStateFlow(ConnectionState.DISCONNECTED)
    private val _incoming = MutableSharedFlow<String>(extraBufferCapacity = 64)
    override val incoming: Flow<String> = _incoming

    val sent = mutableListOf<String>()
    var connectCalls = 0
    var disconnectCalls = 0

    /** What connect() does; by default the connection opens at once. */
    var onConnect: () -> Unit = { state.value = ConnectionState.CONNECTED }
    var reply: (ClientFrame) -> String? = { null }

    override fun connect() {
        connectCalls++
        onConnect()
    }

    override fun disconnect() {
        disconnectCalls++
        state.value = ConnectionState.DISCONNECTED
    }

    override fun send(text: String): Boolean {
        if (state.value != ConnectionState.CONNECTED) return false
        sent += text
        reply(decodeClientFrame(text))?.let { _incoming.tryEmit(it) }
        return true
    }

    suspend fun receive(json: String) = _incoming.emit(json)

    fun sentFrames(): List<ClientFrame> = sent.map(::decodeClientFrame)
}

private val testJson = Json { classDiscriminator = "type"; ignoreUnknownKeys = true }

fun decodeClientFrame(text: String): ClientFrame = testJson.decodeFromString(ClientFrame.serializer(), text)

class FakeChatNotifier : ChatNotifier {
    val shown = mutableListOf<ChatMessage>()
    val cancelled = mutableListOf<String>()
    override fun showMessage(roomName: String, message: ChatMessage) {
        shown += message
    }
    override fun cancel(roomId: String) {
        cancelled += roomId
    }

    override fun cancelAll() {
        cancelled += "*"
    }
}

/** In-memory [ChatRepository] for ViewModel tests. */
class FakeChatRepository : ChatRepository {
    override val connectionState = MutableStateFlow(ConnectionState.CONNECTED)
    val rooms = MutableStateFlow<List<ChatRoom>>(emptyList())
    val messages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())

    var createResult: (String) -> Result<RoomSummary, ChatError> = { name ->
        Result.Success(RoomSummary(RoomNames.toRoomId(name), RoomNames.clean(name)))
    }
    var searchResult: (String) -> Result<List<RoomSummary>, ChatError> = { Result.Success(emptyList()) }
    val joined = mutableListOf<RoomSummary>()
    val sentTexts = mutableListOf<Pair<String, String>>()
    val resent = mutableListOf<String>()
    val markedRead = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    val searches = mutableListOf<String>()

    override fun observeRooms() = rooms
    override fun observeRoom(roomId: String) = rooms.map { list -> list.firstOrNull { it.roomId == roomId } }
    override fun observeTotalUnread() = rooms.map { list -> list.sumOf { it.unreadCount } }
    override fun observeMessages(roomId: String, limit: Int) = messages.map { it[roomId].orEmpty().take(limit) }
    override suspend fun createRoom(name: String) = createResult(name)
    override suspend fun joinRoom(room: RoomSummary) {
        joined += room
    }
    override suspend fun searchRooms(query: String): Result<List<RoomSummary>, ChatError> {
        searches += query
        return searchResult(query)
    }
    var sendResult: EmptyResult<ChatError> = Result.Success(Unit)
    var resendResult: EmptyResult<ChatError> = Result.Success(Unit)
    override suspend fun sendMessage(roomId: String, text: String): EmptyResult<ChatError> {
        sentTexts += roomId to text
        return sendResult
    }
    override suspend fun resendMessage(messageId: String): EmptyResult<ChatError> {
        resent += messageId
        return resendResult
    }
    override suspend fun markRead(roomId: String) {
        markedRead += roomId
    }
    override suspend fun deleteRoom(roomId: String) {
        deleted += roomId
        rooms.update { list -> list.filterNot { it.roomId == roomId } }
    }
    /** What storing a pushed message returns: the stored message, or null for a duplicate or a left room. */
    var pushResult: (ChatPushPayload) -> ChatMessage? = { null }
    val pushed = mutableListOf<ChatPushPayload>()
    override suspend fun onPushMessage(payload: ChatPushPayload): ChatMessage? {
        pushed += payload
        return pushResult(payload)
    }
    val focus = mutableListOf<Pair<String, Boolean>>()
    override fun focusRoom(roomId: String, visible: Boolean) {
        focus += roomId to visible
    }
    var loadOlderResult: Result<Boolean, ChatError> = Result.Success(false)
    val loadedOlder = mutableListOf<String>()
    /** When set, [loadOlder] waits for it, as for a page still on its way. */
    var loadOlderGate: CompletableDeferred<Unit>? = null
    override suspend fun loadOlder(roomId: String): Result<Boolean, ChatError> {
        loadedOlder += roomId
        loadOlderGate?.await()
        return loadOlderResult
    }
}

fun room(id: String, unread: Int = 0, preview: String? = null, activityAt: Long = 0) =
    ChatRoom(roomId = id, roomName = id.replaceFirstChar { it.uppercase() }, lastMessagePreview = preview, activityAt = activityAt, unreadCount = unread)

fun message(id: String, roomId: String, mine: Boolean = false, status: MessageStatus = MessageStatus.SENT, sentAt: Long = 0) =
    ChatMessage(
        id = id,
        roomId = roomId,
        senderId = if (mine) "me" else "alex",
        senderName = if (mine) "Me" else "Alex",
        text = "text $id",
        sentAt = sentAt,
        isMine = mine,
        status = status,
    )

/** A fixed "now" for use cases that label times, so tests don't depend on the wall clock. */
const val TEST_NOW = 1_700_000_000_000L

val testClock = ChatClock { TEST_NOW }

/** The signed-in account, as chat sees it; also records account actions (rename, sign out). */
class FakeAccount(
    user: AuthUser? = AuthUser(id = "me", email = "me@example.test", displayName = "Sam"),
) : SessionStateProvider, AccountActions {
    override val state = MutableStateFlow<SessionState>(user?.let { SessionState.SignedIn(it) } ?: SessionState.SignedOut)
    var renameResult: Result<AuthUser, AuthError>? = null
    var signOutResult: EmptyResult<AuthError> = Result.Success(Unit)
    val signOuts = mutableListOf<Boolean>()

    override suspend fun updateDisplayName(displayName: String): Result<AuthUser, AuthError> {
        renameResult?.let { return it }
        val current = (state.value as SessionState.SignedIn).user.copy(displayName = displayName)
        state.value = SessionState.SignedIn(current)
        return Result.Success(current)
    }

    override suspend fun signOut(everywhere: Boolean): EmptyResult<AuthError> {
        signOuts += everywhere
        if (signOutResult is Result.Success) state.value = SessionState.SignedOut
        return signOutResult
    }
}

class FakeAppMode(initial: AppMode = AppMode.SERVER) : AppModeProvider {
    val state = MutableStateFlow(initial)
    override val mode: Flow<AppMode> = state
}

class FakeNotificationPermission(
    var runtime: Boolean = true,
    var granted: Boolean = false,
    var asked: Boolean = false,
) : NotificationPermissionRepository {
    override fun isRuntimePermission() = runtime
    override fun isGranted() = granted
    override suspend fun claimAsk(): Boolean {
        val claimed = !asked
        asked = true
        return claimed
    }
}

/** The mode-aware chat identity over fakes: [account] with the server, [local] without. */
class ProfileGraph(mode: AppMode = AppMode.SERVER, val account: FakeAccount = FakeAccount()) {
    val modes = FakeAppMode(mode)
    val local = LocalChatProfileRepository(FakePreferencesDataStore())
    val profiles = ModeAwareChatProfileRepository(modes, account, local)
    fun setDisplayName() = SetDisplayNameUseCase(modes, account, local)
}

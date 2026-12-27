package com.example.myapplication

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.feature.chat.api.ChatDeepLink
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.domain.tests.ChatTestTags
import com.example.myapplication.di.AppModule
import com.example.myapplication.module.local.MyAppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A tapped chat notification, end to end: the intent's room id goes from [MainActivity] through
 * AppShellViewModel to the navigator. Uses the real app; no chat server is needed, since only the screens are checked.
 *
 * The rooms are put in the app's database first: a room that isn't on the device (left, or never joined) closes
 * itself with "room not found", which is what a stale notification should do.
 */
@RunWith(AndroidJUnit4::class)
class ChatDeepLinkTest {

    @get:Rule(order = 0)
    val signedIn = SignedInRule()

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    private val rooms = listOf(ROOM_A, ROOM_B)

    private fun <T> withDatabase(block: suspend (MyAppDatabase) -> T): T {
        val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), MyAppDatabase::class.java, AppModule.DB_NAME)
            .addMigrations(MyAppDatabase.MIGRATION_2_3, MyAppDatabase.MIGRATION_3_4, MyAppDatabase.MIGRATION_4_5, MyAppDatabase.MIGRATION_5_6, MyAppDatabase.MIGRATION_6_7)
            .build()
        return try {
            runBlocking { block(db) }
        } finally {
            db.close()
        }
    }

    @Before
    fun setUp() {
        // The room list asks for this on Android 13+; a system dialog would cover the app.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
        withDatabase { db ->
            rooms.forEach { db.chatDao().insertRoom(ChatRoomEntity(roomId = it, roomName = it, joinedAt = 0)) }
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        withDatabase { db -> rooms.forEach { db.chatDao().deleteRoom(it) } }
    }

    private fun openRoomIntent(roomId: String) =
        Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(ChatDeepLink.EXTRA_ROOM_ID, roomId)

    private fun waitFor(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 10_000) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertGone(matcher: SemanticsMatcher) = composeRule.waitUntil(timeoutMillis = 10_000) {
        composeRule.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun aRoomIdThatIsNotTheUsersOpensTheAppButNotTheRoom() {
        // Any app can send this intent (the activity is exported for JPush): an unknown room id must not open a room.
        scenario = ActivityScenario.launch(openRoomIntent("not my room"))

        composeRule.waitForIdle()
        Thread.sleep(2_000) // the deep link is handled after a database check; give it time to (not) navigate
        composeRule.waitForIdle()
        assertGone(hasTestTag(ChatTestTags.roomScreen("not my room")))
        assertGone(hasTestTag(ChatTestTags.CREATE_ROOM))
    }

    @Test
    fun startingFromANotificationOpensTheRoomWithTheRoomListBeneath() {
        scenario = ActivityScenario.launch(openRoomIntent(ROOM_A))

        waitFor(hasTestTag(ChatTestTags.roomScreen(ROOM_A)))

        Espresso.pressBack()
        waitFor(hasTestTag(ChatTestTags.CREATE_ROOM))
        assertGone(hasTestTag(ChatTestTags.roomScreen(ROOM_A)))
    }

    @Test
    fun aNotificationWhileAnotherRoomIsOpenReplacesThatRoom() {
        scenario = ActivityScenario.launch(openRoomIntent(ROOM_A))
        waitFor(hasTestTag(ChatTestTags.roomScreen(ROOM_A)))

        // MainActivity is singleTop, so this arrives in onNewIntent.
        scenario!!.onActivity { activity ->
            activity.startActivity(openRoomIntent(ROOM_B).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        waitFor(hasTestTag(ChatTestTags.roomScreen(ROOM_B)))

        // Back goes to the room list, not to the first room.
        Espresso.pressBack()
        waitFor(hasTestTag(ChatTestTags.CREATE_ROOM))
        assertGone(hasTestTag(ChatTestTags.roomScreen(ROOM_A)))
    }

    @Test
    fun aNormalLaunchOpensNoRoom() {
        scenario = ActivityScenario.launch(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))

        waitFor(hasTestTag(ChatTestTags.FAB))
        assertGone(hasTestTag(ChatTestTags.CREATE_ROOM))
    }

    private companion object {
        const val ROOM_A = "deeplink test a"
        const val ROOM_B = "deeplink test b"
    }
}

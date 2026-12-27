package com.example.myapplication.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.module.local.MyAppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MyAppDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MyAppDatabase::class.java)

    @Test
    fun migrate2To3_keepsLikedRestaurantsAndAddsChatTables() {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL("INSERT INTO RestaurantLikedDb (id, Liked_Status) VALUES (42, 1)")
        }

        // Validates the migrated schema against the exported 3.json.
        val db = helper.runMigrationsAndValidate(DB, 3, true, MyAppDatabase.MIGRATION_2_3)

        db.query("SELECT Liked_Status FROM RestaurantLikedDb WHERE id = 42").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
        db.execSQL(
            "INSERT INTO chat_rooms (roomId, roomName, joinedAt, lastReadAt) VALUES ('hiking', 'Hiking', 1, 0)"
        )
        db.query("SELECT COUNT(*) FROM chat_rooms").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migrate3To4_addsSeqAndClearsAnonymousChat() {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL("INSERT INTO RestaurantLikedDb (id, Liked_Status) VALUES (7, 1)")
            db.execSQL(
                "INSERT INTO chat_rooms (roomId, roomName, joinedAt, lastReadAt) VALUES ('hiking', 'Hiking', 1, 0)"
            )
            db.execSQL(
                "INSERT INTO chat_messages (id, roomId, senderId, senderName, text, sentAt, isMine, status) " +
                    "VALUES ('m1', 'hiking', 'old-install-id', 'Sam', 'hi', 1, 1, 'SENT')"
            )
        }

        // Validates the migrated schema against the exported 4.json.
        val db = helper.runMigrationsAndValidate(DB, 4, true, MyAppDatabase.MIGRATION_3_4)

        db.query("SELECT COUNT(*) FROM RestaurantLikedDb").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
        db.query("SELECT (SELECT COUNT(*) FROM chat_rooms) + (SELECT COUNT(*) FROM chat_messages)").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.execSQL(
            "INSERT INTO chat_messages (id, roomId, senderId, senderName, text, sentAt, isMine, status, seq) " +
                "VALUES ('m2', 'hiking', 'u1', 'Sam', 'hi', 2, 1, 'SENT', 5)"
        )
        db.query("SELECT seq FROM chat_messages WHERE id = 'm2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(5L, cursor.getLong(0))
        }
    }

    @Test
    fun migrate4To5_startsTheSyncWatermarkAtTheHighestStoredSeq() {
        helper.createDatabase(DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO chat_rooms (roomId, roomName, joinedAt, lastReadAt) VALUES " +
                    "('hiking', 'Hiking', 1, 0), ('books', 'Books', 1, 0)"
            )
            db.execSQL(
                "INSERT INTO chat_messages (id, roomId, senderId, senderName, text, sentAt, isMine, status, seq) VALUES " +
                    "('m1', 'hiking', 'u1', 'Sam', 'hi', 1, 0, 'SENT', 3), ('m2', 'hiking', 'u1', 'Sam', 'hi', 2, 0, 'SENT', 8)"
            )
        }

        // Validates the migrated schema against the exported 5.json.
        val db = helper.runMigrationsAndValidate(DB, 5, true, MyAppDatabase.MIGRATION_4_5)

        db.query("SELECT roomId, syncedSeq, gapBeforeSeq FROM chat_rooms ORDER BY roomId").use { cursor ->
            cursor.moveToFirst()
            assertEquals("books", cursor.getString(0))
            assertEquals(true, cursor.isNull(1))
            cursor.moveToNext()
            assertEquals("hiking", cursor.getString(0))
            assertEquals(8L, cursor.getLong(1))
            assertEquals(true, cursor.isNull(2))
        }
    }

    @Test
    fun migrate5To6_keepsRoomsAsConfirmedMemberships() {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO chat_rooms (roomId, roomName, joinedAt, lastReadAt, syncedSeq) VALUES ('hiking', 'Hiking', 1, 0, 8)"
            )
        }

        // Validates the migrated schema against the exported 6.json.
        val db = helper.runMigrationsAndValidate(DB, 6, true, MyAppDatabase.MIGRATION_5_6)

        db.query("SELECT roomId, syncedSeq, pending FROM chat_rooms").use { cursor ->
            cursor.moveToFirst()
            assertEquals("hiking", cursor.getString(0))
            assertEquals(8L, cursor.getLong(1))
            assertEquals(true, cursor.isNull(2))
        }
    }

    @Test
    fun migrate6To7_keepsMessagesUnlabelled() {
        helper.createDatabase(DB, 6).use { db ->
            db.execSQL(
                "INSERT INTO chat_messages (id, roomId, senderId, senderName, text, sentAt, isMine, status, seq) " +
                    "VALUES ('m1', 'hiking', 'u1', 'Alice', 'hi', 1, 0, 'SENT', 3)"
            )
        }

        // Validates the migrated schema against the exported 7.json.
        val db = helper.runMigrationsAndValidate(DB, 7, true, MyAppDatabase.MIGRATION_6_7)

        db.query("SELECT senderName, senderDeleted FROM chat_messages").use { cursor ->
            cursor.moveToFirst()
            assertEquals("Alice", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
        }
    }

    private companion object {
        const val DB = "migration-test"
    }
}

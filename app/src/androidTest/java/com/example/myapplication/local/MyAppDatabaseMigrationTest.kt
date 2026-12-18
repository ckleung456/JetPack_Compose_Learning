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

    private companion object {
        const val DB = "migration-test"
    }
}

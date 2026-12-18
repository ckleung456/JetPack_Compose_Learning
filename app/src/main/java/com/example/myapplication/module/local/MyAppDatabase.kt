package com.example.myapplication.module.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.module.local.ChatDao
import com.example.feature.doordash.module.domain.RestaurantLikedDao
import com.example.feature.doordash.module.domain.RestaurantLikedDb

@Database(
    entities = [
        RestaurantLikedDb::class,
        ChatRoomEntity::class,
        ChatMessageEntity::class,
    ],
    version = 3,
    exportSchema = true
)
abstract class MyAppDatabase : RoomDatabase() {
    abstract fun restaurantLikedDao(): RestaurantLikedDao
    abstract fun chatDao(): ChatDao

    companion object {
        /** Adds the chat tables. Written out so liked restaurants survive the upgrade. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chat_rooms` (`roomId` TEXT NOT NULL, `roomName` TEXT NOT NULL, " +
                        "`joinedAt` INTEGER NOT NULL, `lastMessageAt` INTEGER, `lastMessagePreview` TEXT, " +
                        "`lastReadAt` INTEGER NOT NULL, PRIMARY KEY(`roomId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `roomId` TEXT NOT NULL, " +
                        "`senderId` TEXT NOT NULL, `senderName` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                        "`sentAt` INTEGER NOT NULL, `isMine` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_roomId_sentAt` ON `chat_messages` (`roomId`, `sentAt`)"
                )
            }
        }
    }
}

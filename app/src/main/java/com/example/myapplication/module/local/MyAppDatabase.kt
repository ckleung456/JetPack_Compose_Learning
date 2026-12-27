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
    version = 7,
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

        /**
         * Chat moves to accounts and server sequence numbers (protocol v2): messages gain `seq`.
         *
         * The chat rows stored so far belong to the old anonymous identity (a random id per install), which no account
         * owns: "my" messages would show as someone else's, and the server no longer knows those memberships. So they
         * are cleared; the user signs in and joins rooms again. Liked restaurants are kept.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM `chat_messages`")
                db.execSQL("DELETE FROM `chat_rooms`")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `seq` INTEGER")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_roomId_seq` ON `chat_messages` (`roomId`, `seq`)"
                )
            }
        }

        /**
         * Protocol v3: rooms keep a sync watermark (`syncedSeq`) instead of resuming after the highest stored seq, and
         * the range a truncated sync left out (`gapAfterSeq`, `gapBeforeSeq`). The watermark starts at the highest
         * stored seq, which is what syncs resumed from until now.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_rooms` ADD COLUMN `syncedSeq` INTEGER")
                db.execSQL("ALTER TABLE `chat_rooms` ADD COLUMN `gapAfterSeq` INTEGER")
                db.execSQL("ALTER TABLE `chat_rooms` ADD COLUMN `gapBeforeSeq` INTEGER")
                db.execSQL(
                    "UPDATE `chat_rooms` SET `syncedSeq` = " +
                        "(SELECT MAX(`seq`) FROM `chat_messages` WHERE `chat_messages`.`roomId` = `chat_rooms`.`roomId`)"
                )
            }
        }

        /**
         * Joins and leaves wait for the server's answer: a room whose join or leave the server hasn't confirmed keeps
         * `pending` (JOIN or LEAVE) until the user retries. Rooms stored so far are confirmed memberships (null).
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_rooms` ADD COLUMN `pending` TEXT")
            }
        }

        /** Messages from accounts deleted since are labelled "Deleted user" (`senderDeleted`); none are yet. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `senderDeleted` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}

package com.example.myapplication.di

import android.content.Context
import androidx.room.Room
import com.example.feature.chat.module.local.ChatDao
import com.example.myapplication.BuildConfig
import com.example.push.PushConfig
import com.example.feature.doordash.module.domain.RestaurantLikedDao
import com.example.myapplication.module.local.MyAppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
object AppModule {
    internal const val DB_NAME = "MY_APP_DB"

    @Singleton
    @Provides
    fun provideDb(
        @ApplicationContext context: Context
    ): MyAppDatabase = Room.databaseBuilder(context, MyAppDatabase::class.java, DB_NAME)
        .addMigrations(MyAppDatabase.MIGRATION_2_3, MyAppDatabase.MIGRATION_3_4, MyAppDatabase.MIGRATION_4_5, MyAppDatabase.MIGRATION_5_6)
        // Only for versions without a written migration (before 2).
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()

    @Provides
    fun provideChatDao(database: MyAppDatabase): ChatDao = database.chatDao()

    @Provides
    fun providePushConfig(): PushConfig = PushConfig(
        firebaseApplicationId = BuildConfig.FIREBASE_APPLICATION_ID,
        firebaseApiKey = BuildConfig.FIREBASE_API_KEY,
        firebaseProjectId = BuildConfig.FIREBASE_PROJECT_ID,
        firebaseSenderId = BuildConfig.FIREBASE_SENDER_ID,
        hmsAppId = BuildConfig.HMS_APP_ID,
        jpushAppKey = BuildConfig.JPUSH_APPKEY,
    )

    @Provides
    fun provideRestaurantLikedDao(
        database: MyAppDatabase
    ): RestaurantLikedDao = database.restaurantLikedDao()
}

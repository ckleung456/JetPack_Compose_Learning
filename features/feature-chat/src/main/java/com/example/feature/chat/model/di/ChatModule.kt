package com.example.feature.chat.model.di

import com.example.feature.chat.BuildConfig
import com.example.feature.chat.module.domain.ChatClock
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.domain.ChatRepositoryImpl
import com.example.feature.chat.module.domain.ChatSyncHandler
import com.example.feature.chat.module.network.AppForegroundMonitor
import com.example.feature.chat.module.network.ChatSocket
import com.example.feature.chat.module.network.OkHttpChatSocket
import com.example.feature.chat.module.network.ProcessForegroundMonitor
import com.example.feature.chat.module.push.AndroidChatNotifier
import com.example.feature.chat.module.push.ChatNotifier
import com.example.feature.chat.module.push.ChatPushHandler
import com.example.push.PushMessageHandler
import com.example.shared.lib.di.DispatcherIO
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** The chat's database DAO is provided by the app, which owns the Room database. */
@Module
@InstallIn(SingletonComponent::class)
abstract class ChatModule {
    @Binds
    abstract fun bindRepository(impl: ChatRepositoryImpl): ChatRepository

    @Binds
    abstract fun bindSyncHandler(impl: ChatRepositoryImpl): ChatSyncHandler

    @Binds
    abstract fun bindForegroundMonitor(impl: ProcessForegroundMonitor): AppForegroundMonitor

    @Binds
    abstract fun bindNotifier(impl: AndroidChatNotifier): ChatNotifier

    @Binds
    @IntoSet
    abstract fun bindPushHandler(impl: ChatPushHandler): PushMessageHandler

    companion object {
        @Provides
        @Singleton
        fun provideSocket(): ChatSocket {
            val client = OkHttpClient.Builder()
                // Detects a dead connection (e.g. after a network switch) instead of waiting for TCP to time out.
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
            return OkHttpChatSocket(client, BuildConfig.CHAT_RELAY_WS_URL)
        }

        @Provides
        @Singleton
        @ChatScope
        fun provideChatScope(@DispatcherIO dispatcher: CoroutineDispatcher): CoroutineScope =
            CoroutineScope(SupervisorJob() + dispatcher)

        @Provides
        fun provideClock(): ChatClock = ChatClock { System.currentTimeMillis() }
    }
}

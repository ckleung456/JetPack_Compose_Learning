package com.example.feature.chat.model.di

import com.example.auth.di.AuthenticatedClient
import com.example.auth.mode.ModeChangeHook
import com.example.auth.session.SignOutHook
import com.example.auth.server.ServerConfig
import com.example.feature.chat.module.domain.ChatClock
import com.example.feature.chat.module.domain.ChatRepository
import com.example.feature.chat.module.domain.ChatRepositoryImpl
import com.example.feature.chat.module.domain.ChatSyncHandler
import com.example.feature.chat.module.local.ChatSignOutHook
import com.example.feature.chat.module.local.ChatModeChangeHook
import com.example.feature.chat.module.local.ChatProfileRepository
import com.example.feature.chat.module.local.ModeAwareChatProfileRepository
import com.example.feature.chat.module.local.NotificationPermissionRepository
import com.example.feature.chat.module.local.NotificationPermissionRepositoryImpl
import com.example.feature.chat.module.network.AppForegroundMonitor
import com.example.feature.chat.model.network.ChatMembershipApi
import com.example.feature.chat.module.network.ChatMembershipRemote
import com.example.feature.chat.module.network.ChatMembershipRemoteImpl
import com.example.feature.chat.module.network.ChatSocket
import com.example.feature.chat.module.sync.PendingRoomsScheduler
import com.example.feature.chat.module.sync.WorkManagerPendingRoomsScheduler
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
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import com.example.feature.chat.api.JoinedChatRooms
import com.example.feature.chat.module.local.RoomJoinedChatRooms

@Module
@InstallIn(SingletonComponent::class)
abstract class ChatModule {
    @Binds
    abstract fun bindRepository(impl: ChatRepositoryImpl): ChatRepository

    @Binds
    abstract fun bindSyncHandler(impl: ChatRepositoryImpl): ChatSyncHandler

    @Binds
    abstract fun bindJoinedRooms(impl: RoomJoinedChatRooms): JoinedChatRooms

    @Binds
    abstract fun bindForegroundMonitor(impl: ProcessForegroundMonitor): AppForegroundMonitor

    @Binds
    abstract fun bindNotifier(impl: AndroidChatNotifier): ChatNotifier

    @Binds
    @IntoSet
    abstract fun bindPushHandler(impl: ChatPushHandler): PushMessageHandler

    /** Wipes chat data when the user signs out. */
    @Binds
    @IntoSet
    abstract fun bindSignOutHook(impl: ChatSignOutHook): SignOutHook

    @Binds
    @IntoSet
    abstract fun bindModeChangeHook(impl: ChatModeChangeHook): ModeChangeHook

    @Binds
    abstract fun bindProfiles(impl: ModeAwareChatProfileRepository): ChatProfileRepository

    @Binds
    abstract fun bindMembershipRemote(impl: ChatMembershipRemoteImpl): ChatMembershipRemote

    @Binds
    abstract fun bindPendingRoomsScheduler(impl: WorkManagerPendingRoomsScheduler): PendingRoomsScheduler

    @Binds
    abstract fun bindNotificationPermission(impl: NotificationPermissionRepositoryImpl): NotificationPermissionRepository

    companion object {
        @Provides
        @Singleton
        fun provideSocket(
            @AuthenticatedClient authenticated: OkHttpClient,
            server: ServerConfig
        ): ChatSocket {
            // The authenticated client adds the access token to the WebSocket upgrade request and refreshes it on a 401,
            // so the server knows who this is before the socket opens (protocol v2).
            val client = authenticated.newBuilder()
                // Detects a dead connection (e.g. after a network switch) instead of waiting for TCP to time out.
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
            return OkHttpChatSocket(client, server.webSocketUrl)
        }

        @Provides
        @Singleton
        fun provideMembershipApi(
            @AuthenticatedClient client: OkHttpClient,
            server: ServerConfig
        ): ChatMembershipApi =
            Retrofit.Builder()
                .baseUrl(server.apiBaseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(ChatMembershipApi::class.java)

        @Provides
        @Singleton
        @ChatScope
        fun provideChatScope(@DispatcherIO dispatcher: CoroutineDispatcher): CoroutineScope =
            CoroutineScope(SupervisorJob() + dispatcher)

        @Provides
        fun provideClock(): ChatClock = ChatClock { System.currentTimeMillis() }
    }
}

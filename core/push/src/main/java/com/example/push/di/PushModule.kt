package com.example.push.di

import com.example.push.PushProvider
import com.example.push.PushMessageHandler
import com.example.push.fcm.FcmPushProvider
import com.example.push.hms.HmsPushProvider
import com.example.push.jpush.JPushPushProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds

/** The push channels. The app provides [com.example.push.PushConfig]; features add [PushMessageHandler]s. */
@Module
@InstallIn(SingletonComponent::class)
abstract class PushModule {
    @Binds
    @IntoSet
    abstract fun bindFcm(impl: FcmPushProvider): PushProvider

    @Binds
    @IntoSet
    abstract fun bindHms(impl: HmsPushProvider): PushProvider

    @Binds
    @IntoSet
    abstract fun bindJPush(impl: JPushPushProvider): PushProvider

    /** Lets the app build when no feature handles pushes yet. */
    @Multibinds
    abstract fun pushMessageHandlers(): Set<PushMessageHandler>
}

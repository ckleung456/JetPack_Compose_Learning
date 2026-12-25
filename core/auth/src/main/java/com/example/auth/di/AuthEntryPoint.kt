package com.example.auth.di

import com.example.auth.mode.ServerModeRepository
import com.example.auth.session.SessionManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * The session for code Hilt can't inject (a WorkManager worker, a BroadcastReceiver, instrumented tests that drive
 * the real app): `EntryPointAccessors.fromApplication(context, AuthEntryPoint::class.java).sessionManager()`.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AuthEntryPoint {
    fun sessionManager(): SessionManager

    fun serverModes(): ServerModeRepository
}

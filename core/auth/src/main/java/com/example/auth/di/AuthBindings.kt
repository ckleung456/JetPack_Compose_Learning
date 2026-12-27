package com.example.auth.di

import com.example.auth.biometric.BiometricModeChangeHook
import com.example.auth.biometric.BiometricCredentialStore
import com.example.auth.biometric.KeystoreBiometricCredentialStore
import com.example.auth.mode.AppModeProvider
import com.example.auth.mode.ModeChangeHook
import com.example.auth.mode.ServerModeRepository
import com.example.auth.mode.ServerModeRepositoryImpl
import com.example.auth.session.AccountActions
import com.example.auth.session.AccountSecurity
import com.example.auth.session.AccountService
import com.example.auth.session.SessionManager
import com.example.auth.session.SessionStateProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthBindings {
    @Binds
    abstract fun bindSessionState(impl: SessionManager): SessionStateProvider

    @Binds
    abstract fun bindAccountActions(impl: AccountService): AccountActions

    @Binds
    abstract fun bindAccountSecurity(impl: AccountService): AccountSecurity

    @Binds
    abstract fun bindServerMode(impl: ServerModeRepositoryImpl): ServerModeRepository

    @Binds
    abstract fun bindAppModeProvider(impl: ServerModeRepositoryImpl): AppModeProvider

    @Binds
    abstract fun bindBiometricStore(impl: KeystoreBiometricCredentialStore): BiometricCredentialStore

    @Multibinds
    abstract fun modeChangeHooks(): Set<ModeChangeHook>

    @Binds
    @IntoSet
    abstract fun bindBiometricModeHook(impl: BiometricModeChangeHook): ModeChangeHook
}

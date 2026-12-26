package com.example.feature.chat.usecase

import com.example.domain.usecase.UseCaseOutputWithStatus
import com.example.feature.chat.module.local.NotificationPermissionRepository
import com.example.shared.lib.FlowUseCase
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * The user opened chat: emits true when chat should ask for the notification permission now, and records the ask in
 * the same step. That is: the permission is needed on this Android version, it isn't granted, and chat never asked
 * before. Asking again after a refusal would be nagging; the system settings remain.
 *
 * Deciding and recording together (instead of a "should ask" read plus a "mark asked" write after the answer) means
 * two rooms screens opening close together can't both ask, and nothing is left for the screen to report back. The
 * cost: if the screen closes in the moment between this and the system dialog showing, chat won't ask again. The
 * system dialog's own answer survives a configuration change or process death, so that is the only gap.
 */
@ViewModelScoped
class AskNotificationPermissionOnceUseCase @Inject constructor(
    private val permission: NotificationPermissionRepository,
) : FlowUseCase<Unit, Boolean, Boolean>() {

    override suspend fun flowWork(input: Unit): Flow<Boolean> = flow {
        // Claim only when an ask is actually due, so a later revocation in system settings isn't pre-empted.
        emit(permission.isRuntimePermission() && !permission.isGranted() && permission.claimAsk())
    }

    override suspend fun onSucceedDataHandling(intermediate: Boolean) =
        UseCaseOutputWithStatus.Success(intermediate)
}

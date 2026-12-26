package com.example.push

import javax.inject.Inject

/**
 * Picks the one push channel to use on this device: the highest-priority provider that is available.
 *
 * - Phones with Google Play services use FCM.
 * - Huawei phones without Google Play services (all new Huawei models, and Huawei phones in mainland China) use HMS.
 * - Other phones without either (Xiaomi, OPPO, vivo, Honor, Meizu in mainland China) use JPush, which delivers
 *   through those brands' own push channels.
 * - With none configured, the device gets no push; the chat catches up from the server when the app next opens.
 */
class PushProviderSelector @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards PushProvider>,
) {
    fun select(): PushProvider? =
        providers.sortedBy { it.priority }.firstOrNull { it.isAvailable() }
}

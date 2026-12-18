package com.example.push.jpush

import android.content.Context
import cn.jiguang.api.utils.JCollectionAuth
import cn.jpush.android.api.JPushInterface
import com.example.push.PushConfig
import com.example.push.PushProvider
import com.example.push.PushType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * JPush, for phones with neither Google Play services nor HMS: in practice Xiaomi, OPPO, vivo, Honor and Meizu phones
 * sold in mainland China. JPush delivers through each brand's own push channel (configured with that brand's keys in
 * the manifest placeholders and the JPush console), and through its own connection while the app is running.
 *
 * Nothing JPush-related runs until [fetchToken] calls `init`, so the SDK stays idle on phones that use FCM or HMS.
 */
@Singleton
class JPushPushProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: PushConfig,
) : PushProvider {
    override val type = PushType.JPUSH

    // After FCM and HMS: chosen only when neither is usable.
    override val priority = 2

    override fun isAvailable(): Boolean = config.isJPushConfigured

    /**
     * Starts JPush. The registration id is usually known only after the first connection, so on a first launch this
     * returns null and the id arrives in [AppJPushReceiver.onRegister].
     *
     * Mainland-China app stores require that the SDK is not started before the user accepts the privacy policy,
     * which is why it starts here and not from its content provider.
     */
    override suspend fun fetchToken(): String? = withContext(Dispatchers.Main) {
        // Don't wake up other apps that use JPush; Chinese app stores reject apps that do ("associated start-up").
        JCollectionAuth.enableAutoWakeup(context, false)
        JCollectionAuth.setAuth(context, true)
        JPushInterface.init(context)
        JPushInterface.getRegistrationID(context).takeIf { it.isNotBlank() }
    }
}

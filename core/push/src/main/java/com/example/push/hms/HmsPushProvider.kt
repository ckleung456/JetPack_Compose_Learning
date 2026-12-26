package com.example.push.hms

import android.content.Context
import com.example.push.PushConfig
import com.example.push.PushProvider
import com.example.push.PushType
import com.example.shared.lib.di.DispatcherIO
import com.huawei.hms.aaid.HmsInstanceId
import com.huawei.hms.api.ConnectionResult
import com.huawei.hms.api.HuaweiApiAvailability
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Huawei Push Kit, for Huawei phones without Google Play services (including those sold in mainland China). */
@Singleton
class HmsPushProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: PushConfig,
    @DispatcherIO private val ioDispatcher: CoroutineDispatcher,
) : PushProvider {
    companion object {
        private const val TOKEN_SCOPE = "HCM"
    }

    override val type = PushType.HMS
    override val priority = 1

    override fun isAvailable(): Boolean =
        config.isHmsConfigured &&
                HuaweiApiAvailability.getInstance()
                    .isHuaweiMobileServicesAvailable(context) == ConnectionResult.SUCCESS

    /**
     * getToken blocks on IPC to HMS Core. On older EMUI versions it returns an empty string and the token is
     * delivered to [AppHmsMessageService.onNewToken] instead.
     */
    override suspend fun fetchToken(): String? = withContext(ioDispatcher) {
        HmsInstanceId.getInstance(context).getToken(config.hmsAppId, TOKEN_SCOPE)
            .takeIf { it.isNotBlank() }
    }
}

package com.example.feature.auth.module.network

import kotlinx.coroutines.CancellationException
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import java.io.IOException
import javax.inject.Inject

interface HealthApi {
    @GET("healthz")
    suspend fun health(): Response<ResponseBody>
}

/** Whether the relay server answers. Used before switching to server mode. */
interface ServerHealthRepository {
    /** Where the app looks for the server, shown to the user when it can't be reached. */
    val serverUrl: String

    suspend fun isReachable(): Boolean
}

class ServerHealthRepositoryImpl @Inject constructor(
    private val api: HealthApi,
    @ServerBaseUrl override val serverUrl: String,
) : ServerHealthRepository {
    override suspend fun isReachable(): Boolean = try {
        api.health().use { it.isSuccessful }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        false
    } catch (e: RuntimeException) {
        false
    }

    private inline fun <T> Response<ResponseBody>.use(block: (Response<ResponseBody>) -> T): T =
        try {
            block(this)
        } finally {
            body()?.close()
            errorBody()?.close()
        }
}

@javax.inject.Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ServerBaseUrl

package com.example.feature.auth.module.network

import com.example.auth.network.isInsecureConnection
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

    suspend fun check(): ServerReachability
}

enum class ServerReachability {
    REACHABLE,
    UNREACHABLE,

    /** It answered, but couldn't be verified: its key isn't pinned, or its certificate isn't trusted. */
    INSECURE,
}

class ServerHealthRepositoryImpl @Inject constructor(
    private val api: HealthApi,
    @ServerBaseUrl override val serverUrl: String,
) : ServerHealthRepository {
    override suspend fun check(): ServerReachability = try {
        if (api.health()
                .use { it.isSuccessful }
        ) ServerReachability.REACHABLE else ServerReachability.UNREACHABLE
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        if (e.isInsecureConnection()) ServerReachability.INSECURE else ServerReachability.UNREACHABLE
    } catch (_: RuntimeException) {
        ServerReachability.UNREACHABLE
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

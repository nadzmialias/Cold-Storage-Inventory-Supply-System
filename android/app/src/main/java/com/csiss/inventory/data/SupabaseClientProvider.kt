package com.csiss.inventory.data

import com.csiss.inventory.BuildConfig
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

object SupabaseClientProvider {

    val client = createSupabaseClient(
        supabaseUrl = BuildConfig.SUPABASE_URL,
        supabaseKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    ) {
        requestTimeout = 25.seconds
        install(Auth) {
            scheme = "com.csiss.inventory"
            host = "auth"
        }
        install(Postgrest)
        install(Storage)
    }

    // Shared OkHttp client for Edge Function requests with matching 25s timeouts.
    val edgeFunctionHttp: HttpClient by lazy {
        HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(25, TimeUnit.SECONDS)
                    readTimeout(25, TimeUnit.SECONDS)
                    writeTimeout(25, TimeUnit.SECONDS)
                    callTimeout(25, TimeUnit.SECONDS)
                }
            }
        }
    }

    /**
     * Returns a non-expired access token, refreshing the current session if it is expiring or expired.
     */
    @OptIn(kotlin.time.ExperimentalTime::class)
    suspend fun getFreshAccessToken(): String? {
        val auth = client.auth
        val session = auth.currentSessionOrNull() ?: return null
        val expiresAtEpoch = session.expiresAt.epochSeconds
        val nowEpoch = System.currentTimeMillis() / 1000L
        if (expiresAtEpoch <= nowEpoch + 60L) {
            try {
                auth.refreshCurrentSession()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to existing token; server will return 401 if truly expired.
            }
        }
        return auth.currentSessionOrNull()?.accessToken
    }
}

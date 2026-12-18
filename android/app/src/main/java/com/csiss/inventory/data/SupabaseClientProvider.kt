package com.csiss.inventory.data

import com.csiss.inventory.BuildConfig
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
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
}

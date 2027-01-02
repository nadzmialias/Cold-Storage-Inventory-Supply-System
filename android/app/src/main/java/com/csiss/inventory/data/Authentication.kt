package com.csiss.inventory.data

import android.content.Context
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CsissUser(
    @SerialName("user_id")
    val userId: String,

    val username: String,

    @SerialName("full_name")
    val fullName: String,

    val role: String,

    val status: String
)

@Serializable
data class SupplierProfileInfo(
    val supplierId: Long,
    val supplierName: String = "",
    val contactPerson: String = "",
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val isActive: Boolean = true
)

/**
 * Tracks whether a temporary invite/password-reset session is awaiting password completion.
 * Prevents bypassing SetPasswordScreen by switching directly to MainActivity or restarting the app.
 */
object PendingPasswordSetupGuard {
    private const val PREFS_NAME = "csiss_auth_flow"
    private const val KEY_PENDING = "pending_password_setup"

    private val activeSetupActivityTokens = mutableSetOf<Int>()

    @Synchronized
    fun markActivityActive(activity: Any) {
        activeSetupActivityTokens.add(System.identityHashCode(activity))
    }

    @Synchronized
    fun markActivityInactive(activity: Any) {
        activeSetupActivityTokens.remove(System.identityHashCode(activity))
    }

    val isSetupActivityActive: Boolean
        @Synchronized
        get() = activeSetupActivityTokens.isNotEmpty()

    fun markPending(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PENDING, true)
            .commit()
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PENDING, false)
            .commit()
    }

    fun isPending(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PENDING, false)
    }
}

class Authentication {

    companion object {
        const val AUTH_CALLBACK_URL = "com.csiss.inventory://auth/callback"
        val ALLOWED_ROLES = setOf("ADMIN", "STAFF", "SUPPLIER")
    }

    private val client
        get() = SupabaseClientProvider.client

    suspend fun signIn(
        email: String,
        password: String
    ) {
        client.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    suspend fun sendPasswordResetEmail(email: String) {
        client.auth.resetPasswordForEmail(
            email = email.trim().lowercase(),
            redirectUrl = AUTH_CALLBACK_URL
        )
    }

    fun currentUserId(): String? {
        return client.auth.currentUserOrNull()?.id
    }

    fun currentUserEmail(): String? {
        return client.auth.currentUserOrNull()?.email
    }

    suspend fun refreshSession() {
        client.auth.refreshCurrentSession()
    }

    suspend fun refreshSessionQuietly() {
        try {
            client.auth.refreshCurrentSession()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep existing local session if offline or transient error occurs.
        }
    }

    suspend fun getCurrentProfile(): CsissUser? {
        val userId = client.auth
            .currentUserOrNull()
            ?.id
            ?: return null

        return client.from("users")
            .select(
                columns = Columns.raw(
                    "user_id,username,full_name,role,status"
                )
            ) {
                filter {
                    eq("user_id", userId)
                }

                limit(1)
            }
            .decodeList<CsissUser>()
            .firstOrNull()
    }

    suspend fun getCurrentSupplierProfile(): SupplierProfileInfo? =
        try {
            client.postgrest
                .rpc("supplier_own_profile")
                .decodeAsOrNull<SupplierProfileInfo>()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    suspend fun signOut() {
        try {
            client.auth.signOut()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fall back to clearing local tokens so Sign Out always succeeds offline.
            try {
                client.auth.signOut(SignOutScope.LOCAL)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Local token clear best-effort fallback.
            }
        }
    }

    suspend fun signOutLocalOnly() {
        try {
            client.auth.signOut(SignOutScope.LOCAL)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ignore local clear errors.
        }
    }
}

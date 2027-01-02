package com.csiss.inventory.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.Authentication
import com.csiss.inventory.data.CsissUser
import com.csiss.inventory.data.PendingPasswordSetupGuard
import com.csiss.inventory.data.SupplierProfileInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val activeUserId: String? = null,
    val profile: CsissUser? = null,
    val supplierProfile: SupplierProfileInfo? = null,
    val userEmail: String? = null,
    val isLoadingProfile: Boolean = false,
    val isRefreshingProfile: Boolean = false,
    val profileError: String? = null,
    val isUnauthorized: Boolean = false,
    val isSigningOut: Boolean = false,
    val isRetryingRefresh: Boolean = false
)

class AuthViewModel(
    private val repository: Authentication = Authentication()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var profileJob: Job? = null
    private var quietRefreshJob: Job? = null

    fun onSignedOut() {
        profileJob?.cancel()
        quietRefreshJob?.cancel()
        _uiState.value = AuthUiState()
    }

    fun clearAbandonedPendingSetup(appContext: Context) {
        if (PendingPasswordSetupGuard.isSetupActivityActive) return
        profileJob?.cancel()
        quietRefreshJob?.cancel()
        _uiState.update { it.copy(profile = null, isLoadingProfile = true) }
        profileJob = viewModelScope.launch {
            repository.signOut()
            PendingPasswordSetupGuard.clear(appContext)
            _uiState.value = AuthUiState()
        }
    }

    fun onAuthenticatedSession(userId: String, appContext: Context) {
        // Block unfinished invite/reset sessions from entering MainActivity once InvitationActivity is no longer active.
        if (PendingPasswordSetupGuard.isPending(appContext)) {
            if (!PendingPasswordSetupGuard.isSetupActivityActive) {
                clearAbandonedPendingSetup(appContext)
            }
            return
        }

        val current = _uiState.value
        if (current.activeUserId == userId && (current.profile != null || current.isLoadingProfile)) {
            return
        }

        loadProfile(userId = userId, clearExisting = current.activeUserId != userId)
    }

    fun retryLoadProfile() {
        val userId = _uiState.value.activeUserId ?: return
        loadProfile(userId = userId, clearExisting = false)
    }

    /**
     * Quietly re-checks account status/role when the app returns to foreground.
     * Keeps the current UI if offline; revokes access immediately if deactivated by Admin.
     */
    fun refreshProfileQuietly(refreshAuthEmail: Boolean = false) {
        val current = _uiState.value
        val expectedUserId = current.activeUserId
        if (
            expectedUserId == null ||
            current.profile == null ||
            current.isLoadingProfile ||
            current.isSigningOut ||
            quietRefreshJob?.isActive == true
        ) return

        quietRefreshJob = viewModelScope.launch {
            if (refreshAuthEmail) {
                _uiState.update { it.copy(isRefreshingProfile = true) }
            }
            try {
                // Skip if supabase-kt is still restoring its in-memory session after returning from background.
                if (repository.currentUserId() != expectedUserId) return@launch
                if (refreshAuthEmail) {
                    repository.refreshSessionQuietly()
                }
                val updated = repository.getCurrentProfile()
                val latest = _uiState.value
                if (latest.isSigningOut || latest.activeUserId != expectedUserId) return@launch

                if (
                    updated != null &&
                    updated.status == "ACTIVE" &&
                    updated.role in Authentication.ALLOWED_ROLES
                ) {
                    val supplierInfo = if (updated.role == "SUPPLIER") {
                        repository.getCurrentSupplierProfile() ?: latest.supplierProfile
                    } else {
                        null
                    }
                    _uiState.update {
                        if (it.isSigningOut || it.activeUserId != expectedUserId) {
                            it
                        } else {
                            it.copy(
                                profile = updated,
                                supplierProfile = supplierInfo,
                                userEmail = repository.currentUserEmail()
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        if (it.isSigningOut || it.activeUserId != expectedUserId) {
                            it
                        } else {
                            it.copy(
                                profile = null,
                                supplierProfile = null,
                                isUnauthorized = true,
                                profileError = "This account is no longer active or authorized for CSISS."
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore transient offline errors during background re-check.
            } finally {
                if (refreshAuthEmail) {
                    _uiState.update { it.copy(isRefreshingProfile = false) }
                }
            }
        }
    }

    fun refreshProfile() {
        refreshProfileQuietly(refreshAuthEmail = true)
    }

    fun retrySessionRefresh() {
        if (_uiState.value.isRetryingRefresh) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRetryingRefresh = true) }
            try {
                repository.refreshSession()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Supabase sessionStatus remains RefreshFailure if still offline.
            } finally {
                _uiState.update { it.copy(isRetryingRefresh = false) }
            }
        }
    }

    fun signOut(appContext: Context) {
        if (_uiState.value.isSigningOut) return
        profileJob?.cancel()
        quietRefreshJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isSigningOut = true) }
            try {
                repository.signOut()
                PendingPasswordSetupGuard.clear(appContext)
            } finally {
                _uiState.value = AuthUiState()
            }
        }
    }

    private fun loadProfile(userId: String, clearExisting: Boolean) {
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeUserId = userId,
                    profile = if (clearExisting) null else it.profile,
                    isLoadingProfile = true,
                    profileError = null,
                    isUnauthorized = false
                )
            }

            try {
                val user = repository.getCurrentProfile()
                if (
                    user != null &&
                    user.status == "ACTIVE" &&
                    user.role in Authentication.ALLOWED_ROLES
                ) {
                    val supplierInfo = if (user.role == "SUPPLIER") {
                        repository.getCurrentSupplierProfile()
                    } else {
                        null
                    }
                    _uiState.update {
                        it.copy(
                            profile = user,
                            supplierProfile = supplierInfo,
                            userEmail = repository.currentUserEmail(),
                            isLoadingProfile = false,
                            profileError = null,
                            isUnauthorized = false
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            profile = null,
                            supplierProfile = null,
                            isLoadingProfile = false,
                            isUnauthorized = true,
                            profileError = "This account is not authorized for CSISS."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        profile = null,
                        isLoadingProfile = false,
                        isUnauthorized = false,
                        profileError = "Unable to load your account profile. Check your internet connection."
                    )
                }
            }
        }
    }
}

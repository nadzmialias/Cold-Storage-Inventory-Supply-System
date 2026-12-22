package com.csiss.inventory.ui.user

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.csiss.inventory.data.ManagedUser
import com.csiss.inventory.data.UserDraft
import com.csiss.inventory.data.UserManagementRepository
import com.csiss.inventory.data.friendlySupabaseError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface UserManagementEvent {
    data class UserSaved(val isEdit: Boolean) : UserManagementEvent
    data object StatusChanged : UserManagementEvent
}

data class UserManagementUiState(
    val users: List<ManagedUser> = emptyList(),
    val isLoading: Boolean = true,
    val hasLoadedOnce: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
    val event: UserManagementEvent? = null
)

class UserManagementViewModel(
    private val repository: UserManagementRepository = UserManagementRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(UserManagementUiState())
    val uiState: StateFlow<UserManagementUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        loadUsers()
    }

    fun refresh() {
        val state = _uiState.value
        if (!state.isLoading && !state.isSaving) {
            loadUsers()
        }
    }

    private fun loadUsers() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val loaded = repository.loadUsers()
                _uiState.update {
                    it.copy(
                        users = loaded,
                        isLoading = false,
                        hasLoadedOnce = true,
                        error = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = friendlyError(e, "Unable to load users. Check your connection and try again.")
                    )
                }
            }
        }
    }

    fun saveUser(
        editingId: String?,
        draft: UserDraft
    ) {
        if (_uiState.value.isSaving) return
        loadJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = false, isSaving = true, error = null) }
            try {
                if (editingId == null) {
                    repository.inviteUser(draft)
                } else {
                    repository.updateUser(editingId, draft)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        error = friendlyError(e, "Unable to save user. Please check your details and try again.")
                    )
                }
                return@launch
            }

            // Mutation succeeded — always emit navigation event even if list refresh blips.
            try {
                val refreshed = repository.loadUsers()
                _uiState.update {
                    it.copy(
                        users = refreshed,
                        isSaving = false,
                        hasLoadedOnce = true,
                        event = UserManagementEvent.UserSaved(isEdit = editingId != null)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { state ->
                    val updatedList = if (editingId != null) {
                        state.users.map { existing ->
                            if (existing.id == editingId) {
                                existing.copy(
                                    fullName = draft.fullName,
                                    username = draft.username,
                                    role = draft.role
                                )
                            } else {
                                existing
                            }
                        }
                    } else {
                        state.users
                    }
                    state.copy(
                        users = updatedList,
                        isSaving = false,
                        event = UserManagementEvent.UserSaved(isEdit = editingId != null)
                    )
                }
            }
        }
    }

    fun changeStatus(
        userId: String,
        newStatus: String
    ) {
        if (_uiState.value.isSaving) return
        loadJob?.cancel()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = false, isSaving = true, error = null) }
            try {
                repository.changeStatus(userId, newStatus)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        error = friendlyError(e, "Unable to update account status. Please try again.")
                    )
                }
                return@launch
            }

            try {
                val refreshed = repository.loadUsers()
                _uiState.update {
                    it.copy(
                        users = refreshed,
                        isSaving = false,
                        hasLoadedOnce = true,
                        event = UserManagementEvent.StatusChanged
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { state ->
                    state.copy(
                        users = state.users.map { existing ->
                            if (existing.id == userId) existing.copy(status = newStatus) else existing
                        },
                        isSaving = false,
                        event = UserManagementEvent.StatusChanged
                    )
                }
            }
        }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun friendlyError(e: Exception, fallback: String): String =
        friendlySupabaseError(e, fallback)
}

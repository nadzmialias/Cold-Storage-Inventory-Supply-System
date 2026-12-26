package com.csiss.inventory.ui.auth

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.csiss.inventory.data.CsissUser
import com.csiss.inventory.data.PendingPasswordSetupGuard
import com.csiss.inventory.data.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus

@Composable
fun CsissAuthGate(
    authViewModel: AuthViewModel = viewModel(),
    onSessionCleared: () -> Unit = {},
    content: @Composable (
        user: CsissUser,
        userEmail: String?,
        onLogout: () -> Unit
    ) -> Unit
) {
    val auth = remember { SupabaseClientProvider.client.auth }
    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current

    val sessionStatus by auth.sessionStatus.collectAsState()
    val uiState by authViewModel.uiState.collectAsState()
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var needsForegroundProfileCheck by remember { mutableStateOf(false) }

    val sessionUserId =
        (sessionStatus as? SessionStatus.Authenticated)
            ?.session
            ?.user
            ?.id

    // Track MainActivity foreground state so backgrounded MainActivity never signs out an active InvitationActivity session.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    needsForegroundProfileCheck = true
                }
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Re-verify active status once both foregrounded AND Supabase has finished restoring Authenticated status.
    LaunchedEffect(needsForegroundProfileCheck, isResumed, sessionUserId) {
        if (
            needsForegroundProfileCheck &&
            isResumed &&
            sessionUserId != null &&
            !PendingPasswordSetupGuard.isPending(appContext)
        ) {
            needsForegroundProfileCheck = false
            authViewModel.refreshProfileQuietly()
        }
    }

    val isPendingSetupAbandoned =
        isResumed &&
            PendingPasswordSetupGuard.isPending(appContext) &&
            !PendingPasswordSetupGuard.isSetupActivityActive

    // Clear profile and shell session state on genuine sign-out or revocation.
    LaunchedEffect(sessionStatus) {
        if (sessionStatus is SessionStatus.NotAuthenticated) {
            authViewModel.onSignedOut()
            onSessionCleared()
        }
    }

    LaunchedEffect(uiState.isUnauthorized) {
        if (uiState.isUnauthorized) {
            onSessionCleared()
        }
    }

    // Load profile when signed in/restored, and only enforce pending-setup cleanup when MainActivity is resumed.
    LaunchedEffect(sessionUserId, isResumed) {
        if (isPendingSetupAbandoned) {
            onSessionCleared()
            authViewModel.clearAbandonedPendingSetup(appContext)
        } else if (sessionUserId != null && !PendingPasswordSetupGuard.isPending(appContext)) {
            authViewModel.onAuthenticatedSession(sessionUserId, appContext)
        }
    }

    val logout: () -> Unit = {
        onSessionCleared()
        authViewModel.signOut(appContext)
    }

    val loadedProfile = uiState.profile
    val profileError = uiState.profileError

    when {
        isPendingSetupAbandoned -> {
            AuthLoading()
        }

        sessionStatus is SessionStatus.NotAuthenticated -> {
            LoginScreen()
        }

        loadedProfile != null -> {
            content(loadedProfile, uiState.userEmail, logout)
        }

        sessionStatus is SessionStatus.RefreshFailure -> {
            AuthErrorScreen(
                message = "Connection problem. Check your internet connection and try again.",
                showRetry = true,
                busy = uiState.isRetryingRefresh || uiState.isSigningOut,
                onRetry = { authViewModel.retrySessionRefresh() },
                onSignOut = logout
            )
        }

        profileError != null -> {
            AuthErrorScreen(
                message = profileError,
                showRetry = !uiState.isUnauthorized,
                busy = uiState.isLoadingProfile || uiState.isSigningOut,
                onRetry = { authViewModel.retryLoadProfile() },
                onSignOut = logout
            )
        }

        else -> {
            AuthLoading()
        }
    }
}

@Composable
private fun AuthLoading() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun AuthErrorScreen(
    message: String,
    showRetry: Boolean,
    busy: Boolean,
    onRetry: () -> Unit,
    onSignOut: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = message,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(20.dp))

        if (showRetry) {
            Button(
                onClick = onRetry,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Retry")
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Sign Out")
            }
        } else {
            Button(
                onClick = onSignOut,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Sign Out")
            }
        }
    }
}

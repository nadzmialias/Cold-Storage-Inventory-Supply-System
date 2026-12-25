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

    val sessionUserId =
        (sessionStatus as? SessionStatus.Authenticated)
            ?.session
            ?.user
            ?.id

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

    // Load profile when signed in or restored (and reject unfinished invite sessions).
    LaunchedEffect(sessionUserId) {
        if (sessionUserId != null) {
            authViewModel.onAuthenticatedSession(sessionUserId, appContext)
        }
    }

    // Re-verify active status when returning to foreground.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                authViewModel.refreshProfileQuietly()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val logout: () -> Unit = {
        onSessionCleared()
        authViewModel.signOut(appContext)
    }

    val loadedProfile = uiState.profile
    val profileError = uiState.profileError

    when {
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

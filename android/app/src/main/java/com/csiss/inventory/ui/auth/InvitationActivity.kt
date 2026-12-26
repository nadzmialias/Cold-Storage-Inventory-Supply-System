package com.csiss.inventory.ui.auth

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.csiss.inventory.MainActivity
import com.csiss.inventory.data.Authentication
import com.csiss.inventory.data.PendingPasswordSetupGuard
import com.csiss.inventory.data.SupabaseClientProvider
import com.csiss.inventory.ui.theme.CSISSTheme
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.handleDeeplinks
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class InvitationActivity : ComponentActivity() {

    companion object {
        private const val STATE_USER_ID = "state_invited_user_id"
        private const val STATE_ERROR = "state_invitation_error"
        private const val STATE_RECOVERY = "state_is_recovery"
        private const val STATE_TEMP_SESSION = "state_created_temp_session"
    }

    private val client = SupabaseClientProvider.client
    private val authRepository = Authentication()

    private var invitedUserId by mutableStateOf<String?>(null)
    private var invitationError by mutableStateOf<String?>(null)
    private var isRecoveryFlow by mutableStateOf(false)
    private var isLeaving by mutableStateOf(false)
    private var createdTemporarySession = false

    private var timeoutJob: Job? = null
    private var sessionJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PendingPasswordSetupGuard.markActivityActive(this)

        WindowCompat.getInsetsController(
            window,
            window.decorView
        ).isAppearanceLightStatusBars = true

        if (savedInstanceState != null) {
            invitedUserId = savedInstanceState.getString(STATE_USER_ID)
            invitationError = savedInstanceState.getString(STATE_ERROR)
            isRecoveryFlow = savedInstanceState.getBoolean(STATE_RECOVERY, false)
            createdTemporarySession = savedInstanceState.getBoolean(STATE_TEMP_SESSION, false)
            if (invitedUserId == null && invitationError == null) {
                invitationError = "Your verification session was interrupted. Please open the link again."
            }
        } else {
            handleInvitation(intent)
        }

        setContent {
            CSISSTheme(
                darkTheme = false,
                dynamicColor = false
            ) {
                BackHandler {
                    leaveInvitation()
                }

                when {
                    invitedUserId != null -> {
                        SetPasswordScreen(
                            invitedUserId = invitedUserId!!,
                            isPasswordReset = isRecoveryFlow,
                            onFinished = {
                                createdTemporarySession = false
                                PendingPasswordSetupGuard.clear(this@InvitationActivity)
                                openLogin()
                            },
                            onCancel = ::leaveInvitation
                        )
                    }

                    invitationError != null -> {
                        InvitationStatusScreen(
                            message = invitationError,
                            isPasswordReset = isRecoveryFlow,
                            isLeaving = isLeaving,
                            onBack = ::leaveInvitation
                        )
                    }

                    else -> {
                        InvitationStatusScreen(
                            message = null,
                            isPasswordReset = isRecoveryFlow,
                            isLeaving = isLeaving,
                            onBack = ::leaveInvitation
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_USER_ID, invitedUserId)
        outState.putString(STATE_ERROR, invitationError)
        outState.putBoolean(STATE_RECOVERY, isRecoveryFlow)
        outState.putBoolean(STATE_TEMP_SESSION, createdTemporarySession)
    }

    override fun onResume() {
        super.onResume()
        PendingPasswordSetupGuard.markActivityActive(this)
    }

    override fun onStop() {
        PendingPasswordSetupGuard.markActivityInactive(this)
        super.onStop()
    }

    override fun onDestroy() {
        PendingPasswordSetupGuard.markActivityInactive(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        PendingPasswordSetupGuard.markActivityActive(this)
        setIntent(intent)
        handleInvitation(intent)
    }

    private fun handleInvitation(incomingIntent: Intent) {
        timeoutJob?.cancel()
        sessionJob?.cancel()

        val hadPriorTempSession = createdTemporarySession
        invitedUserId = null
        invitationError = null
        isRecoveryFlow = false
        createdTemporarySession = false

        val uri = incomingIntent.data

        if (
            uri == null ||
            uri.scheme != "com.csiss.inventory" ||
            uri.host != "auth" ||
            uri.path != "/callback"
        ) {
            if (hadPriorTempSession) {
                lifecycleScope.launch {
                    authRepository.signOutLocalOnly()
                    PendingPasswordSetupGuard.clear(this@InvitationActivity)
                }
            }
            invitationError = "Invalid authentication link."
            return
        }

        // Supabase can return errors or tokens in the query or fragment.
        val fragment = uri.fragment?.let {
            Uri.parse("https://callback.invalid/?$it")
        }

        val hasTokens =
            !fragment?.getQueryParameter("access_token").isNullOrBlank() &&
                !fragment?.getQueryParameter("refresh_token").isNullOrBlank()

        val hasCode =
            !uri.getQueryParameter("code").isNullOrBlank()

        val linkType = uri.getQueryParameter("type")
            ?: fragment?.getQueryParameter("type")
        isRecoveryFlow = linkType == "recovery" || (hasCode && linkType != "invite")

        val linkKind = if (isRecoveryFlow) "reset link" else "invitation"

        val linkError =
            uri.getQueryParameter("error_description")
                ?: fragment?.getQueryParameter("error_description")
                ?: uri.getQueryParameter("error")
                ?: fragment?.getQueryParameter("error")

        if (linkError != null) {
            invitationError = sanitizeLinkError(linkError, linkKind)
            return
        }

        if (!hasTokens && !hasCode) {
            invitationError =
                "The $linkKind is missing authentication details. " +
                    "Please request a new $linkKind."
            return
        }

        // Guard BEFORE exchanging tokens so backgrounding/killing cannot enter MainActivity.
        createdTemporarySession = true
        PendingPasswordSetupGuard.markPending(this)

        timeoutJob = lifecycleScope.launch {
            delay(15_000L)

            if (invitedUserId == null && invitationError == null) {
                clearPendingSessionQuietly()
                invitationError =
                    "We couldn't verify this $linkKind. " +
                        "It may have expired or already been used. " +
                        "Please request a new $linkKind."
            }
        }

        try {
            client.handleDeeplinks(
                intent = incomingIntent,
                onSessionSuccess = { session ->
                    timeoutJob?.cancel()

                    val userId = session.user?.id

                    if (userId.isNullOrBlank()) {
                        lifecycleScope.launch { clearPendingSessionQuietly() }
                        invitationError = "Unable to identify your account."
                    } else {
                        sessionJob = lifecycleScope.launch {
                            val authenticated = withTimeoutOrNull(12_000L) {
                                client.auth.sessionStatus.first { status ->
                                    status is SessionStatus.Authenticated &&
                                        status.session.user?.id == userId
                                }
                            }

                            if (authenticated != null) {
                                invitationError = null
                                invitedUserId = userId
                            } else {
                                clearPendingSessionQuietly()
                                invitationError =
                                    "The verification session could not be established. " +
                                        "Please request a new $linkKind."
                            }
                        }
                    }
                }
            )
        } catch (_: Exception) {
            timeoutJob?.cancel()
            lifecycleScope.launch { clearPendingSessionQuietly() }
            invitationError =
                "Unable to verify your $linkKind. " +
                    "Please request a new $linkKind."
        }
    }

    private suspend fun clearPendingSessionQuietly(fastOfflineFallback: Boolean = false) {
        if (createdTemporarySession) {
            createdTemporarySession = false
            if (fastOfflineFallback) {
                val remoteDone = withTimeoutOrNull(3_000L) {
                    authRepository.signOut()
                    true
                }
                if (remoteDone == null) {
                    authRepository.signOutLocalOnly()
                }
            } else {
                authRepository.signOut()
            }
        }
        PendingPasswordSetupGuard.clear(this)
    }

    private fun leaveInvitation() {
        if (isLeaving) return
        isLeaving = true
        timeoutJob?.cancel()
        sessionJob?.cancel()

        if (!createdTemporarySession) {
            openLogin()
            return
        }

        lifecycleScope.launch {
            try {
                clearPendingSessionQuietly(fastOfflineFallback = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PendingPasswordSetupGuard.clear(this@InvitationActivity)
            }

            openLogin()
        }
    }

    private fun openLogin() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
        )
        finish()
    }
}

private fun sanitizeLinkError(rawError: String, linkKind: String): String {
    val lower = rawError.lowercase()
    return when {
        "expired" in lower || "otp_expired" in lower ->
            "This $linkKind has expired. Please request a new $linkKind."

        "invalid" in lower || "used" in lower || "access_denied" in lower ->
            "This $linkKind is invalid or has already been used. Please request a new $linkKind."

        else ->
            "Unable to verify this $linkKind. Please request a new $linkKind."
    }
}

@Composable
private fun InvitationStatusScreen(
    message: String?,
    isPasswordReset: Boolean,
    isLeaving: Boolean = false,
    onBack: () -> Unit
) {
    val navy = Color(0xFF132945)
    val muted = Color(0xFF506583)
    val loading = message == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF1F6FB))
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            if (loading) {
                CircularProgressIndicator(color = navy)
            } else {
                Text(
                    text = "!",
                    color = Color(0xFFB42332),
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = when {
                    loading && isPasswordReset -> "Verifying your reset link..."
                    loading -> "Verifying your invitation..."
                    isPasswordReset -> "Unable to Verify Reset Link"
                    else -> "Unable to Verify Invitation"
                },
                color = navy,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            if (!loading) {
                Text(
                    text = message.orEmpty(),
                    color = muted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center
                )
            }

            Button(
                onClick = onBack,
                enabled = !isLeaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = navy,
                    contentColor = Color.White
                )
            ) {
                Text(if (isLeaving) "Returning..." else "Return to Login")
            }
        }
    }
}

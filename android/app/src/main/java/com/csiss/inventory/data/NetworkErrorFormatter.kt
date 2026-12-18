package com.csiss.inventory.data

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

fun friendlySupabaseError(error: Throwable, fallback: String): String {
    val rawMessage = error.message.orEmpty()
    val lower = rawMessage.lowercase()

    val isTimeout =
        error is SocketTimeoutException ||
            error.cause is SocketTimeoutException ||
            error::class.java.simpleName.contains("Timeout", ignoreCase = true) ||
            lower.contains("request timeout") ||
            lower.contains("timed out") ||
            lower.contains("request_timeout")

    if (isTimeout) {
        return "Request timed out. Check your connection and tap Retry."
    }

    val isOffline =
        error is UnknownHostException ||
            error is ConnectException ||
            error is NoRouteToHostException ||
            error.cause is UnknownHostException ||
            error.cause is ConnectException ||
            lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("network is unreachable") ||
            lower.contains("software caused connection abort")

    if (isOffline) {
        return "Unable to reach server. Check your internet connection and tap Retry."
    }

    val cleaned = rawMessage
        .substringBefore("URL:")
        .substringBefore("url=")
        .substringBefore("[url=")
        .substringBefore("Headers:")
        .substringBefore("Code:")
        .substringBefore("\n")
        .trim()

    return if (
        cleaned.isNotEmpty() &&
        cleaned.length <= 200 &&
        !cleaned.contains("http://", ignoreCase = true) &&
        !cleaned.contains("https://", ignoreCase = true) &&
        !cleaned.contains("Exception")
    ) {
        cleaned
    } else {
        fallback
    }
}

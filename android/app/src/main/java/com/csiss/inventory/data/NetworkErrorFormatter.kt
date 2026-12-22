package com.csiss.inventory.data

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

fun friendlySupabaseError(error: Throwable, fallback: String): String {
    val causeChain = generateSequence(error) { it.cause }.take(6).toList()
    val rawMessage = error.message.orEmpty()
    val lower = rawMessage.lowercase()

    val isTimeout =
        causeChain.any {
            it is SocketTimeoutException ||
                it::class.java.simpleName.contains("Timeout", ignoreCase = true)
        } ||
            lower.contains("request timeout") ||
            lower.contains("timed out") ||
            lower.contains("request_timeout")

    if (isTimeout) {
        return "Request timed out. Check your connection and try again."
    }

    val isOffline =
        causeChain.any {
            it is UnknownHostException ||
                it is ConnectException ||
                it is NoRouteToHostException
        } ||
            lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("network is unreachable") ||
            lower.contains("software caused connection abort")

    if (isOffline) {
        return "Unable to reach server. Check your internet connection and try again."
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

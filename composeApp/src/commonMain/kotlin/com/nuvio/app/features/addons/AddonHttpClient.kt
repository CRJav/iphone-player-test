package com.nuvio.app.features.addons

import kotlinx.coroutines.CancellationException

internal suspend fun fetchAddonResponseText(
    url: String,
    forceRefresh: Boolean = false,
): String =
    try {
        if (forceRefresh) {
            httpGetTextWithHeaders(
                url = url,
                headers = mapOf("Cache-Control" to "no-cache"),
            )
        } else {
            httpGetText(url)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        // The network library puts the whole address into its messages.
        throw error.withoutAddresses()
    }

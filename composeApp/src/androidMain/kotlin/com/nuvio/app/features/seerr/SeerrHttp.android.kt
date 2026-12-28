package com.nuvio.app.features.seerr

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.HttpClient

/** That client has no cookies, no cache and no log, and follows no redirect. */
internal actual fun createSeerrHttpClient(): HttpClient = createApiHttpClient()

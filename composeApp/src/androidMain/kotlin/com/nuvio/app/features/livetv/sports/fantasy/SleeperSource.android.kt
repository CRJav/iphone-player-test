package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.HttpClient

/** That client has no cache and no log. */
internal actual fun createSleeperHttpClient(): HttpClient = createApiHttpClient()

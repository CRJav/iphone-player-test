package com.nuvio.app.features.servicepages

internal expect object NetflixTopTenStorage {
    fun loadPayload(list: String): String?
    fun savePayload(list: String, payload: String)
}

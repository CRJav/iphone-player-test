package com.nuvio.app.features.servicepages

/** The service pages exist on the iPhone only, so there is nothing to keep here. */
internal actual object NetflixTopTenStorage {
    actual fun loadPayload(list: String): String? = null

    actual fun savePayload(list: String, payload: String) = Unit
}

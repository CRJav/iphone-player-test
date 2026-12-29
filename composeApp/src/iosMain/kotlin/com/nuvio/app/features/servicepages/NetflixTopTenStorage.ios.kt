package com.nuvio.app.features.servicepages

import platform.Foundation.NSUserDefaults

internal actual object NetflixTopTenStorage {
    private const val payloadKey = "netflix_top_ten_"

    actual fun loadPayload(list: String): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(payloadKey + list)

    actual fun savePayload(list: String, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = payloadKey + list)
    }
}

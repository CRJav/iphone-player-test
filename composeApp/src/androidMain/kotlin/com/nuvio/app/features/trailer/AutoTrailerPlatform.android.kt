package com.nuvio.app.features.trailer

/** Android keeps its own hero trailer and its own switch; nothing here is used. */
internal actual object AutoTrailerPlatform {
    actual val managed: Boolean = false

    actual fun otherAudioPlaying(): Boolean = false

    actual fun playerExpected(): Boolean = false

    actual fun vpnProtected(): Boolean = false

    actual fun loadChoice(name: String): Boolean? = null

    actual fun saveChoice(name: String, value: Boolean) = Unit
}

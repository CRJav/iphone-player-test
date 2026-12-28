package com.nuvio.app.features.trailer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal expect object AutoTrailerPlatform {
    /** Trailers follow the rules in this package. False: the platform keeps its own hero trailer. */
    val managed: Boolean

    /** Sound of another app. Asked before the trailer activates anything. */
    fun otherAudioPlaying(): Boolean

    /** A player is about to come back, though none is open now: music between two songs. */
    fun playerExpected(): Boolean

    fun vpnProtected(): Boolean

    /** Kept per profile. Null: never chosen. */
    fun loadChoice(name: String): Boolean?

    fun saveChoice(name: String, value: Boolean)
}

internal data class AutoTrailerChoices(
    val enabled: Boolean = true,
    val onMobileData: Boolean = true,
)

/**
 * Stored apart from the detail page's settings: `hero_trailer_playback` there was written as false on every first start,
 * so it can't tell a choice from a default, and another device that syncs that payload would drop names it doesn't know.
 */
internal object AutoTrailerSettings {
    private const val ENABLED = "auto_trailers_enabled"
    private const val MOBILE_DATA = "auto_trailers_mobile_data"
    private const val SOUND_OFF = "auto_trailers_sound_off"

    private val _choices = MutableStateFlow(AutoTrailerChoices())
    val choices: StateFlow<AutoTrailerChoices> = _choices.asStateFlow()

    /** Reads the active profile's choices. Cheap, so every page that shows or uses them calls it. */
    fun load() {
        _choices.value = AutoTrailerChoices(
            enabled = AutoTrailerPlatform.loadChoice(ENABLED) ?: true,
            onMobileData = AutoTrailerPlatform.loadChoice(MOBILE_DATA) ?: true,
        )
    }

    fun setEnabled(enabled: Boolean) {
        AutoTrailerPlatform.saveChoice(ENABLED, enabled)
        load()
    }

    fun setOnMobileData(enabled: Boolean) {
        AutoTrailerPlatform.saveChoice(MOBILE_DATA, enabled)
        load()
    }

    var soundOff: Boolean
        get() = AutoTrailerPlatform.loadChoice(SOUND_OFF) ?: false
        set(value) = AutoTrailerPlatform.saveChoice(SOUND_OFF, value)
}

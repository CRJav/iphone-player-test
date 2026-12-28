package com.nuvio.app.features.details

import com.nuvio.app.features.trailer.AutoTrailerPlatform
import com.nuvio.app.features.trailer.AutoTrailerSettings
import com.nuvio.app.features.trailer.AutoTrailers
import com.nuvio.app.features.trailer.TrailerSoundState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object HeroTrailerAudioState {
    private val _muted = MutableStateFlow(true)

    /** The sound rules of trailers that play by themselves; only a tap is saved. Elsewhere: muted at every start. */
    internal val sound = TrailerSoundState(
        load = { AutoTrailerSettings.soundOff },
        save = { AutoTrailerSettings.soundOff = it },
    )

    val muted: StateFlow<Boolean> = if (AutoTrailers.available) sound.muted else _muted.asStateFlow()

    fun toggleMuted() {
        if (AutoTrailers.available) {
            sound.tap(AutoTrailerPlatform.otherAudioPlaying())
        } else {
            _muted.value = !_muted.value
        }
    }
}

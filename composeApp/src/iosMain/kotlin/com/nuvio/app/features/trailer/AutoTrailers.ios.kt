@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.features.trailer

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.livetv.ui.IosMusicPlayback
import com.nuvio.app.features.settings.currentIosPlaybackRoute
import platform.AVFAudio.*
import platform.Foundation.NSUserDefaults

/**
 * Called by Swift where every player of the app takes the audio session, before it does, and after it gave it back. All
 * of them are mpv players behind the same controller: film, channel, small window, multiview, recording, Watch Party,
 * music and the trailer popup. Main thread only.
 */
fun iosPlayerTakesAudio() = AutoTrailers.stage.playerStarts()

fun iosPlayerGaveAudioBack() = AutoTrailers.stage.playerEnds()

/**
 * Called by Swift at every change of the connection. [path] tells one connection from another; it stays in memory and is
 * never written anywhere. Main thread only.
 */
fun setIosTrailerNetwork(mobileData: Boolean, lowDataMode: Boolean, path: String) {
    // First: whoever is woken by the network must not find an old address.
    AutoTrailers.addresses.pathIs(path)
    AutoTrailers.network.value = TrailerNetwork(mobileData = mobileData, lowDataMode = lowDataMode)
}

internal actual object AutoTrailerPlatform {
    actual val managed: Boolean = true

    actual fun otherAudioPlaying(): Boolean = IosTrailerAudio.otherAudioPlaying()

    actual fun playerExpected(): Boolean = IosMusicPlayback.current != null

    // AVPlayer can't use the VPN's local proxy.
    actual fun vpnProtected(): Boolean = currentIosPlaybackRoute().protectionRequired

    actual fun loadChoice(name: String): Boolean? {
        val key = ProfileScopedKey.of(name)
        val defaults = NSUserDefaults.standardUserDefaults
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveChoice(name: String, value: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(value, forKey = ProfileScopedKey.of(name))
    }
}

/**
 * The trailer's side of the one audio session of the app. Never PlayerAudioSessionController's .playback: that stops
 * music and ignores the silent switch. Only the trailer that holds the turn of [TrailerStage] calls the functions that
 * change something, so no player owns the session at that time; [letGo] does nothing unless a trailer activated it.
 */
internal object IosTrailerAudio {
    private val session get() = AVAudioSession.sharedInstance()
    private var active = false

    /** Other audio was paused for the trailer. */
    var takesOver = false
        private set

    /** Another app holds the sound, for example a call. */
    fun otherAudioComesFirst(): Boolean = session.secondaryAudioShouldBeSilencedHint

    fun otherAudioPlaying(): Boolean = session.otherAudioPlaying || otherAudioComesFirst()

    /**
     * Muted. Nothing is activated; .ambient mixes, should AVPlayer activate the session by itself. False: iOS refused
     * that category, and what an earlier player left behind could stop other audio.
     */
    fun quiet(): Boolean {
        if (takesOver) letGo(notifyOthers = true)
        return active || category(AVAudioSessionCategoryAmbient)
    }

    /** Sound while nothing else plays: mixes and obeys the silent switch. False: iOS refused. */
    fun mix(): Boolean {
        if (takesOver) letGo(notifyOthers = true)
        if (!active) active = category(AVAudioSessionCategoryAmbient) && session.setActive(true, error = null)
        return active
    }

    /** Sound after a tap over other audio: pauses that and still obeys the silent switch. False: iOS refused. */
    fun takeOver(): Boolean {
        if (takesOver) return true
        // Other audio is interrupted by an activation, so a session that is already active is closed first.
        session.setActive(false, error = null)
        active = category(AVAudioSessionCategorySoloAmbient) && session.setActive(true, error = null)
        takesOver = active
        return active
    }

    /** [notifyOthers]: paused audio may go on. Not when a player comes right after, or music would start for a moment. */
    fun letGo(notifyOthers: Boolean) {
        if (!active) return
        active = false
        takesOver = false
        val options: AVAudioSessionSetActiveOptions =
            if (notifyOthers) AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation else 0u
        session.setActive(false, withOptions = options, error = null)
    }

    // Names every part: a film leaves the mode and the long-form policy of .playback behind. False: not granted.
    private fun category(name: String?): Boolean {
        val category = name ?: return false
        return session.setCategory(
            category,
            mode = AVAudioSessionModeDefault,
            routeSharingPolicy = AVAudioSessionRouteSharingPolicyDefault,
            options = 0u,
            error = null,
        )
    }
}

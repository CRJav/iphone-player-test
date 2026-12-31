package com.nuvio.app.features.trailer

/** What the phone is connected through. Null in [TrailerConditions]: iOS has not said yet. */
internal data class TrailerNetwork(val mobileData: Boolean, val lowDataMode: Boolean)

internal data class TrailerConditions(
    val switchedOn: Boolean,
    val alsoOnMobileData: Boolean,
    val network: TrailerNetwork?,
    /** Any player of the app is open, also a paused one. */
    val playerActive: Boolean,
    /** The in-app VPN is on. A trailer would connect past it. */
    val vpnProtected: Boolean,
    /** The page is the one in front and the app is active. */
    val inFront: Boolean,
    /** The page's own say: the picture is in view and nothing covers it. */
    val onScreen: Boolean,
)

/** Asked before a trailer is looked up, before it starts and for as long as it runs. */
internal fun mayPlayTrailer(conditions: TrailerConditions): Boolean = with(conditions) {
    switchedOn &&
        network != null &&
        !network.lowDataMode &&
        (alsoOnMobileData || !network.mobileData) &&
        !playerActive &&
        !vpnProtected &&
        inFront &&
        onScreen
}

/** So many of a title's trailers are tried at most. */
internal const val MAX_TRAILERS = 3

/** How a trailer stands towards the sound of other apps. */
internal enum class TrailerSession {
    /** Muted: other sound goes on. */
    Quiet,

    /** Sounds while nothing else plays. */
    Mixes,

    /** The user asked for the sound over other audio: that pauses. */
    TakesOver,
}

/**
 * The operator's sound rules. [turnedOff] is the user's choice and the only part that is saved; [otherAudio] mutes this
 * trailer until [takeOver], a tap on the speaker. The silent switch is iOS's part.
 */
internal data class TrailerSound(
    val turnedOff: Boolean = false,
    val otherAudio: Boolean = false,
    val takeOver: Boolean = false,
) {
    val muted: Boolean get() = turnedOff || (otherAudio && !takeOver)

    val session: TrailerSession
        get() = when {
            muted -> TrailerSession.Quiet
            otherAudio -> TrailerSession.TakesOver
            else -> TrailerSession.Mixes
        }

    /** Other audio began. The trailer stays muted when it ends again: sound never starts by surprise. */
    fun otherAudioStarted(): TrailerSound = copy(otherAudio = true, takeOver = false)

    fun tapped(otherAudioPlaying: Boolean): TrailerSound {
        if (!muted) return copy(turnedOff = true, takeOver = false)
        val other = otherAudio || otherAudioPlaying
        return TrailerSound(turnedOff = false, otherAudio = other, takeOver = other)
    }
}

/** One address of a trailer, as far as choosing needs it. */
internal data class TrailerFormat(
    val url: String,
    val container: String,
    val codec: String = "",
    val height: Int = 0,
)

/**
 * What Apple's player can open: HLS, or H.264 and AAC in mp4; never webm, VP9, AV1 or Opus. HLS comes first, because it
 * fits itself to the connection and carries the sound. A separate picture is worth joining to its sound only when the
 * file with both is small. Lists are sorted best first. Null: no trailer.
 */
internal fun chooseAvPlayerTrailer(
    hlsUrl: String?,
    combined: List<TrailerFormat>,
    pictures: List<TrailerFormat>,
    sounds: List<TrailerFormat>,
): TrailerPlaybackSource? {
    if (!hlsUrl.isNullOrBlank()) return TrailerPlaybackSource(videoUrl = hlsUrl)
    val both = combined.filter { it.isAvcMp4 }.maxByOrNull { it.height }
    if (both != null && both.height >= GOOD_HEIGHT) return TrailerPlaybackSource(videoUrl = both.url)
    val picture = pictures.filter { it.isAvcMp4 && it.height <= MAX_HEIGHT }.maxByOrNull { it.height }
    val sound = sounds.firstOrNull { it.container == "m4a" }
    if (picture != null && sound != null && picture.height > (both?.height ?: 0)) {
        return TrailerPlaybackSource(videoUrl = picture.url, audioUrl = sound.url)
    }
    return both?.let { TrailerPlaybackSource(videoUrl = it.url) }
}

private val TrailerFormat.isAvcMp4: Boolean get() = container == "mp4" && codec == "avc"

private const val GOOD_HEIGHT = 720
private const val MAX_HEIGHT = 1080

/** For the direct address of an add-on, which says nothing but its name. */
internal fun avPlayerMayOpen(url: String): Boolean {
    val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase()
    return url.isNotBlank() && name.substringAfterLast('.', "") !in unplayableEndings
}

private val unplayableEndings = setOf("webm", "mkv", "avi", "flv", "ogv", "wmv", "mpd")

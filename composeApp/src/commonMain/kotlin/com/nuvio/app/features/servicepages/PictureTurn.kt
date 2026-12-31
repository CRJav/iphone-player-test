package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.TrailerMiss
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** A picture that can play: the list's item it is in and the title it shows. */
internal data class PictureKey(val item: String, val title: String)

/** From where to where a picture reaches in the list, in px like its layoutInfo. */
internal data class PicturePlace(val top: Int, val bottom: Int) {
    val middle: Float get() = (top + bottom) / 2f
}

/** Null while its item isn't open far enough for the whole picture. [inset]: the space above the picture in the item. */
internal fun picturePlace(itemOffset: Int, itemSize: Int, inset: Int, height: Int): PicturePlace? =
    PicturePlace(itemOffset + inset, itemOffset + inset + height).takeIf { inset + height <= itemSize + ROUNDING_PX }

/**
 * The large card fills its item but for the [margin] above and below. So its height comes from the layout: when the phone
 * is turned, the page knows the new one a frame before the list. Null for an item without a card.
 */
internal fun topPicturePlace(itemOffset: Int, itemSize: Int, margin: Int): PicturePlace? =
    PicturePlace(itemOffset + margin, itemOffset + itemSize - margin).takeIf { it.bottom > it.top }

/** The part of the list that nothing covers. */
internal data class FreeSpace(val top: Int, val bottom: Int) {
    val middle: Float get() = (top + bottom) / 2f

    fun shows(place: PicturePlace): Boolean = place.bottom > top && place.top < bottom

    /** Also when it is higher than the space and fills it. */
    fun showsWhole(place: PicturePlace): Boolean =
        place.top >= top - ROUNDING_PX && place.bottom <= bottom + ROUNDING_PX ||
            place.top <= top + ROUNDING_PX && place.bottom >= bottom - ROUNDING_PX

    /** How much of the picture is visible, or how much of the space it fills when it is higher than that. 0 to 1. */
    fun share(place: PicturePlace): Float = if (shows(place)) overlap(place).toFloat() / fullOverlap(place) else 0f

    /** Whether so much is visible that a trailer goes on which had [startShare] of its picture visible when it was chosen. */
    fun keepsPlaying(place: PicturePlace, startShare: Float): Boolean =
        shows(place) &&
            overlap(place) >= minOf(KEEPS_PLAYING_SHARE, startShare) * fullOverlap(place) - KEEPS_PLAYING_TOLERANCE_PX

    private fun overlap(place: PicturePlace): Int = minOf(place.bottom, bottom) - maxOf(place.top, top)
    private fun fullOverlap(place: PicturePlace): Int = minOf(place.bottom - place.top, bottom - top)

    fun holdsMiddleOf(place: PicturePlace): Boolean = place.middle >= top && place.middle <= bottom
}

/** [hasTrailer]: its details are there with at least one. Without, a search may still find one. */
internal data class PagePicture(val key: PictureKey, val place: PicturePlace, val hasTrailer: Boolean)

/** The page at rest. [topItem] is the item of the large card; [top] and [bottom] are the list's ends that are near. */
internal data class PicturePage(
    val pictures: List<PagePicture>,
    val space: FreeSpace,
    val topItem: String? = null,
    val top: ListEnd? = null,
    val bottom: ListEnd? = null,
) {
    val visible: List<PagePicture> get() = pictures.filter { space.shows(it.place) }

    /** See [FreeSpace.share]. Null when the picture isn't there. */
    fun shareOf(key: PictureKey): Float? = pictures.firstOrNull { it.key == key }?.let { space.share(it.place) }

    /** See [FreeSpace.keepsPlaying]. */
    fun keepsPlaying(choice: PictureChoice): Boolean =
        pictures.any { it.key == choice.key && space.keepsPlaying(it.place, choice.startShare) }

    /**
     * The picture whose turn it is: at the very top the large card, else a whole one before a cut one, and of these the
     * nearest to the [line], the upper one of two. [asNext]: only one with a trailer, and a cut
     * one only with its middle in the free space.
     */
    fun best(skip: Set<PictureKey> = emptySet(), asNext: Boolean = false): PictureKey? {
        val open = visible
            .filter { it.key !in skip }
            .filter { !asNext || it.hasTrailer && (space.showsWhole(it.place) || space.holdsMiddleOf(it.place)) }
            .sortedBy { it.place.top }
        if (open.isEmpty()) return null
        if (top != null && top.distance <= ROUNDING_PX) {
            open.firstOrNull { it.key.item == topItem }?.let { return it.key }
        }
        val line = line(open)
        return open.filter { space.showsWhole(it.place) }.ifEmpty { open }.minByOrNull { abs(it.place.middle - line) }?.key
    }

    /** The middle of the free space. Near the list's ends it moves to the first or the last picture, as in [previewKey]. */
    private fun line(open: List<PagePicture>): Float {
        val middle = space.middle
        val up = top?.let { (open.first().place.middle + it.distance - middle).coerceAtMost(0f) } ?: 0f
        val down = bottom?.let { (open.last().place.middle - it.distance - middle).coerceAtLeast(0f) } ?: 0f
        val toTop = if (top == null) 0f else top.nearness * (bottom?.leavesTo(top) ?: 1f)
        val toBottom = if (bottom == null) 0f else bottom.nearness * (top?.leavesTo(bottom) ?: 1f)
        return middle + up * toTop + down * toBottom
    }
}

/**
 * Whether the trailer whose turn it is may be on the page now. One that shows goes on, also while something moves, until
 * its own row is swiped or too little of it is visible ([keepsPlaying]). One that is still to come only counts at rest. To
 * let every movement end a trailer again, begin with `if (isMoving()) return false`.
 *
 * [isVisible] and [keepsPlaying] read the list's layout, so while something moves they are asked only for one that shows.
 */
internal fun mayBeOnPage(
    isShowing: Boolean,
    isMoving: () -> Boolean,
    isOwnRowMoving: () -> Boolean,
    isVisible: () -> Boolean,
    keepsPlaying: () -> Boolean,
): Boolean = if (isShowing) !isOwnRowMoving() && keepsPlaying() else !isMoving() && isVisible()

/** One turn of one picture. Each is an object of its own, also when the same title gets another turn. */
internal class PictureChoice(
    val key: PictureKey,
    startShare: Float,
    /** It plays in place of one that has nothing to show, or not yet. */
    val isNext: Boolean = false,
    /** It has had its trailer: it only keeps the others still. */
    val isOver: Boolean = false,
) {
    /** How much of it was visible at the last rest before its trailer showed, see [FreeSpace.keepsPlaying]. */
    var startShare: Float = startShare
        internal set
}

/** What is known of a title's details, which bring its trailers. */
internal enum class CardDetailsStep { COMING, THERE, FAILED, NEVER }

/** [title]: null when it is none that can be asked for. */
internal fun cardDetailsStep(title: ServiceTitleKey?, hasDetails: Boolean, failed: Set<ServiceTitleKey>): CardDetailsStep = when {
    hasDetails -> CardDetailsStep.THERE
    title == null || title.id !is TitleId.Tmdb -> CardDetailsStep.NEVER
    title in failed -> CardDetailsStep.FAILED
    else -> CardDetailsStep.COMING
}

internal enum class TrailerStep {
    /** Its details, its address or its first picture are still to come. */
    COMING,
    SHOWING,

    /** It has shown a picture. */
    FINISHED,

    /** There is nothing to play. */
    MISSED,

    /** Nothing came, but another time it may. */
    NO_ANSWER,

    /** Something took its place before the first picture, or it hasn't been allowed to begin. */
    IDLE,
}

/** [isOnPage]: the page shows it now. */
internal fun trailerStep(trailer: AutoTrailer, isOnPage: Boolean, details: CardDetailsStep): TrailerStep = when {
    trailer.miss == TrailerMiss.CERTAIN -> TrailerStep.MISSED
    trailer.miss == TrailerMiss.UNCERTAIN -> TrailerStep.NO_ANSWER
    trailer.showing && isOnPage -> TrailerStep.SHOWING
    trailer.over -> TrailerStep.FINISHED
    details == CardDetailsStep.NEVER -> TrailerStep.MISSED
    details == CardDetailsStep.FAILED -> TrailerStep.NO_ANSWER
    details == CardDetailsStep.COMING || trailer.searching || trailer.source != null -> TrailerStep.COMING
    else -> TrailerStep.IDLE
}

/** How far the trailer of [choice] is. */
internal data class TrailerProgress(val choice: PictureChoice?, val step: TrailerStep)

/**
 * Whose turn it is to play on a page. It is chosen while the page rests, and then stays until the user moves the list or
 * a row with a wide card. Only when nothing comes, or it takes too long, the turn passes on, once.
 */
@Stable
internal class PictureTurn {
    var choice: PictureChoice? by mutableStateOf(null)
        private set

    private var hasMoved = false

    /** Those without a trailer, as long as they are on the screen. */
    private val missed = mutableSetOf<PictureKey>()

    /** The one that had its trailer in the turn before. */
    private var finished: PictureKey? = null

    fun moved() {
        hasMoved = true
    }

    /** Nothing moves. Call it again whenever the page or the progress has changed. */
    fun rests(page: PicturePage, progress: TrailerProgress) {
        val now = choice
        val step = stepOf(now, progress)
        // The last step of a scroll has cut it too far: it ends now, and that the user has moved still counts then.
        if (now != null && step == TrailerStep.SHOWING && !page.keepsPlaying(now)) return
        val isNewTurn = hasMoved || now == null
        hasMoved = false
        // Of one that played in place of another only the first trailer was tried: that says too little.
        if (now != null && !now.isNext && step == TrailerStep.MISSED) missed += now.key
        missed.retainAll(page.visible.mapTo(mutableSetOf()) { it.key })
        // Until it shows the page may still shift, and what is visible then has to be enough.
        if (now != null && step != TrailerStep.SHOWING) page.shareOf(now.key)?.let { now.startShare = it }
        when {
            step == TrailerStep.SHOWING -> Unit
            isNewTurn -> {
                finished = now?.key?.takeIf { step == TrailerStep.FINISHED }
                choose(page.best(missed), page)
            }
            now == null || now.isNext || step == TrailerStep.FINISHED -> Unit
            step == TrailerStep.MISSED || step == TrailerStep.NO_ANSWER -> nextAfter(now, page)?.let { chooseNext(it, page) }
            // More of the page may have come meanwhile.
            else -> {
                val best = page.best(missed)
                if (best != now.key) choose(best, page)
            }
        }
    }

    /**
     * [slow] takes too long: another one plays instead if [isKnown] says that its address is there already. The slow one
     * has only lost this turn. False when nothing has changed.
     */
    fun passOn(slow: PictureChoice, page: PicturePage, progress: TrailerProgress, isKnown: (PictureKey) -> Boolean): Boolean {
        if (choice !== slow || slow.isNext || hasMoved || stepOf(slow, progress) != TrailerStep.COMING) return false
        val next = nextAfter(slow, page)?.takeIf(isKnown) ?: return false
        chooseNext(next, page)
        return true
    }

    private fun nextAfter(first: PictureChoice, page: PicturePage): PictureKey? =
        page.best(skip = missed + setOfNotNull(first.key, finished), asNext = true)

    private fun choose(key: PictureKey?, page: PicturePage) {
        choice = key?.let { PictureChoice(it, page.shareOf(it) ?: 0f, isOver = it == finished) }
    }

    private fun chooseNext(key: PictureKey, page: PicturePage) {
        choice = PictureChoice(key, page.shareOf(key) ?: 0f, isNext = true)
    }

    /** What an earlier choice's trailer still tells says nothing about this one. */
    private fun stepOf(now: PictureChoice?, progress: TrailerProgress): TrailerStep = when {
        now == null -> TrailerStep.IDLE
        now.isOver -> TrailerStep.FINISHED
        progress.choice === now -> progress.step
        else -> TrailerStep.COMING
    }
}

/**
 * Calls [passOn] when a trailer that may play now is slow, again and again until it says that another one plays. It has
 * [NEXT_AFTER_MS] until its address is there, and once more as long from then to its first picture. Cancel it when that comes.
 */
internal suspend fun passOnWhenSlow(awaitAddress: suspend () -> Unit, passOn: () -> Boolean) {
    var hasAddress = comesWithin(NEXT_AFTER_MS, awaitAddress)
    while (!hasAddress) {
        if (passOn()) return
        hasAddress = comesWithin(ASK_AGAIN_MS, awaitAddress)
    }
    delay(NEXT_AFTER_MS)
    while (!passOn()) delay(ASK_AGAIN_MS)
}

private suspend fun comesWithin(millis: Long, awaitAddress: suspend () -> Unit): Boolean =
    withTimeoutOrNull(millis) {
        awaitAddress()
        true
    } ?: false

internal const val NEXT_AFTER_MS = 4_000L

/** The addresses are no state that tells of its changes. */
private const val ASK_AGAIN_MS = 250L
private const val ROUNDING_PX = 1

/** A trailer goes on until less than this of its picture is visible. */
internal const val KEEPS_PLAYING_SHARE = 0.75f

/** So that no rounding in the layout ends it. */
private const val KEEPS_PLAYING_TOLERANCE_PX = 4

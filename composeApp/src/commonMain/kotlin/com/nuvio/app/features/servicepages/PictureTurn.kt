package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.trailer.AutoTrailer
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

/** The part of the list that nothing covers. */
internal data class FreeSpace(val top: Int, val bottom: Int) {
    val middle: Float get() = (top + bottom) / 2f

    fun shows(place: PicturePlace): Boolean = place.bottom > top && place.top < bottom

    /** Also when it is higher than the space and fills it. */
    fun showsWhole(place: PicturePlace): Boolean =
        place.top >= top - ROUNDING_PX && place.bottom <= bottom + ROUNDING_PX ||
            place.top <= top + ROUNDING_PX && place.bottom >= bottom - ROUNDING_PX

    fun holdsMiddleOf(place: PicturePlace): Boolean = place.middle >= top && place.middle <= bottom
}

internal data class PagePicture(val key: PictureKey, val place: PicturePlace)

/** The page at rest. [topItem] is the item of the large card; [top] and [bottom] are the list's ends that are near. */
internal data class PicturePage(
    val pictures: List<PagePicture>,
    val space: FreeSpace,
    val topItem: String? = null,
    val top: ListEnd? = null,
    val bottom: ListEnd? = null,
) {
    val visible: List<PagePicture> get() = pictures.filter { space.shows(it.place) }

    /**
     * The picture whose turn it is: at the very top the large card, else a whole one before a cut one, and of these the
     * nearest to the [line], the upper one of two. [asNext]: a cut one only with its middle in the free space.
     */
    fun best(skip: Set<PictureKey> = emptySet(), asNext: Boolean = false): PictureKey? {
        val open = visible
            .filter { it.key !in skip && (!asNext || space.showsWhole(it.place) || space.holdsMiddleOf(it.place)) }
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
 * Whether the trailer goes on although something moves: only one that shows, as long as its picture is whole while the
 * list moves, and not when its own row is swiped. To let every movement end it again, put `false` in place of the one call.
 */
internal fun goesOnWhileMoving(
    isShowing: Boolean,
    isOwnRowMoving: () -> Boolean,
    isListMoving: () -> Boolean,
    isWhole: () -> Boolean,
): Boolean = isShowing && !isOwnRowMoving() && (!isListMoving() || isWhole())

/** One turn of one picture. Each is an object of its own, also when the same title gets another turn. */
internal class PictureChoice(
    val key: PictureKey,
    /** It plays in place of one that has nothing to show, or not yet. */
    val isNext: Boolean = false,
    /** It has had its trailer: it only keeps the others still. */
    val isOver: Boolean = false,
)

internal enum class TrailerStep {
    /** Its details, its address or its first picture are still to come. */
    COMING,
    SHOWING,

    /** It has shown a picture. */
    FINISHED,

    /** Nothing came. */
    MISSED,

    /** Something took its place before the first picture, or it hasn't been allowed to begin. */
    IDLE,
}

/** [isOnPage]: the page shows it now. [hasRequest]: the title's details are there. */
internal fun trailerStep(trailer: AutoTrailer, isOnPage: Boolean, hasRequest: Boolean): TrailerStep = when {
    trailer.missed -> TrailerStep.MISSED
    trailer.showing && isOnPage -> TrailerStep.SHOWING
    trailer.over -> TrailerStep.FINISHED
    !hasRequest || trailer.searching || trailer.source != null -> TrailerStep.COMING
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
        val isNewTurn = hasMoved || now == null
        hasMoved = false
        // Of one that played in place of another only the first trailer was tried: that says too little.
        if (now != null && !now.isNext && step == TrailerStep.MISSED) missed += now.key
        missed.retainAll(page.visible.mapTo(mutableSetOf()) { it.key })
        when {
            step == TrailerStep.SHOWING -> Unit
            isNewTurn -> {
                finished = now?.key?.takeIf { step == TrailerStep.FINISHED }
                choose(page.best(missed))
            }
            now == null || now.isNext || step == TrailerStep.FINISHED -> Unit
            step == TrailerStep.MISSED -> nextAfter(now, page)?.let { choice = PictureChoice(it, isNext = true) }
            // More of the page may have come meanwhile.
            else -> {
                val best = page.best(missed)
                if (best != now.key) choose(best)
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
        choice = PictureChoice(next, isNext = true)
        return true
    }

    private fun nextAfter(first: PictureChoice, page: PicturePage): PictureKey? =
        page.best(skip = missed + setOfNotNull(first.key, finished), asNext = true)

    private fun choose(key: PictureKey?) {
        choice = key?.let { PictureChoice(it, isOver = it == finished) }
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

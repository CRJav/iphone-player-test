package com.nuvio.app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.core.ui.NativeTabBridge

/**
 * When the iPhone's own bottom menu is small. [travelled] is the way scrolled in one direction so far, in dp,
 * negative while scrolling down. [held]: the menu was opened by a tap or a page change, so a list that is still
 * gliding must not close it again; the next finger scroll may.
 */
internal data class MenuBarState(
    val small: Boolean = false,
    val travelled: Float = 0f,
    val held: Boolean = false,
) {
    /** [moved]: how far the page really scrolled (dp, positive towards its top). [atTop]: it can't go further up. */
    fun scrolled(moved: Float, atTop: Boolean, byFinger: Boolean): MenuBarState {
        if (held && !byFinger) return this
        if (atTop) return MenuBarState()
        if (moved == 0f) return this
        val total = if ((moved > 0f) == (travelled > 0f)) travelled + moved else moved
        return when {
            total <= -TURN_AFTER -> MenuBarState(small = true)
            total >= TURN_AFTER -> MenuBarState()
            else -> MenuBarState(small = small, travelled = total)
        }
    }

    companion object {
        /** Scrolling this far in one direction (dp) changes the menu; less is a small movement. */
        const val TURN_AFTER = 24f
    }
}

/** The state behind the menu that ContentView.swift draws. One for the app: every main page has its own Compose view. */
internal object PhoneMenuBar {
    /** The whole menu's room from the bottom of the screen: 22 below it, 62 high, 8 free above (ContentView.swift). */
    private val Room = 92.dp

    private var state = MenuBarState()
    val small: Boolean get() = state.small

    fun scrolled(moved: Float, atTop: Boolean, byFinger: Boolean) {
        if (PhoneMenu.smallWhileScrolling()) update(state.scrolled(moved, atTop, byFinger))
    }

    fun showWhole() = update(MenuBarState(held = true))

    private fun update(next: MenuBarState) {
        val changed = next.small != state.small
        state = next
        if (changed) NativeTabBridge.publishMenuBarChanged()
    }

    /** What pages leave free above the safe area. Always for the whole menu, so lists don't jump when it gets small. */
    @Composable
    fun space(): Dp =
        (Room - WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()).coerceAtLeast(0.dp)
}

/**
 * Sees the scrolling that the page below it really did. Sideways rows report no height, and a page too short to
 * scroll reports nothing.
 */
@Composable
internal fun rememberPhoneMenuBarConnection(): NestedScrollConnection {
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return remember(density, lifecycle) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // A page that was just left can still be gliding.
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    PhoneMenuBar.scrolled(
                        moved = consumed.y / density.density,
                        atTop = available.y > 0.5f,
                        byFinger = source == NestedScrollSource.UserInput,
                    )
                }
                return Offset.Zero
            }
        }
    }
}

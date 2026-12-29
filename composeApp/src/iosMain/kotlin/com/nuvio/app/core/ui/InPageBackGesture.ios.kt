package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import platform.Foundation.NSSelectorFromString
import platform.UIKit.UIGestureRecognizer
import platform.UIKit.UIGestureRecognizerDelegateProtocol
import platform.UIKit.UIGestureRecognizerStateEnded
import platform.UIKit.UIRectEdgeLeft
import platform.UIKit.UIRectEdgeRight
import platform.UIKit.UIScreenEdgePanGestureRecognizer
import platform.UIKit.UIViewController
import platform.UIKit.navigationController
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun InPageBackGesture(enabled: Boolean, onBack: () -> Unit) {
    val viewController = LocalUIViewController.current
    val fromRight = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestOnBack by rememberUpdatedState(onBack)
    DisposableEffect(viewController, enabled, fromRight) {
        if (!enabled) return@DisposableEffect onDispose { }
        // The recognizer holds its target and its delegate weakly; onDispose below keeps this one alive.
        val handler = EdgeSwipeHandler(viewController, fromRight) { latestOnBack() }
        val swipe = UIScreenEdgePanGestureRecognizer(
            target = handler,
            action = NSSelectorFromString("onSwipe:"),
        )
        swipe.edges = if (fromRight) UIRectEdgeRight else UIRectEdgeLeft
        swipe.delegate = handler
        viewController.view.addGestureRecognizer(swipe)
        onDispose {
            swipe.enabled = false
            swipe.removeTarget(handler, action = null)
            swipe.delegate = null
            viewController.view.removeGestureRecognizer(swipe)
        }
    }
}

@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
private class EdgeSwipeHandler(
    private val viewController: UIViewController,
    private val fromRight: Boolean,
    private val onBack: () -> Unit,
) : NSObject(), UIGestureRecognizerDelegateProtocol {

    @ObjCAction
    fun onSwipe(recognizer: UIScreenEdgePanGestureRecognizer) {
        if (recognizer.state != UIGestureRecognizerStateEnded) return
        val moved = recognizer.translationInView(viewController.view).useContents { x }
        if ((if (fromRight) -moved else moved) >= MIN_SWIPE_POINTS) onBack()
    }

    /**
     * The navigation controller's swipe waits for this one. It is asked anew for every touch, so nothing of it is left
     * once this recognizer is gone. `requireGestureRecognizerToFail` would tie the navigation controller's recognizer,
     * which all pages share, for good.
     */
    override fun gestureRecognizer(
        gestureRecognizer: UIGestureRecognizer,
        shouldBeRequiredToFailByGestureRecognizer: UIGestureRecognizer,
    ): Boolean =
        shouldBeRequiredToFailByGestureRecognizer ==
            viewController.navigationController?.interactivePopGestureRecognizer
}

/** A shorter swipe is taken back, as with the system's. */
private const val MIN_SWIPE_POINTS = 60.0

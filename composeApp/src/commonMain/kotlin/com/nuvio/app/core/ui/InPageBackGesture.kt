package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable

/**
 * Back for something that covers a page without being a page itself: while [enabled], the swipe from the screen's edge
 * (on Android the back gesture) calls [onBack] instead of leaving the page.
 */
@Composable
internal expect fun InPageBackGesture(enabled: Boolean, onBack: () -> Unit)

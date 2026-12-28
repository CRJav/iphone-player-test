package com.nuvio.app.core.ui

import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

internal actual fun prefersReducedMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()

package com.nuvio.app.core.ui

import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityIsVoiceOverRunning

internal actual fun prefersReducedMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()

internal actual fun isVoiceOverRunning(): Boolean = UIAccessibilityIsVoiceOverRunning()

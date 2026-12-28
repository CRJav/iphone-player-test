package com.nuvio.app.core.ui

/** The phone's Reduce Motion setting, as it is now. Android: false, its own setting already shortens Compose's animations. */
internal expect fun prefersReducedMotion(): Boolean

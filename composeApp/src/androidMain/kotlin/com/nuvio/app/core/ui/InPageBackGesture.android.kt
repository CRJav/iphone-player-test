package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable

@Composable
internal actual fun InPageBackGesture(enabled: Boolean, onBack: () -> Unit) =
    PlatformBackHandler(enabled = enabled, onBack = onBack)

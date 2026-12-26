package com.nuvio.app.features.updater

import androidx.compose.runtime.Composable

// JavsiosApp has no updater: the original's offers its author's build. A new build is installed by hand.
@Composable
internal actual fun rememberSideloadUpdateAction(): (() -> Unit)? = null

@Composable
internal actual fun SideloadUpdateBannerHost(
    onUpdateClick: () -> Unit,
    onVisibilityChanged: (Boolean) -> Unit,
) = Unit

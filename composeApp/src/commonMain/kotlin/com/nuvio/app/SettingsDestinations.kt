package com.nuvio.app

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.features.collection.CollectionEditorPage
import com.nuvio.app.features.collection.CollectionEditorScreen
import com.nuvio.app.features.collection.CollectionManagementScreen
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.FolderDetailRepository
import com.nuvio.app.features.collection.FolderDetailScreen
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.search.SearchScreen
import com.nuvio.app.features.servicepages.LocalSavesToMyList
import com.nuvio.app.features.servicepages.ServicePageScreen
import com.nuvio.app.features.servicepages.StreamingService
import com.nuvio.app.features.settings.SettingsScreen
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.CollectionEditorPageRoute
import com.nuvio.app.navigation.CollectionEditorRoute
import com.nuvio.app.navigation.CollectionsRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PartyRoute
import com.nuvio.app.navigation.SearchRoute
import com.nuvio.app.navigation.SettingsPageRoute
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.party_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsDestination(
    route: AppRoute,
    navController: NuvioNavigator,
    content: @Composable (onBack: () -> Unit) -> Unit,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    content(onBack)
}

@Composable
internal fun SettingsRootDestination(
    route: SettingsPageRoute,
    navController: NuvioNavigator,
    useNativeNavigation: Boolean,
    collectionsTitle: String,
    onCheckForUpdates: (() -> Unit)?,
    onTestUpdateBanner: (() -> Unit)?,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    val watchPartyTitle = stringResource(Res.string.party_title)
    SettingsScreen(
        modifier = Modifier.fillMaxSize(),
        initialPageName = route.pageName,
        initialSettingTitle = route.settingTitle,
        rootActionsEnabled = false,
        onNavigatePage = { pageName, title, settingTitle ->
            navController.navigate(SettingsPageRoute(pageName, title, settingTitle))
        },
        onExternalBack = onBack,
        showInternalHeader = !useNativeNavigation,
        onCollectionsClick = {
            navController.navigate(CollectionsRoute(collectionsTitle))
        },
        onWatchPartyClick = {
            navController.navigate(PartyRoute(title = watchPartyTitle))
        },
        onCheckForUpdatesClick = onCheckForUpdates,
        onTestUpdateBannerClick = onTestUpdateBanner,
    )
}

@Composable
internal fun CollectionsDestination(
    route: CollectionsRoute,
    navController: NuvioNavigator,
    newCollectionTitle: String,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    CollectionManagementScreen(
        onBack = onBack,
        onNavigateToEditor = { collectionId ->
            val editorTitle = collectionId
                ?.let { id ->
                    CollectionRepository.collections.value.firstOrNull { it.id == id }?.title
                }
                .orEmpty()
            navController.navigate(
                CollectionEditorRoute(
                    collectionId = collectionId,
                    title = editorTitle.ifBlank { newCollectionTitle },
                ),
            )
        },
    )
}

@Composable
internal fun CollectionEditorDestination(
    route: CollectionEditorRoute,
    navController: NuvioNavigator,
    useNativeNavigation: Boolean,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    CollectionEditorScreen(
        collectionId = route.collectionId,
        onBack = onBack,
        initialPage = if (useNativeNavigation) CollectionEditorPage.Root else null,
        onNavigateToPage = if (useNativeNavigation) {
            { page, title ->
                navController.navigate(
                    CollectionEditorPageRoute(
                        collectionId = route.collectionId,
                        pageName = page.name,
                        title = title,
                    ),
                )
            }
        } else {
            null
        },
    )
}

@Composable
internal fun CollectionEditorPageDestination(
    route: CollectionEditorPageRoute,
    navController: NuvioNavigator,
) {
    val page = remember(route.pageName) {
        runCatching { CollectionEditorPage.valueOf(route.pageName) }.getOrNull()
    }
    val onBack = rememberGuardedPopBackStack(navController, route)
    if (page == null || page == CollectionEditorPage.Root) {
        LaunchedEffect(route) { onBack() }
        return
    }
    CollectionEditorScreen(
        collectionId = route.collectionId,
        initialPage = page,
        initializeRepository = false,
        onBack = onBack,
        onNavigateToPage = { nextPage, title ->
            navController.navigate(
                CollectionEditorPageRoute(
                    collectionId = route.collectionId,
                    pageName = nextPage.name,
                    title = title,
                ),
            )
        },
    )
}

/** A folder, or the own page of the streaming service it stands for. [covered]: a menu or dialog lies over the page. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FolderDestination(
    route: FolderDetailRoute,
    navController: NuvioNavigator,
    onCatalogClick: (HomeCatalogSection) -> Unit,
    onPosterLongClick: (PosterActionTarget) -> Unit,
    covered: Boolean,
    onPlay: ContentPlayAction,
    onPlayManually: ContentPlayAction,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onDownloadEpisode: ContentPlayAction?,
    onPlayFromBeginning: ContentPlayAction?,
) {
    val onBack = rememberGuardedPopBackStack(navController, route)
    val service = remember(route.servicePage) {
        StreamingService.entries.firstOrNull { it.name == route.servicePage }
    }
    if (service != null) {
        CompositionLocalProvider(LocalSavesToMyList provides true) {
            ServicePageScreen(
                service = service,
                covered = covered,
                onBack = onBack,
                onLongClick = { onPosterLongClick(PosterActionTarget(preview = it, fromServicePage = true)) },
                onSearch = { name -> navController.navigate(SearchRoute(query = name)) { launchSingleTop = true } },
                titlePage = { titleRoute, closeTitle, top ->
                    TitlePage(
                        route = titleRoute,
                        navController = navController,
                        onBack = closeTitle,
                        onPlay = onPlay,
                        onPlayManually = onPlayManually,
                        sharedTransitionScope = sharedTransitionScope,
                        animatedVisibilityScope = animatedVisibilityScope,
                        onDownloadEpisode = onDownloadEpisode,
                        onPlayFromBeginning = onPlayFromBeginning,
                        top = top,
                    )
                },
            )
        }
        return
    }
    LaunchedEffect(route.collectionId, route.folderId) {
        FolderDetailRepository.initialize(route.collectionId, route.folderId)
    }
    FolderDetailScreen(
        onBack = onBack,
        onCatalogClick = onCatalogClick,
        onPosterClick = rememberOpenMeta(navController),
        onPosterLongClick = { meta -> onPosterLongClick(PosterActionTarget(preview = meta)) },
    )
}

/**
 * The app's search over the page that asked for [SearchRoute.query]. Its own tab keeps what was typed there. On iOS this page
 * stays composed while another one covers it, and is not active then.
 */
@Composable
internal fun SearchDestination(
    route: SearchRoute,
    navController: NuvioNavigator,
    onPosterLongClick: (PosterActionTarget) -> Unit,
) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    CompositionLocalProvider(LocalScreenActive provides lifecycleState.isAtLeast(Lifecycle.State.STARTED)) {
        SearchScreen(
            modifier = Modifier.fillMaxSize(),
            onPosterClick = rememberOpenMeta(navController),
            onPosterLongClick = { meta -> onPosterLongClick(PosterActionTarget(preview = meta)) },
            initialQuery = route.query,
            onBack = rememberGuardedPopBackStack(navController, route),
        )
    }
}

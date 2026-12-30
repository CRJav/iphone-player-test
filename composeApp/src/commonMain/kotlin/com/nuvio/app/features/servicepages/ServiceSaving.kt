package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.accounthistory.AccountHistory
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.PendingTrackingMembershipRemoval
import com.nuvio.app.features.library.TrackingMembershipRemovalConfirmationHost
import com.nuvio.app.features.library.toLibraryItem
import com.nuvio.app.features.library.toggleLibraryWithFeedback
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.resolvedMetaId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.hero_add_to_library
import nuvio.composeapp.generated.resources.hero_remove_from_library
import nuvio.composeapp.generated.resources.service_my_list_add
import nuvio.composeapp.generated.resources.service_my_list_remove
import nuvio.composeapp.generated.resources.tracking_lists_update_failed
import org.jetbrains.compose.resources.stringResource

/** True on a service page and on a title opened in it: saving is called like the row "My list" there. */
internal val LocalSavesToMyList = staticCompositionLocalOf { false }

/** What a press on the button or menu item that saves a title would do. */
@Composable
internal fun saveActionText(isSaved: Boolean, toMyList: Boolean = LocalSavesToMyList.current): String = stringResource(
    when {
        toMyList -> if (isSaved) Res.string.service_my_list_remove else Res.string.service_my_list_add
        isSaved -> Res.string.hero_remove_from_library
        else -> Res.string.hero_add_to_library
    },
)

/**
 * Saves and removes a title right on the page, as the menu of a held poster does it. A new title is saved with the id
 * its title page has, so that both show the same; one that the menu has saved with the row's own id is found as well.
 */
@Stable
internal class ServiceSaving(private val scope: CoroutineScope, private val failureMessage: String) {
    /** Removing it from a tracking list needs a yes first. */
    var pendingRemoval by mutableStateOf<PendingTrackingMembershipRemoval?>(null)

    private var isBusy = false

    fun toggle(title: MetaPreview) {
        if (isBusy) return
        isBusy = true
        scope.launch {
            try {
                val id = if (LibraryRepository.isSaved(title.id, title.type)) title.id else resolvedMetaId(title)
                val item = title.copy(id = id).toLibraryItem(savedAtEpochMs = 0L)
                toggleLibraryWithFeedback(
                    // The account gets the title's own picture, not that of the viewer's poster service.
                    item = if (AccountHistory.isOn(ProfileRepository.activeProfileId)) {
                        item.copy(rawPosterUrl = title.rawPosterUrl)
                    } else {
                        item
                    },
                    failureMessage = failureMessage,
                    toMyList = true,
                    onRemovalConfirmation = { pendingRemoval = it },
                )
            } finally {
                isBusy = false
            }
        }
    }
}

/** Belongs to the page, not to a row of it: what was begun goes on when the button scrolls away. */
@Composable
internal fun rememberServiceSaving(): ServiceSaving {
    val scope = rememberCoroutineScope()
    val failureMessage = stringResource(Res.string.tracking_lists_update_failed)
    val saving = remember(scope, failureMessage) { ServiceSaving(scope, failureMessage) }
    TrackingMembershipRemovalConfirmationHost(
        pending = saving.pendingRemoval,
        onPendingChange = { saving.pendingRemoval = it },
    )
    return saving
}

/** Whether [title] is in the library. The id of its title page is looked up once it has stood for a moment. */
@Composable
internal fun isServiceTitleSaved(title: MetaPreview): Boolean {
    var titlePageId by remember(title.id, title.type) { mutableStateOf<String?>(null) }
    LaunchedEffect(title.id, title.type) {
        delay(LOOK_UP_AFTER_MILLIS)
        titlePageId = resolvedMetaId(title)
    }
    val library by remember {
        LibraryRepository.ensureLoaded()
        LibraryRepository.uiState
    }.collectAsStateWithLifecycle()
    return remember(library.items, library.sections, library.sourceMode, title.id, title.type, titlePageId) {
        listOfNotNull(title.id, titlePageId).any { LibraryRepository.isSaved(it, title.type) }
    }
}

private const val LOOK_UP_AFTER_MILLIS = 250L

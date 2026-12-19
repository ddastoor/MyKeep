package com.example.power

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.ui.MyKeepViewModel
import com.example.ui.NavSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext

/**
 * Work the power features do while the app is open: the trash heads-up and auto-empty, the
 * quick-add notification, the Gmail label import, the screenshot inbox, and refreshing live
 * read-only links after edits.
 */
@OptIn(FlowPreview::class)
@Composable
fun PowerBackgroundEffects(viewModel: MyKeepViewModel, onOpenOrganise: (tab: String) -> Unit, onOpenTrash: () -> Unit) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        val prefs = PowerPrefs.get(context)
        // Trash: warn a day ahead, delete only after the warning.
        runCatching { TrashAutoEmpty.run(context, viewModel.repository) }.onSuccess { r ->
            if (r.deleted.isNotEmpty()) {
                viewModel.preferencesRepository.addSyncTombstones(r.deleted)
                viewModel.emitMessage("Emptied ${r.deleted.size} old note${if (r.deleted.size == 1) "" else "s"} from Trash")
            } else if (r.warned > 0) {
                viewModel.emitMessage("${r.warned} note${if (r.warned == 1) "" else "s"} in Trash will be deleted tomorrow", "Open Trash", onOpenTrash)
            }
        }
        QuickAddNotification.show(context)
        // Screenshot inbox.
        if (prefs.screenshotInbox.value) {
            val shots = withContext(Dispatchers.IO) { ScreenshotInbox.newShots(context, prefs.screenshotsSeenUntil()) }
            if (shots.isNotEmpty()) {
                delay(1500)
                viewModel.emitMessage("${shots.size} new screenshot${if (shots.size == 1) "" else "s"} to save as notes", "Review") { onOpenOrganise("capture") }
            }
        }
        // Gmail label: once the user has imported once, check quietly on every start.
        if (prefs.gmailLastImport() > 0) {
            val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.GMAIL_READONLY))
            if (auth is GoogleAuthResult.Token) {
                runCatching { GmailLabelSync.run(context, auth.accessToken, prefs.gmailLabel.value) }.onSuccess { o ->
                    if (o.imported > 0) viewModel.emitMessage("Imported ${o.imported} email${if (o.imported == 1) "" else "s"} labelled \"${prefs.gmailLabel.value}\"")
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        viewModel.repository.allNotesFlow.debounce(4_000).collect { notes ->
            runCatching { ReadOnlyLinks.refreshChanged(context, notes) }
            val quick = PowerPrefs.get(context).quickAddNoteId.value
            if (quick != null && notes.any { it.note.id == quick }) QuickAddNotification.show(context)
        }
    }
}

/** Opens the Trash section of the home screen. */
fun MyKeepViewModel.openTrash() = setSection(NavSection.TRASH)

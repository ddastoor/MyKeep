package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.preferences.UserPreferences
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.ManualSyncOutcome
import com.example.data.remote.runManualDriveSync
import com.example.domain.AutoSync
import com.example.ui.HomeFilterState
import com.example.ui.HomeUiState
import com.example.ui.NavSection
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Exhaustive tests for v1.70.0 full-screen pull-to-sync and direct top-right sync parity:
 * 1) runManualDriveSync handles signed-in valid token, silent expired-token restore, HTTP 401 single retry,
 *    interactive sign-in fallback, signed-out prompt, and offline state.
 * 2) Swiping down on Home's top bar (search bar + filter chips) triggers Google Drive sync instead of Quick Switcher.
 * 3) Top-right cloud sync button supports direct tap sync, long-press to open Sync settings, and spinning state
 *    with 0 LayoutLint violations at 320dp @ 200% font scale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class V170PullToSyncTest {

    @get:Rule
    val composeRule = createComposeRule()

    // ---------------- Unit tests for runManualDriveSync ----------------

    @Test
    fun `runManualDriveSync syncs immediately when signed in with active token`() = runBlocking {
        var restoreCalls = 0
        var syncCalls = 0
        val outcome = runManualDriveSync(
            online = true,
            signedInEmail = "dd@example.com",
            hasActiveSession = { true },
            restoreSession = { restoreCalls++; "tok" },
            syncOnce = {
                syncCalls++
                DriveSyncStatus.Synced(syncedAtMillis = 1_000L, uploadedNotes = 12, downloadedNotes = 3, remoteFileId = "f1")
            },
        )
        assertEquals(0, restoreCalls)
        assertEquals(1, syncCalls)
        assertEquals(ManualSyncOutcome.Synced(12, 3), outcome)
    }

    @Test
    fun `runManualDriveSync silently restores expired token when signed in and then syncs`() = runBlocking {
        var active = false
        var restoredCleared = false
        var syncCalls = 0
        val outcome = runManualDriveSync(
            online = true,
            signedInEmail = "dd@example.com",
            hasActiveSession = { active },
            restoreSession = { email ->
                assertEquals("dd@example.com", email)
                active = true
                "fresh-token"
            },
            syncOnce = {
                syncCalls++
                assertTrue(active)
                DriveSyncStatus.Synced(syncedAtMillis = 2_000L, uploadedNotes = 7, downloadedNotes = 1, remoteFileId = "f2")
            },
            onSessionRestored = { restoredCleared = true },
        )
        assertTrue(restoredCleared)
        assertEquals(1, syncCalls)
        assertEquals(ManualSyncOutcome.Synced(7, 1), outcome)
    }

    @Test
    fun `runManualDriveSync retries once when HTTP 401 expires cached token mid-sync`() = runBlocking {
        var active = true
        var restoreCalls = 0
        var syncCalls = 0
        val outcome = runManualDriveSync(
            online = true,
            signedInEmail = "dd@example.com",
            hasActiveSession = { active },
            restoreSession = {
                restoreCalls++
                active = true
                "refreshed-token"
            },
            syncOnce = {
                syncCalls++
                if (syncCalls == 1) {
                    active = false // Mirrors GoogleDriveSyncManager clearing cachedAccessToken on HTTP 401
                    DriveSyncStatus.Error("Google Drive session expired. Please reconnect your Google account.")
                } else {
                    DriveSyncStatus.Synced(syncedAtMillis = 3_000L, uploadedNotes = 9, downloadedNotes = 2, remoteFileId = "f3")
                }
            },
        )
        assertEquals(1, restoreCalls)
        assertEquals(2, syncCalls)
        assertEquals(ManualSyncOutcome.Synced(9, 2), outcome)
    }

    @Test
    fun `runManualDriveSync marks needsSignIn when silent token restore fails`() = runBlocking {
        var needsSignInMarked = false
        var syncCalls = 0
        val outcome = runManualDriveSync(
            online = true,
            signedInEmail = "dd@example.com",
            hasActiveSession = { false },
            restoreSession = { null },
            syncOnce = { syncCalls++; DriveSyncStatus.Disconnected },
            onNeedsSignIn = { needsSignInMarked = true },
        )
        assertTrue(needsSignInMarked)
        assertEquals(0, syncCalls)
        assertEquals(ManualSyncOutcome.NeedsSignIn, outcome)
    }

    @Test
    fun `runManualDriveSync handles signed-out and offline cleanly without calling restore or network`() = runBlocking {
        var calls = 0
        val signedOut = runManualDriveSync(
            online = true,
            signedInEmail = null,
            hasActiveSession = { false },
            restoreSession = { calls++; null },
            syncOnce = { calls++; DriveSyncStatus.Disconnected },
        )
        assertEquals(ManualSyncOutcome.SignedOut, signedOut)
        assertEquals(0, calls)

        val offline = runManualDriveSync(
            online = false,
            signedInEmail = "dd@example.com",
            hasActiveSession = { true },
            restoreSession = { calls++; "tok" },
            syncOnce = { calls++; DriveSyncStatus.Disconnected },
        )
        assertEquals(ManualSyncOutcome.Offline, offline)
        assertEquals(0, calls)
    }

    // ---------------- Compose UI & 320dp @ 200% font LayoutLint tests ----------------

    @Test
    fun `swiping down on Home top bar triggers pull-to-sync instead of Quick Switcher and top-right sync supports tap and long-press`() {
        var pullSyncCount = 0
        var switcherCount = 0
        var directSyncTapCount = 0
        var openSettingsCount = 0
        val sampleNotes = listOf(
            NoteWithDetails(note = NoteEntity(id = "n1", title = "Office chairs", body = "Furniture In")),
            NoteWithDetails(note = NoteEntity(id = "n2", title = "Ddtest", body = "This is a test")),
        )
        val state = HomeUiState(
            filter = HomeFilterState(section = NavSection.NOTES),
            otherNotes = sampleNotes,
            preferences = UserPreferences(driveAccountEmail = "dd@example.com", isGridLayout = true),
            driveSyncStatus = DriveSyncStatus.Synced(1000L, 2, 0, "f1"),
            syncOverview = AutoSync.overview(connected = true, syncing = false, online = true, pending = 0, failed = false),
        )

        composeRule.setContent {
            MyKeepTheme(darkTheme = false) {
                HomeScreen(
                    uiState = state,
                    showMenuButton = true,
                    onOpenDrawer = {},
                    onSearchChange = {},
                    onToggleLayout = {},
                    onSelectTypeFilter = {},
                    onSelectColorFilter = {},
                    onClearTagFilter = {},
                    onToggleIncludeSubTags = {},
                    onNoteClick = {},
                    onNoteLongPress = {},
                    onCreateTextNote = {},
                    onCreateChecklistNote = {},
                    onCreateDrawingNote = {},
                    onCreateVoiceNote = {},
                    onOpenDriveSync = { directSyncTapCount++ },
                    onOpenDriveSyncSettings = { openSettingsCount++ },
                    onOpenTakeoutImport = {},
                    onClearSelection = {},
                    onBulkPin = {},
                    onBulkColor = {},
                    onBulkTag = {},
                    onBulkArchive = {},
                    onBulkDuplicate = {},
                    onBulkTrash = {},
                    onEmptyTrash = {},
                    onRestoreNote = {},
                    onDeletePermanently = {},
                    onOpenSwitcher = { switcherCount++ },
                    onPullToSync = { pullSyncCount++ },
                )
            }
        }

        // Swipe down on the top bar (search bar + filter chips) triggers sync and NEVER opens Quick Switcher!
        composeRule.onNodeWithTag("home_top_bar").performTouchInput { swipeDown(startY = top, endY = top + 360f) }
        composeRule.waitForIdle()
        assertEquals(1, pullSyncCount)
        assertEquals(0, switcherCount)

        // Tap top-right sync icon -> direct sync callback; long-press -> open Sync settings!
        composeRule.onNodeWithTag("home_sync_status_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, directSyncTapCount)
        assertEquals(0, openSettingsCount)

        composeRule.onNodeWithTag("home_sync_status_button").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(1, openSettingsCount)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp-xhdpi")
    fun `HomeScreen while manual sync is active passes LayoutLint at 320dp 200 percent font`() {
        RuntimeEnvironment.setFontScale(2f)
        val sampleNotes = listOf(
            NoteWithDetails(note = NoteEntity(id = "n1", title = "Office chairs", body = "Furniture In")),
            NoteWithDetails(note = NoteEntity(id = "n2", title = "Ddtest", body = "This is a test")),
        )
        val state = HomeUiState(
            filter = HomeFilterState(section = NavSection.NOTES),
            otherNotes = sampleNotes,
            preferences = UserPreferences(driveAccountEmail = "dd@example.com", isGridLayout = true),
            driveSyncStatus = DriveSyncStatus.Syncing,
            isManualSyncing = true,
            syncOverview = AutoSync.overview(connected = true, syncing = true, online = true, pending = 0, failed = false),
        )

        composeRule.setContent {
            MyKeepTheme(darkTheme = true) {
                HomeScreen(
                    uiState = state,
                    showMenuButton = true,
                    onOpenDrawer = {},
                    onSearchChange = {},
                    onToggleLayout = {},
                    onSelectTypeFilter = {},
                    onSelectColorFilter = {},
                    onClearTagFilter = {},
                    onToggleIncludeSubTags = {},
                    onNoteClick = {},
                    onNoteLongPress = {},
                    onCreateTextNote = {},
                    onCreateChecklistNote = {},
                    onCreateDrawingNote = {},
                    onCreateVoiceNote = {},
                    onOpenDriveSync = {},
                    onOpenTakeoutImport = {},
                    onClearSelection = {},
                    onBulkPin = {},
                    onBulkColor = {},
                    onBulkTag = {},
                    onBulkArchive = {},
                    onBulkDuplicate = {},
                    onBulkTrash = {},
                    onEmptyTrash = {},
                    onRestoreNote = {},
                    onDeletePermanently = {},
                    onPullToSync = {},
                )
            }
        }

        composeRule.onNodeWithTag("home_pull_refresh").assertIsDisplayed()
        composeRule.onNodeWithTag("home_sync_status_button").assertIsDisplayed()
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Expected zero LayoutLint violations, got: $violations", violations.isEmpty())
    }
}

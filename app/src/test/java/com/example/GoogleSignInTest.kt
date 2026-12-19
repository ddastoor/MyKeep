package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.GoogleDriveApi
import com.example.data.remote.GoogleDriveSyncManager
import com.example.ui.screens.SignInScreen
import com.example.ui.theme.MyKeepTheme
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class GoogleSignInTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `first launch asks to sign in until the user signs in or skips`() = runBlocking {
        val dir = Files.createTempDirectory("signin").toFile()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val prefs = UserPreferencesRepository(
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "p.preferences_pb") })
            )
            assertTrue(prefs.preferencesFlow.first().needsSignInPrompt)

            prefs.setSignInPromptDone()
            assertFalse(prefs.preferencesFlow.first().needsSignInPrompt)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `people who connected Drive before this update are not asked again`() {
        val upgraded = UserPreferences(driveAccountEmail = "Google Drive AppData Connected")
        assertFalse(upgraded.needsSignInPrompt)
        // The old placeholder isn't an account, so nothing claims to be signed in.
        assertNull(upgraded.signedInEmail)

        assertEquals("dd@example.com", UserPreferences(driveAccountEmail = "dd@example.com").signedInEmail)
    }

    @Test
    fun `sign in always shows Google's account picker, reconnect reuses the chosen account`() {
        val pick = GoogleDriveSyncManager.buildAuthorizationRequest(accountEmail = null, chooseAccount = true)
        assertNull(pick.account)
        assertEquals(AuthorizationRequest.Prompt.SELECT_ACCOUNT, pick.prompt)
        assertTrue(pick.requestedScopes.any { it.scopeUri == GoogleDriveApi.DRIVE_APPDATA_SCOPE })

        val reconnect = GoogleDriveSyncManager.buildAuthorizationRequest(accountEmail = "dd@example.com", chooseAccount = false)
        assertEquals("dd@example.com", reconnect.account?.name)
    }

    @Test
    fun `sign in screen offers Google sign in and a way to skip`() {
        var skipped = false
        composeRule.setContent {
            MyKeepTheme {
                SignInScreen(
                    syncStatus = DriveSyncStatus.Disconnected,
                    onSignIn = { _, _ -> },
                    onSignInResult = { _, _ -> },
                    onSkip = { skipped = true },
                )
            }
        }
        composeRule.onNodeWithTag("google_sign_in_button").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("skip_sign_in_button").performClick()
        assertTrue(skipped)
    }

    @Test
    fun `sign in screen explains when Google sign in isn't set up`() {
        composeRule.setContent {
            MyKeepTheme {
                SignInScreen(
                    syncStatus = DriveSyncStatus.SetupRequired("com.aistudio.mykeep.vqtxnb", null, "UNREGISTERED_ON_API_CONSOLE"),
                    onSignIn = { _, _ -> },
                    onSignInResult = { _, _ -> },
                    onSkip = {},
                )
            }
        }
        composeRule.onNodeWithTag("sign_in_error").assertIsDisplayed()
    }
}

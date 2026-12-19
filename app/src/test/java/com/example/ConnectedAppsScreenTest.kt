package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.connect.ConnectedAppsScreen
import com.example.data.local.MyKeepDatabase
import com.example.data.repository.NotesRepository
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class ConnectedAppsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: MyKeepDatabase
    private lateinit var repository: NotesRepository

    @Before
    fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = NotesRepository(db.dao())
    }

    @After
    fun teardown() {
        composeRule.waitForIdle()
        runCatching { db.close() }
    }

    @Test
    fun `connected apps screen shows every integration and turning on automation reveals the token and examples`() {
        composeRule.setContent {
            ConnectedAppsScreen(repository = repository, onBack = {}, onShowMessage = {})
        }
        composeRule.onNodeWithTag("connect_places_card").assertIsDisplayed()
        composeRule.onNodeWithTag("connect_markdown_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("connect_wear_card").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("automation_enable_switch").performScrollTo().performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Your token").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag("automation_copy_tasker").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("automation_copy_ha").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("places_add_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("add_place_name").assertIsDisplayed()
        composeRule.onNodeWithText("Pharmacy").assertIsDisplayed()
    }
}

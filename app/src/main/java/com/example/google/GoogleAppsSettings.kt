package com.example.google

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.googleAppsDataStore: DataStore<Preferences> by preferencesDataStore(name = "mykeep_google_apps")

/** Settings for the Google app integrations (Tasks, Calendar, Docs, Gmail, Contacts). */
data class GoogleAppsState(
    val tasksSyncEnabled: Boolean = false,
    val tasksListId: String? = null,
    val tasksInboxNoteId: String? = null,
    val tasksLastSyncAt: Long = 0L,
    val tasksLastSummary: String = "",
    /** Remind 5 minutes before events that have a note attached. */
    val eventRemindersEnabled: Boolean = true,
    /** Look up the Gmail thread a shared email snippet came from (needs Gmail access). */
    val gmailThreadLookup: Boolean = false,
)

class GoogleAppsSettings(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.googleAppsDataStore)

    private object Keys {
        val TASKS_ENABLED = booleanPreferencesKey("tasks_sync_enabled")
        val TASKS_LIST_ID = stringPreferencesKey("tasks_list_id")
        val TASKS_INBOX = stringPreferencesKey("tasks_inbox_note_id")
        val TASKS_LAST_AT = longPreferencesKey("tasks_last_sync_at")
        val TASKS_LAST_SUMMARY = stringPreferencesKey("tasks_last_summary")
        val EVENT_REMINDERS = booleanPreferencesKey("event_reminders_enabled")
        val GMAIL_LOOKUP = booleanPreferencesKey("gmail_thread_lookup")
    }

    val state: Flow<GoogleAppsState> = dataStore.data.map { p ->
        GoogleAppsState(
            tasksSyncEnabled = p[Keys.TASKS_ENABLED] ?: false,
            tasksListId = p[Keys.TASKS_LIST_ID],
            tasksInboxNoteId = p[Keys.TASKS_INBOX],
            tasksLastSyncAt = p[Keys.TASKS_LAST_AT] ?: 0L,
            tasksLastSummary = p[Keys.TASKS_LAST_SUMMARY].orEmpty(),
            eventRemindersEnabled = p[Keys.EVENT_REMINDERS] ?: true,
            gmailThreadLookup = p[Keys.GMAIL_LOOKUP] ?: false,
        )
    }

    suspend fun current(): GoogleAppsState = state.first()

    suspend fun setTasksSyncEnabled(enabled: Boolean) = dataStore.edit { it[Keys.TASKS_ENABLED] = enabled }

    suspend fun setTasksListId(id: String?) =
        dataStore.edit { if (id == null) it.remove(Keys.TASKS_LIST_ID) else it[Keys.TASKS_LIST_ID] = id }

    suspend fun setTasksInboxNoteId(id: String?) =
        dataStore.edit { if (id == null) it.remove(Keys.TASKS_INBOX) else it[Keys.TASKS_INBOX] = id }

    suspend fun recordTasksSync(at: Long, summary: String) = dataStore.edit {
        it[Keys.TASKS_LAST_AT] = at
        it[Keys.TASKS_LAST_SUMMARY] = summary
    }

    suspend fun setEventRemindersEnabled(enabled: Boolean) = dataStore.edit { it[Keys.EVENT_REMINDERS] = enabled }

    suspend fun setGmailThreadLookup(enabled: Boolean) = dataStore.edit { it[Keys.GMAIL_LOOKUP] = enabled }
}

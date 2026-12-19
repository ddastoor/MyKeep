package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.Insights
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.insightDataStore: DataStore<Preferences> by preferencesDataStore(name = "mykeep_insight_prefs")

/** Device settings for the knowledge and privacy features (the web keeps the same in IndexedDB "insightPrefs"). */
data class InsightSettings(
    val recentSearches: List<String> = emptyList(),
    val dashboardCards: List<Insights.DashboardCard> = Insights.DashboardCard.entries.toList(),
    /** Open (and create) today's journal entry when the app starts. */
    val autoJournal: Boolean = false,
    /** Ask for the fingerprint, face or screen lock whenever MyKeep opens. */
    val appLock: Boolean = false,
    /** Relock after this many minutes in the background. */
    val appLockMinutes: Int = 5,
    val customOrder: Boolean = false,
    /** When the newest clip from another device was last shown, so the banner shows each clip once. */
    val lastClipSeen: Long = 0L,
)

class InsightPrefs(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.insightDataStore)

    private object Keys {
        val RECENT = stringPreferencesKey("recent_searches")
        val CARDS = stringPreferencesKey("dashboard_cards")
        val AUTO_JOURNAL = booleanPreferencesKey("auto_journal")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val APP_LOCK_MINUTES = intPreferencesKey("app_lock_minutes")
        val CUSTOM_ORDER = booleanPreferencesKey("custom_order")
        val LAST_CLIP = longPreferencesKey("last_clip_seen")
    }

    val settings: Flow<InsightSettings> = dataStore.data.map { p ->
        InsightSettings(
            recentSearches = p[Keys.RECENT]?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
            dashboardCards = Insights.normalizeDashboard(p[Keys.CARDS]),
            autoJournal = p[Keys.AUTO_JOURNAL] ?: false,
            appLock = p[Keys.APP_LOCK] ?: false,
            appLockMinutes = p[Keys.APP_LOCK_MINUTES] ?: 5,
            customOrder = p[Keys.CUSTOM_ORDER] ?: false,
            lastClipSeen = p[Keys.LAST_CLIP] ?: 0L,
        )
    }

    suspend fun rememberSearch(query: String) = dataStore.edit { p ->
        val current = p[Keys.RECENT]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        p[Keys.RECENT] = Insights.pushRecentSearch(current, query.replace('\n', ' ')).joinToString("\n")
    }

    suspend fun clearRecentSearches() = dataStore.edit { it.remove(Keys.RECENT) }
    suspend fun setDashboardCards(cards: List<Insights.DashboardCard>) = dataStore.edit { p -> p[Keys.CARDS] = cards.joinToString(",") { it.name } }
    suspend fun setAutoJournal(on: Boolean) = dataStore.edit { it[Keys.AUTO_JOURNAL] = on }
    suspend fun setAppLock(on: Boolean) = dataStore.edit { it[Keys.APP_LOCK] = on }
    suspend fun setAppLockMinutes(minutes: Int) = dataStore.edit { it[Keys.APP_LOCK_MINUTES] = minutes }
    suspend fun setCustomOrder(on: Boolean) = dataStore.edit { it[Keys.CUSTOM_ORDER] = on }
    suspend fun setLastClipSeen(at: Long) = dataStore.edit { it[Keys.LAST_CLIP] = at }
}

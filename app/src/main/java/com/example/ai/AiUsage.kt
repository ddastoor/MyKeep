package com.example.ai

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The AI usage meter: requests sent to the AI provider today, against a daily limit the person
 * sets (for example their free tier's), with an optional cap that stops further requests for the
 * day. Counted per device, like the web app (web/src/ai/usage.ts). Every request sent counts,
 * retries included, because providers count those against the quota too.
 */
object AiUsage {
    data class Settings(val dailyLimit: Int = 0, val capAtLimit: Boolean = false)
    data class Day(val day: String, val count: Int)
    data class State(val today: Day, val settings: Settings) {
        val label: String get() = label(today, settings)
        val full: Boolean get() = settings.dailyLimit > 0 && today.count >= settings.dailyLimit
    }

    private const val PREFS = "mykeep_ai_usage"
    private const val K_DAY = "day"
    private const val K_COUNT = "count"
    private const val K_LIMIT = "daily_limit"
    private const val K_CAP = "cap_at_limit"

    @Volatile private var prefs: SharedPreferences? = null
    // Used until attach() is called (tests, or before the app has started).
    private var memory = Day("", 0)
    private var memorySettings = Settings()
    private val _state = MutableStateFlow(State(Day(dayKey(), 0), Settings()))
    val state: StateFlow<State> = _state.asStateFlow()

    fun attach(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        publish()
    }

    /** Local date, "2026-12-20": the count starts again at local midnight. */
    fun dayKey(now: Long = System.currentTimeMillis()): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    fun rollOver(d: Day, day: String): Day = if (d.day == day) d else Day(day, 0)

    fun isCapped(d: Day, s: Settings): Boolean = s.capAtLimit && s.dailyLimit > 0 && d.count >= s.dailyLimit

    fun label(d: Day, s: Settings): String {
        fun word(n: Int) = if (n == 1) "request" else "requests"
        return if (s.dailyLimit > 0) "${d.count} of ${s.dailyLimit} ${word(s.dailyLimit)} today" else "${d.count} ${word(d.count)} today"
    }

    fun capMessage(s: Settings) =
        "You've reached your daily AI cap of ${s.dailyLimit} requests. It resets at midnight, or you can raise or turn off the cap in AI settings."

    @Synchronized
    fun settings(): Settings = prefs?.let { Settings(it.getInt(K_LIMIT, 0), it.getBoolean(K_CAP, false)) } ?: memorySettings

    @Synchronized
    fun today(now: Long = System.currentTimeMillis()): Day {
        val stored = prefs?.let { Day(it.getString(K_DAY, "") ?: "", it.getInt(K_COUNT, 0)) } ?: memory
        return rollOver(stored, dayKey(now))
    }

    @Synchronized
    fun setSettings(s: Settings) {
        val clean = Settings(s.dailyLimit.coerceIn(0, 999_999), s.capAtLimit)
        prefs?.edit()?.putInt(K_LIMIT, clean.dailyLimit)?.putBoolean(K_CAP, clean.capAtLimit)?.apply() ?: run { memorySettings = clean }
        publish()
    }

    /** Counts one request sent now. */
    @Synchronized
    fun record(now: Long = System.currentTimeMillis()) {
        val d = today(now)
        val next = Day(d.day, d.count + 1)
        prefs?.edit()?.putString(K_DAY, next.day)?.putInt(K_COUNT, next.count)?.apply() ?: run { memory = next }
        publish(now)
    }

    /** The cap message when no more requests may be sent today, else null. */
    fun capReached(now: Long = System.currentTimeMillis()): String? {
        val s = settings()
        return if (isCapped(today(now), s)) capMessage(s) else null
    }

    /** Refreshes [state], e.g. after midnight. */
    fun publish(now: Long = System.currentTimeMillis()) {
        _state.value = State(today(now), settings())
    }

    /** For tests: back to an empty in-memory meter. */
    @androidx.annotation.VisibleForTesting
    @Synchronized
    fun resetForTests() {
        prefs = null
        memory = Day("", 0)
        memorySettings = Settings()
        publish()
    }
}

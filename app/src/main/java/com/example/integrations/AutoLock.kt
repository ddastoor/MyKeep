package com.example.integrations

import com.example.data.vault.VaultSession

/**
 * Locks the vault and any open password-protected notes after [minutes] without touching the app
 * (time in the background counts). The activity reports interactions and calls [check] now and then.
 */
class AutoLock(private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    @Volatile var minutes: Int = 5
    @Volatile private var lastInteraction: Long = clock()

    fun touch() { lastInteraction = clock() }

    /** True when something was locked. */
    fun check(): Boolean {
        if (!shouldLock(minutes, clock() - lastInteraction, VaultSession.state.value.let { it.unlocked || it.noteKeys.isNotEmpty() })) return false
        VaultSession.lock()
        return true
    }

    companion object {
        fun shouldLock(minutes: Int, idleMs: Long, anythingOpen: Boolean): Boolean =
            minutes > 0 && anythingOpen && idleMs >= minutes * 60_000L
    }
}

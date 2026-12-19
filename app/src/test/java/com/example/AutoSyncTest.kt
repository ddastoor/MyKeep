package com.example

import com.example.domain.AutoSync
import org.junit.Assert.assertEquals
import org.junit.Test

/** Same cases as web/src/domain/autoSync.test.ts, so both apps sync on the same rules and say the same thing. */
class AutoSyncTest {
    @Test
    fun `waits a few seconds after an edit and pulls every two minutes`() {
        assertEquals(3_000L, AutoSync.EDIT_DELAY_MS)
        assertEquals(120_000L, AutoSync.FOREGROUND_PULL_MS)
    }

    @Test
    fun `backs off 5s, 10s, 20s up to 5 minutes`() {
        assertEquals(0L, AutoSync.retryDelayMs(0))
        assertEquals(5_000L, AutoSync.retryDelayMs(1))
        assertEquals(10_000L, AutoSync.retryDelayMs(2))
        assertEquals(20_000L, AutoSync.retryDelayMs(3))
        assertEquals(300_000L, AutoSync.retryDelayMs(7))
        assertEquals(300_000L, AutoSync.retryDelayMs(1000))
    }

    @Test
    fun `says synced, syncing, pending, offline, failed, sign in or off`() {
        fun o(connected: Boolean = true, syncing: Boolean = false, online: Boolean = true, pending: Int = 0, failed: Boolean = false, signIn: Boolean = false) =
            AutoSync.overview(connected, syncing, online, pending, failed, signIn)
        assertEquals(AutoSync.Overview(AutoSync.State.OFF, "Sync is off"), o(connected = false, pending = 3))
        assertEquals(AutoSync.Overview(AutoSync.State.SYNCED, "Synced"), o())
        assertEquals(AutoSync.Overview(AutoSync.State.SYNCING, "Syncing…"), o(syncing = true, pending = 2))
        assertEquals(AutoSync.Overview(AutoSync.State.PENDING, "1 change waiting to sync"), o(pending = 1))
        assertEquals(AutoSync.Overview(AutoSync.State.OFFLINE, "Offline: 2 changes waiting, syncs when you're back online"), o(online = false, pending = 2))
        assertEquals(AutoSync.Overview(AutoSync.State.OFFLINE, "Offline"), o(online = false))
        assertEquals(AutoSync.Overview(AutoSync.State.FAILED, "Sync failed, retrying (2 changes waiting)"), o(failed = true, pending = 2))
        assertEquals(AutoSync.Overview(AutoSync.State.SIGN_IN, "Sign in again to sync (1 change waiting)"), o(signIn = true, online = false, pending = 1))
    }
}

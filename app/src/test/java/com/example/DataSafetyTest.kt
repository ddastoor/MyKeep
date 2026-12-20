package com.example

import com.example.ai.AiUsage
import com.example.domain.BackupSchedule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar

/** The AI usage meter and the backup health check rules (same as the web app). */
class DataSafetyTest {
    @Before fun reset() = AiUsage.resetForTests()
    @After fun after() = AiUsage.resetForTests()

    private fun at(day: Int, hour: Int) = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, day, hour, 0, 0) }.timeInMillis

    @Test fun `AI usage counts per local day`() {
        AiUsage.record(at(20, 9))
        AiUsage.record(at(20, 23))
        assertEquals(2, AiUsage.today(at(20, 23)).count)
        assertEquals(0, AiUsage.today(at(21, 0)).count)
        assertEquals("2 requests today", AiUsage.label(AiUsage.today(at(20, 23)), AiUsage.Settings()))
        assertEquals("2 of 20 requests today", AiUsage.label(AiUsage.today(at(20, 23)), AiUsage.Settings(20, false)))
    }

    @Test fun `AI cap stops requests only when on`() {
        AiUsage.setSettings(AiUsage.Settings(2, false))
        AiUsage.record(at(20, 9)); AiUsage.record(at(20, 9))
        assertNull(AiUsage.capReached(at(20, 10)))
        AiUsage.setSettings(AiUsage.Settings(2, true))
        assertTrue(AiUsage.capReached(at(20, 10))!!.contains("daily AI cap of 2"))
        assertNull(AiUsage.capReached(at(21, 10)))
    }

    @Test fun `backup check is monthly and judges the restore`() {
        assertFalse(BackupSchedule.isVerifyDue(0, 0))
        assertTrue(BackupSchedule.isVerifyDue(0, 5))
        assertFalse(BackupSchedule.isVerifyDue(1000, 5, 1000 + BackupSchedule.VERIFY_EVERY_MS - 1))
        assertTrue(BackupSchedule.isVerifyDue(1000, 5, 1000 + BackupSchedule.VERIFY_EVERY_MS))
        assertTrue(BackupSchedule.verdict(BackupSchedule.Stats(12, 3, 0, false, 0), 12).ok)
        assertFalse(BackupSchedule.verdict(BackupSchedule.Stats(0, 0, 0, false, 0), 4).ok)
        assertTrue(BackupSchedule.verdict(BackupSchedule.Stats(4, 0, 2, false, 0), 4).message.contains("no vault key"))
        assertFalse(BackupSchedule.verdict(BackupSchedule.Stats(4, 0, 0, false, 0), 40).ok)
    }
}

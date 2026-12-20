package com.example.domain

import com.example.ai.AiAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveDataTest {
    @Test
    fun `finds passwords, card numbers and secret keys, same as the web`() {
        assertEquals(listOf(SensitiveData.Kind.PASSWORD), SensitiveData.detect("Wifi password: hunter22"))
        assertEquals(listOf(SensitiveData.Kind.CARD), SensitiveData.detect("Card 4111 1111 1111 1111 exp 12/29"))
        assertEquals(listOf(SensitiveData.Kind.KEY), SensitiveData.detect("key sk-abcdefghijklmnopqrstuvwx"))
        assertEquals(listOf(SensitiveData.Kind.PASSWORD, SensitiveData.Kind.CARD), SensitiveData.detect("PIN: 4821\n4111-1111-1111-1111"))
        assertEquals("a password or PIN and a card number", SensitiveData.label(listOf(SensitiveData.Kind.PASSWORD, SensitiveData.Kind.CARD)))
    }

    @Test
    fun `leaves ordinary notes alone`() {
        assertTrue(SensitiveData.detect("Buy milk, call mum at 9876543210, order 1234567890123").isEmpty())
        assertTrue(SensitiveData.detect("I forgot my password again").isEmpty())
        assertFalse(SensitiveData.looksLikeCard("0000000000000000"))
    }

    @Test
    fun `the journal question is the same all day and changes the next day`() {
        val morning = java.util.Calendar.getInstance().apply { set(2027, 0, 5, 8, 0) }.timeInMillis
        assertEquals(AiAgent.journalQuestion(morning), AiAgent.journalQuestion(morning + 12 * 3_600_000L))
        assertTrue(AiAgent.journalQuestion(morning) != AiAgent.journalQuestion(morning + 24 * 3_600_000L))
        assertTrue(AiAgent.JOURNAL_QUESTIONS.all { it.endsWith("?") })
    }
}

package com.example.domain

import android.content.Context

/**
 * Sensitive data alert (AI idea 46): spots passwords, PINs, card numbers and secret keys in an
 * unlocked note, on the device, so the note screen can offer to lock it. Nothing is sent anywhere.
 * Same rules as the web (domain/sensitive.ts).
 */
object SensitiveData {
    enum class Kind(val label: String) { PASSWORD("a password or PIN"), CARD("a card number"), KEY("a secret key") }

    private val LABELLED = Regex("""\b(password|passwd|pwd|passcode|pin|cvv|cvc|otp|wifi key|passphrase|seed phrase|recovery phrase)\b\s*[:=\-–]\s*\S{3,}""", RegexOption.IGNORE_CASE)
    private val SECRET_KEY = Regex("""\b(sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{30,}|gh[pousr]_[A-Za-z0-9]{30,}|xox[abp]-[A-Za-z0-9-]{20,})\b|-----BEGIN [A-Z ]*PRIVATE KEY-----""")
    private val CARD_CANDIDATE = Regex("""\b(?:\d[ -]?){12,18}\d\b""")

    /** True for a 13 to 19 digit number that passes the Luhn check, like a payment card. */
    fun looksLikeCard(s: String): Boolean {
        val d = s.replace(" ", "").replace("-", "")
        if (d.length !in 13..19 || d.all { it == d[0] }) return false
        var sum = 0
        d.reversed().forEachIndexed { i, c ->
            var n = c - '0'
            if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }
            sum += n
        }
        return sum % 10 == 0
    }

    /** What kinds of sensitive data the text seems to hold, in a fixed order. */
    fun detect(text: String): List<Kind> = buildList {
        if (LABELLED.containsMatchIn(text)) add(Kind.PASSWORD)
        if (CARD_CANDIDATE.findAll(text).any { looksLikeCard(it.value) }) add(Kind.CARD)
        if (SECRET_KEY.containsMatchIn(text)) add(Kind.KEY)
    }

    /** "a password or PIN and a card number" for the alert. */
    fun label(kinds: List<Kind>): String {
        val words = kinds.map { it.label }
        return if (words.size <= 1) words.joinToString("") else words.dropLast(1).joinToString(", ") + " and " + words.last()
    }

    private const val PREFS = "sensitive_alert"
    private const val DISMISSED = "dismissed"

    fun isDismissed(context: Context, noteId: String): Boolean =
        noteId in context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(DISMISSED, emptySet()).orEmpty()

    fun dismiss(context: Context, noteId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(DISMISSED, emptySet()).orEmpty().toMutableSet().apply { add(noteId) }
        prefs.edit().putStringSet(DISMISSED, set).apply()
    }
}

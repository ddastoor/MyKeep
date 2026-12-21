package com.example.ai

/**
 * Optional masking of personal details before text is sent to an AI provider. Each detail found is
 * swapped for a stand-in such as "[phone 1]"; the same value always gets the same stand-in, and the
 * real values are put back into the answer on the phone, so the provider never sees them.
 * Same rules on the web (redact.ts); keep the two in step.
 */
object AiRedact {
    enum class Kind(val id: String, val label: String) {
        EMAIL("email", "email"), PHONE("phone", "phone number"), CARD("card", "card number"), ACCOUNT("account", "account or ID number"),
        SECRET("secret", "password or code"), ADDRESS("address", "address"), NAME("name", "name"),
    }

    data class Masked(val kind: Kind, val value: String, val token: String)
    data class Result(val texts: List<String>, val items: List<Masked>)

    private const val SECRET_WORDS = "password|passcode|passwd|pwd|pin|otp|one[- ]time code|verification code|security code|cvv|cvc"
    private val STREET_WORDS = "street|st|road|rd|avenue|ave|lane|ln|drive|dr|boulevard|blvd|crescent|terrace|marg|nagar|colony|sector|apartments?|society|layout"
        .split("|").joinToString("|") { "[${it[0].uppercaseChar()}${it[0]}]${it.drop(1)}" }

    private class Rule(val kind: Kind, val re: Regex, val groups: List<Int>? = null, val test: ((String) -> Boolean)? = null)

    private fun luhn(digits: String): Boolean {
        var sum = 0
        for (i in digits.indices) {
            var d = digits[digits.length - 1 - i] - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    private val DATE_LIKE = Regex("^\\d{4}[-./]\\d{2}[-./]\\d{2}$|^\\d{2}[-./]\\d{2}[-./]\\d{4}$")

    /** The rules, in the order they run: earlier ones win where two would match the same text. */
    private fun rules(names: List<String>): List<Rule> = buildList {
        // "Password: hunter2", "PIN = 1234", "OTP 482913": the value after the word (with a ":" or
        // "is" before it, or containing a digit, so "pin it to the wall" is left alone).
        add(Rule(Kind.SECRET, Regex("\\b(?:$SECRET_WORDS)\\b\\s*(?:(?:is|[:=\\-–])\\s*([^\\s,;]{3,})|(\\S*\\d\\S*))", RegexOption.IGNORE_CASE), listOf(1, 2)))
        add(Rule(Kind.EMAIL, Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")))
        add(Rule(Kind.CARD, Regex("\\b(?:\\d[ -]?){12,18}\\d\\b")) { luhn(it.filter(Char::isDigit)) })
        add(Rule(Kind.ACCOUNT, Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,3})?\\b"))) // IBAN
        add(Rule(Kind.ACCOUNT, Regex("\\b\\d{3}-\\d{2}-\\d{4}\\b"))) // US SSN
        add(Rule(Kind.ACCOUNT, Regex("\\b[A-Z]{5}\\d{4}[A-Z]\\b"))) // Indian PAN
        // 10 to 15 digits, or 8+ after a "+": years, dates and prices stay.
        add(Rule(Kind.PHONE, Regex("(?:\\+\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)[\\s.-]?)?\\d{2,5}(?:[\\s.-]\\d{2,5}){1,4}\\b|\\+\\d{1,3}[\\s.-]?\\d{6,12}\\b|\\+\\d{8,14}\\b|\\b\\d{10}\\b")) { m ->
            val n = m.count(Char::isDigit)
            (n >= 10 || (m.trim().startsWith("+") && n >= 8)) && n <= 15 && !DATE_LIKE.matches(m.trim())
        })
        add(Rule(Kind.ACCOUNT, Regex("\\b\\d{9,18}\\b")))
        // "221B Baker Street": a house number and a street word.
        add(Rule(Kind.ADDRESS, Regex("\\b\\d{1,5}[A-Za-z]?(?:[ ,]+[A-Z][\\w'-]*){0,3}[ ,]+(?:$STREET_WORDS)\\b\\.?")))
        add(Rule(Kind.ADDRESS, Regex("\\b(?:flat|apt|apartment|house|plot|door)\\s*(?:no\\.?\\s*)?\\d[\\w/-]*(?:,?\\s+[A-Z][\\w'-]*){0,4}", RegexOption.IGNORE_CASE)))
        names.forEach { add(Rule(Kind.NAME, Regex("(?<![A-Za-z0-9_])${Regex.escape(it)}(?![A-Za-z0-9_])"))) }
    }

    private val TOKEN = Regex("\\[(email|phone|card|account|secret|address|name) (\\d+)]")

    /**
     * Masks the personal details in each text with one shared set of stand-ins. [names] are extra
     * values to mask as names (the people the notes mention), used when the user asks to mask names too.
     */
    fun redact(texts: List<String>, names: List<String> = emptyList()): Result {
        val items = mutableListOf<Masked>()
        val counts = mutableMapOf<Kind, Int>()
        fun tokenFor(kind: Kind, value: String): String {
            items.firstOrNull { it.kind == kind && it.value == value }?.let { return it.token }
            val n = (counts[kind] ?: 0) + 1
            counts[kind] = n
            return "[${kind.id} $n]".also { items += Masked(kind, value, it) }
        }
        val rs = rules(names.map { it.trim() }.filter { it.length > 2 }.distinct().sortedByDescending { it.length })
        val out = texts.map { t ->
            var s = t
            for (r in rs) {
                s = r.re.replace(s) { m ->
                    val whole = m.value
                    if (TOKEN.containsMatchIn(whole)) return@replace whole
                    val part = if (r.groups != null) r.groups.firstNotNullOfOrNull { g -> m.groups[g]?.value?.takeIf { it.isNotEmpty() } } else whole
                    if (part == null || (r.test != null && !r.test.invoke(part))) return@replace whole
                    val value = part.trim()
                    whole.replaceFirst(value, tokenFor(r.kind, value))
                }
            }
            s
        }
        return Result(out, items)
    }

    /** Puts the real values back in place of their stand-ins. */
    fun unmask(text: String, items: List<Masked>): String =
        if (items.isEmpty() || text.isEmpty()) text else TOKEN.replace(text) { m -> items.firstOrNull { it.token == m.value }?.value ?: m.value }
}

package com.example.ai

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Thinking effort: how hard the model thinks before answering. Each provider (and each model)
 * takes different values, so the choices are worked out per model: from the provider's models API
 * where it says (Claude lists its effort levels, Gemini says whether a model thinks at all), and
 * from the providers' documented tables otherwise. Same logic on the web (web/src/ai/effort.ts).
 */
object AiEffort {
    data class Option(val value: String, val label: String)

    /** [kind] "level" = a named level; "budget" = Gemini 2.5 thinkingBudget tokens. [default] is what MyKeep uses until you pick. */
    data class Info(val kind: String, val options: List<Option>, val default: String)

    private val LEVEL_LABELS = mapOf(
        "none" to "None (no thinking)", "minimal" to "Minimal (fastest)", "low" to "Low (fast)", "medium" to "Medium",
        "high" to "High (thorough)", "xhigh" to "Extra high (slow)", "max" to "Max (slowest)",
    )
    val ANTHROPIC_LEVELS = listOf("low", "medium", "high", "xhigh", "max")

    private fun levels(values: List<String>, def: String) =
        Info("level", values.map { Option(it, LEVEL_LABELS[it] ?: it) }, if (def in values) def else values.first())

    private fun budgets(off: Boolean, high: Int, def: String) = Info(
        "budget",
        buildList {
            if (off) add(Option("0", "Off (fastest)"))
            add(Option("1024", "Low (about 1K tokens)"))
            add(Option("8192", "Medium (about 8K tokens)"))
            add(Option(high.toString(), "High (about ${Math.round(high / 1024.0)}K tokens)"))
            add(Option("-1", "Dynamic (model decides)"))
        },
        def,
    )

    private fun has(m: String, re: String) = Regex(re).containsMatchIn(m)

    /** The choices for a model from the providers' documented tables, without asking the provider. */
    fun staticEffort(provider: AiProvider, model: String): Info? {
        val m = model.lowercase().removePrefix("models/")
        return when (provider) {
            AiProvider.GEMINI -> when {
                has(m, "gemma|gemini-(1\\.|2\\.0)|embedding|-tts|image|live") -> null
                has(m, "gemini-2\\.5-pro") -> budgets(false, 32768, "1024")
                has(m, "gemini-2\\.5-flash-lite") -> budgets(true, 24576, "0")
                has(m, "gemini-2\\.5-flash") -> budgets(true, 24576, "1024")
                has(m, "flash-lite") -> levels(listOf("minimal", "low", "medium", "high"), "minimal")
                has(m, "gemini-3\\.8|gemini-4|gemini-flash-latest") -> levels(listOf("low", "medium", "high"), "low")
                has(m, "gemini-3(\\.\\d+)?-flash") -> levels(listOf("minimal", "low", "medium", "high"), "low")
                has(m, "pro") -> levels(listOf("low", "high"), "low")
                else -> levels(listOf("low", "medium", "high"), "low")
            }
            AiProvider.OPENAI -> when {
                has(m, "^gpt-6\\.3-astra") -> levels(listOf("low", "medium", "high", "xhigh", "max"), "low")
                has(m, "^gpt-6") -> levels(listOf("low", "medium", "high", "xhigh"), "low")
                has(m, "^gpt-5") -> levels(listOf("minimal", "low", "medium", "high"), "low")
                has(m, "^o\\d") -> levels(listOf("low", "medium", "high"), "low")
                else -> null
            }
            AiProvider.ANTHROPIC -> when {
                has(m, "^claude-(opus|sonnet|haiku|fable|mythos)-5") || has(m, "^claude-opus-4-[78]") -> levels(ANTHROPIC_LEVELS, "low")
                has(m, "^claude-(opus|sonnet)-4-6") -> levels(listOf("low", "medium", "high", "max"), "low")
                has(m, "^claude-opus-4-5") -> levels(listOf("low", "medium", "high"), "low")
                else -> null
            }
        }
    }

    /**
     * Asks the provider about the model: Claude's models API lists the effort levels each model
     * supports; Gemini's says whether the model thinks at all. Falls back to the documented table.
     */
    suspend fun fetchEffort(provider: AiProvider, apiKey: String, model: String): Info? {
        val fallback = staticEffort(provider, model)
        val id = URLEncoder.encode(model, "UTF-8")
        return runCatching {
            when (provider) {
                AiProvider.ANTHROPIC -> {
                    val res = AiProviders.http.send("GET", "https://api.anthropic.com/v1/models/$id",
                        mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"), null)
                    if (res.status !in 200..299) return@runCatching fallback
                    val effort = JSONObject(res.body).optJSONObject("capabilities")?.optJSONObject("effort") ?: return@runCatching fallback
                    if (effort.has("supported") && !effort.optBoolean("supported")) return@runCatching null
                    val supported = ANTHROPIC_LEVELS.filter { effort.optJSONObject(it)?.optBoolean("supported") == true }
                    if (supported.isEmpty()) fallback else levels(supported, "low")
                }
                AiProvider.GEMINI -> {
                    val res = AiProviders.http.send("GET", "https://generativelanguage.googleapis.com/v1beta/models/$id", mapOf("x-goog-api-key" to apiKey), null)
                    if (res.status !in 200..299) return@runCatching fallback
                    val j = JSONObject(res.body)
                    when {
                        j.has("thinking") && !j.optBoolean("thinking") -> null
                        fallback != null -> fallback
                        j.optBoolean("thinking") -> levels(listOf("low", "medium", "high"), "low")
                        else -> null
                    }
                }
                AiProvider.OPENAI -> fallback
            }
        }.getOrElse { fallback }
    }

    /** The effort to send: the saved choice if the model offers it, otherwise the model's default. */
    fun effectiveEffort(info: Info?, saved: String?): String? {
        if (info == null) return null
        return if (saved != null && info.options.any { it.value == saved }) saved else info.default
    }
}

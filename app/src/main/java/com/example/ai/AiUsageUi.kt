package com.example.ai

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** "12 of 20 requests today" under the AI screen's title. Same as the web app's badge. */
@Composable
fun AiUsageLine(modifier: Modifier = Modifier) {
    val s by AiUsage.state.collectAsState()
    LaunchedEffect(Unit) { while (true) { AiUsage.publish(); delay(60_000) } }
    Text(
        s.label + if (s.full && s.settings.capAtLimit) " · capped" else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (s.full) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag("ai_usage_line"),
    )
}

/** The usage meter and daily cap in AI settings. */
@Composable
fun AiUsageSettingsSection(provider: AiProvider?) {
    val context = LocalContext.current
    val s by AiUsage.state.collectAsState()
    var limit by remember { mutableStateOf(if (s.settings.dailyLimit > 0) s.settings.dailyLimit.toString() else "") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("ai_usage_settings")) {
        Text("Usage today", style = MaterialTheme.typography.labelLarge)
        Text("${s.label} from this device", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("ai_usage_count"))
        if (s.settings.dailyLimit > 0) {
            val fraction = (s.today.count.toFloat() / s.settings.dailyLimit).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { fraction },
                color = if (fraction >= 1f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "AI requests used today: ${s.label}" },
            )
        }
        OutlinedTextField(
            value = limit,
            onValueChange = { v ->
                val digits = v.filter(Char::isDigit).take(6)
                limit = digits
                AiUsage.setSettings(s.settings.copy(dailyLimit = digits.toIntOrNull() ?: 0))
            },
            label = { Text("Daily limit (requests)") },
            placeholder = { Text("None") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("ai_usage_limit"),
        )
        Text(
            if (provider == AiProvider.GEMINI) "Put your free tier's requests per day here. Google changes these limits and they differ by model."
            else "Set a number to see how much of it you have used, for example to keep a paid key's spending in check.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (provider == AiProvider.GEMINI) {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ai.google.dev/gemini-api/docs/rate-limits")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text("See Gemini rate limits") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text("Stop AI requests when the daily limit is reached", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(
                checked = s.settings.capAtLimit,
                enabled = s.settings.dailyLimit > 0,
                onCheckedChange = { AiUsage.setSettings(s.settings.copy(capAtLimit = it)) },
                modifier = Modifier.testTag("ai_usage_cap"),
            )
        }
    }
}

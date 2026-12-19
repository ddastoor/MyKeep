package com.example.connect.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.connect.ConnectGraph
import com.example.connect.ConnectSettings
import kotlinx.coroutines.launch

/**
 * Receives broadcasts from automation apps such as Tasker and the Home Assistant companion app.
 * Nothing happens unless automation is switched on in Connected apps and the intent carries the
 * secret token, so other apps on the phone can't write notes on their own.
 */
class AutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != AutomationContract.ACTION_CREATE_NOTE && action != AutomationContract.ACTION_APPEND_TO_NOTE) return

        @Suppress("DEPRECATION")
        val extras: Map<String, Any?> = intent.extras?.let { b -> b.keySet().associateWith { b.get(it) } }.orEmpty()
        val ordered = isOrderedBroadcast
        val pending = goAsync()
        val appContext = context.applicationContext
        ConnectGraph.appScope.launch {
            var code = AutomationContract.RESULT_OK
            var data: String? = null
            try {
                val settings = ConnectSettings(appContext).current()
                val repository = ConnectGraph.repository(appContext)
                when {
                    !settings.automationEnabled -> code = AutomationContract.RESULT_DISABLED
                    !AutomationParser.tokenMatches(settings.automationToken, extras[AutomationContract.EXTRA_TOKEN]?.toString()) ->
                        code = AutomationContract.RESULT_BAD_TOKEN
                    else -> {
                        val parsed = AutomationParser.parse(action, extras)
                        val command = parsed.getOrNull()
                        if (command == null) {
                            code = AutomationContract.RESULT_INVALID
                            data = parsed.exceptionOrNull()?.message
                        } else {
                            val result = AutomationExecutor(repository).execute(command)
                            result.onSuccess { outcome ->
                                data = outcome.noteId
                                repository.logCrossAppSync(
                                    noteId = outcome.noteId,
                                    noteTitle = outcome.noteTitle,
                                    targetApp = "Automation",
                                    status = "SUCCESS",
                                    details = outcome.summary,
                                )
                            }.onFailure { error ->
                                code = if (error is NoteNotFoundException) AutomationContract.RESULT_NOT_FOUND else AutomationContract.RESULT_INVALID
                                data = error.message
                            }
                        }
                    }
                }
            } finally {
                // Only ordered broadcasts carry a result back to the sender.
                if (ordered) runCatching { pending.setResult(code, data, null) }
                pending.finish()
            }
        }
    }
}

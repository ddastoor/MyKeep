package com.example.google.assistant

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.connect.ConnectGraph
import com.example.integrations.NotificationChannels
import kotlinx.coroutines.launch

/**
 * Invisible activity that Google Assistant / Gemini starts for a MyKeep App Action. It does the
 * action, shows a short confirmation and opens the note it touched.
 */
class AssistantActionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action
        val list = intent?.getStringExtra(AssistantActions.KEY_LIST_NAME)
        val item = intent?.getStringExtra(AssistantActions.KEY_ITEM_NAME)
        val thing = intent?.getStringExtra(AssistantActions.KEY_THING_NAME)
        val repository = ConnectGraph.repository(applicationContext)
        lifecycleScope.launch {
            val outcome = runCatching {
                when (action) {
                    AssistantActions.ACTION_ADD_TO_LIST -> AssistantActions.addToList(repository, list, item)
                    AssistantActions.ACTION_CREATE_LIST -> AssistantActions.createList(repository, list, item)
                    AssistantActions.ACTION_OPEN_NOTE -> AssistantActions.openNote(repository, thing ?: list)
                    else -> AssistantActions.Outcome(null, "")
                }
            }.getOrElse { AssistantActions.Outcome(null, "MyKeep couldn't do that.") }
            if (outcome.message.isNotBlank()) {
                Toast.makeText(applicationContext, outcome.message, Toast.LENGTH_SHORT).show()
            }
            startActivity(
                Intent(this@AssistantActionActivity, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    outcome.noteId?.let { putExtra(NotificationChannels.EXTRA_NOTE_ID, it) }
                }
            )
            finish()
        }
    }
}

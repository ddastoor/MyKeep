package com.example.insights

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.example.MainActivity
import com.example.data.local.MyKeepDatabase
import com.example.data.repository.NotesRepository
import com.example.ui.theme.MyKeepTheme
import kotlinx.coroutines.launch

/**
 * A small quick-note window that floats over whatever app is open (the web opens a
 * picture-in-picture window instead). Saving makes an ordinary note.
 */
class FloatingNoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = NotesRepository(MyKeepDatabase.getInstance(applicationContext).dao())
        setContent {
            MyKeepTheme {
                val scope = rememberCoroutineScope()
                var title by rememberSaveable { mutableStateOf("") }
                var body by rememberSaveable { mutableStateOf("") }
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                fun save(open: Boolean) {
                    if (title.isBlank() && body.isBlank()) { finish(); return }
                    scope.launch {
                        val id = repository.createNote(title = title.trim(), body = body.trim())
                        if (open) {
                            startActivity(Intent(this@FloatingNoteActivity, MainActivity::class.java)
                                .putExtra(com.example.integrations.NotificationChannels.EXTRA_NOTE_ID, id)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        }
                        finish()
                    }
                }
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { save(open = false) }
                        .imePadding(),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        tonalElevation = 6.dp,
                        shadowElevation = 12.dp,
                        modifier = Modifier.padding(24.dp).widthIn(max = 420.dp)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                            .testTag("floating_note"),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Quick note", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(body, { body = it }, label = { Text("Note") },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).focusRequester(focus).testTag("floating_note_body"))
                            Text("Tap outside to save and go back to what you were doing.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                TextButton(onClick = { finish() }) { Text("Discard") }
                                TextButton(onClick = { save(open = true) }) { Text("Open in MyKeep") }
                                Spacer(Modifier.padding(4.dp))
                                Button(onClick = { save(open = false) }, modifier = Modifier.testTag("floating_note_save")) { Text("Save") }
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        fun launch(context: Context) {
            context.startActivity(
                Intent(context, FloatingNoteActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
            )
        }
    }
}

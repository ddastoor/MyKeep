package com.example.gemini

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.NoteWithDetails
import com.example.data.vault.VaultSession
import com.example.ui.MyKeepViewModel
import com.example.ui.screens.VaultUnlockGateDialog
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Sends text to the Gemini app, falling back to the share sheet, and copies text to the clipboard. */
object GeminiShare {
    /** The Gemini app on Android. */
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"

    /** Shares [text] straight to the Gemini app if it's installed, otherwise through the share sheet. */
    fun share(context: Context, text: String, sensitive: Boolean): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val direct = runCatching { context.startActivity(Intent(send).setPackage(GEMINI_PACKAGE)) }.isSuccess
        if (direct) return true
        // No Gemini app (or it doesn't take shared text): let the user pick, and keep a copy to paste.
        copy(context, text, sensitive)
        return runCatching {
            context.startActivity(Intent.createChooser(send, "Send to Gemini").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    /** Copies [text]; marked sensitive (hidden from clipboard previews) when it holds private notes. */
    fun copy(context: Context, text: String, sensitive: Boolean) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("MyKeep for Gemini", text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        runCatching { cm.setPrimaryClip(clip) }
    }

    fun readClipboard(context: Context): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        if (!cm.hasPrimaryClip()) return null
        val desc = cm.primaryClipDescription
        if (desc != null && !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) &&
            !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        ) return null
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }
}

/** Steps of sending, while private notes are being confirmed and unlocked. */
private sealed interface SendStep {
    data object Confirm : SendStep
    data class Password(val queue: List<NoteWithDetails>, val index: Int) : SendStep
    data object VaultPin : SendStep
}

/**
 * The Gemini bridge: pick a task for the chosen notes, send them to the Gemini app with a
 * ready-made prompt, then paste (or share) Gemini's answer back to review and apply its changes.
 */
@Composable
fun GeminiBridgeScreen(
    viewModel: MyKeepViewModel,
    hasVaultPin: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridge = viewModel.gemini
    val state by bridge.state.collectAsStateWithLifecycle()
    val vault by VaultSession.state.collectAsStateWithLifecycle()
    var selection by remember { mutableStateOf<GeminiSelection?>(null) }
    var step by remember { mutableStateOf<SendStep?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(state.noteIds) { selection = bridge.selection() }

    fun shareablePrivateCount(): Int = selection?.private?.count { bridge.isReadable(it.note) } ?: 0

    fun finishSend() {
        step = null
        scope.launch {
            busy = true
            val parts = bridge.prepare()
            busy = false
            if (parts.isEmpty()) {
                viewModel.emitMessage("No notes to send.")
            } else if (parts.size == 1) {
                if (GeminiShare.share(context, parts[0].text, sensitive = bridge.state.value.privateSent > 0)) {
                    bridge.markSent(1)
                }
            }
        }
    }

    fun afterPasswords() {
        val current = selection ?: return
        if (current.vaultLocked.isNotEmpty() && !VaultSession.isUnlocked) step = SendStep.VaultPin else finishSend()
    }

    fun startSend() {
        val current = selection ?: return
        if (state.includePrivate && current.private.isNotEmpty()) step = SendStep.Confirm else finishSend()
    }

    BackHandlerCloseNotes(bridge)

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("gemini_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    "Ask Gemini",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            val plan = state.plan
            if (plan != null) {
                GeminiReviewContent(
                    plan = plan,
                    viewModel = viewModel,
                    hasVaultPin = hasVaultPin,
                    vaultUnlocked = vault.unlocked,
                    onDone = onBack,
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding().testTag("gemini_list"),
                ) {
                    item { NotesCard(state, selection, onIncludePrivate = bridge::setIncludePrivate) }
                    item {
                        TaskCard(
                            task = state.task,
                            input = state.input,
                            onTask = bridge::setTask,
                            onInput = bridge::setInput,
                        )
                    }
                    item {
                        val count = (selection?.shareable?.size ?: 0) + (if (state.includePrivate) selection?.private?.size ?: 0 else 0)
                        Button(
                            onClick = ::startSend,
                            enabled = !busy && count > 0 && state.task.isReady(state.input),
                            modifier = Modifier.fillMaxWidth().testTag("gemini_send_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("  Send to Gemini", maxLines = 1)
                        }
                        Text(
                            "Opens the Gemini app with a ready-made prompt and your notes. Images aren't sent, only " +
                                "their captions and voice-note transcripts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (state.parts.size > 1) {
                        item {
                            PartsCard(
                                parts = state.parts,
                                sent = state.sentParts,
                                onSend = { part ->
                                    if (GeminiShare.share(context, part.text, sensitive = state.privateSent > 0)) bridge.markSent(part.number)
                                },
                                onCopy = { part ->
                                    GeminiShare.copy(context, part.text, sensitive = state.privateSent > 0)
                                    bridge.markSent(part.number)
                                    viewModel.emitMessage("Part ${part.number} copied. Paste it in Gemini.")
                                },
                            )
                        }
                    }
                    item {
                        ImportCard(
                            parseError = state.parseError,
                            onPasteClipboard = {
                                val text = GeminiShare.readClipboard(context)
                                if (text.isNullOrBlank()) {
                                    viewModel.emitMessage("The clipboard is empty. Copy Gemini's answer first.")
                                } else {
                                    scope.launch { bridge.importReply(text) }
                                }
                            },
                            onImportText = { text -> scope.launch { bridge.importReply(text) } },
                        )
                    }
                }
            }
        }
    }

    when (val current = step) {
        SendStep.Confirm -> {
            val sel = selection
            val n = sel?.private?.size ?: 0
            AlertDialog(
                onDismissRequest = { step = null },
                title = { Text("Send $n private ${if (n == 1) "note" else "notes"} to Gemini?") },
                text = {
                    Text(
                        "Their text will leave this device and go to the Gemini app. " +
                            buildString {
                                if (sel?.sensitive?.isNotEmpty() == true) append("Each sensitive note asks for its own password first. ")
                                if (sel?.vaultLocked?.isNotEmpty() == true && !vault.unlocked) append("Locked notes need your vault PIN. ")
                            } + "A note you skip stays on this device.",
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val queue = sel?.sensitive?.filterNot { bridge.isReadable(it.note) }.orEmpty()
                            if (queue.isNotEmpty()) step = SendStep.Password(queue, 0) else afterPasswords()
                        },
                        modifier = Modifier.testTag("gemini_private_confirm"),
                    ) { Text("Send them") }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            bridge.setIncludePrivate(false)
                            finishSend()
                        },
                        modifier = Modifier.testTag("gemini_private_leave_out"),
                    ) { Text("Leave them out") }
                },
            )
        }
        is SendStep.Password -> {
            val note = current.queue[current.index]
            fun next() {
                if (current.index + 1 < current.queue.size) step = current.copy(index = current.index + 1) else afterPasswords()
            }
            NotePasswordDialog(
                heading = "Sensitive note ${current.index + 1} of ${current.queue.size}",
                detail = "Edited ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(note.note.updatedAt))}. " +
                    "Enter this note's own password to include it.",
                onUnlock = { pw -> viewModel.unlockSensitiveForGemini(note.note.id, pw).also { if (it) next() } },
                onSkip = ::next,
                skipLabel = "Skip this note",
            )
        }
        SendStep.VaultPin -> VaultUnlockGateDialog(
            hasPin = hasVaultPin,
            onSetPinAndUnlock = viewModel::setupVaultPin,
            onVerifyPin = viewModel::verifyAndUnlockVault,
            onUnlocked = ::finishSend,
            onDismiss = ::finishSend,
        )
        null -> Unit
    }
}

/** Closes sensitive notes the bridge opened when the screen goes away. */
@Composable
private fun BackHandlerCloseNotes(bridge: GeminiBridgeController) {
    androidx.compose.runtime.DisposableEffect(bridge) {
        onDispose { bridge.closeOpenedNotes() }
    }
}

@Composable
private fun SectionCard(title: String, tag: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun NotesCard(state: GeminiBridgeState, selection: GeminiSelection?, onIncludePrivate: (Boolean) -> Unit) {
    SectionCard("1. Notes", "gemini_notes_card") {
        val shareable = selection?.shareable?.size
        Text(
            when {
                shareable == null -> "Counting notes…"
                state.noteIds == null -> "All $shareable ${plural(shareable)} in Notes"
                else -> "$shareable selected ${plural(shareable)}"
            },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag("gemini_note_count"),
        )
        val private = selection?.private.orEmpty()
        if (private.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = state.includePrivate, role = Role.Switch, onValueChange = onIncludePrivate)
                    .testTag("gemini_include_private"),
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text("Include ${private.size} private ${plural(private.size)}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Locked and sensitive notes stay on this device unless you include them. You'll be asked first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.includePrivate, onCheckedChange = null)
            }
        }
    }
}

@Composable
private fun TaskCard(task: GeminiTask, input: String, onTask: (GeminiTask) -> Unit, onInput: (String) -> Unit) {
    SectionCard("2. What should Gemini do?", "gemini_task_card") {
        GeminiTask.entries.forEach { t ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = t == task, role = Role.RadioButton, onClick = { onTask(t) })
                    .padding(vertical = 2.dp)
                    .testTag("gemini_task_${t.name}"),
            ) {
                RadioButton(selected = t == task, onClick = null)
                Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(t.label, style = MaterialTheme.typography.bodyLarge)
                    Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (task.needsInput) {
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                label = { Text(if (task == GeminiTask.TRANSLATE) "Language" else if (task == GeminiTask.CUSTOM) "Instruction" else if (task == GeminiTask.EXPAND) "What to add" else "Style") },
                placeholder = { Text(task.inputHint) },
                singleLine = task != GeminiTask.CUSTOM,
                modifier = Modifier.fillMaxWidth().testTag("gemini_task_input"),
            )
        }
    }
}

@Composable
private fun PartsCard(
    parts: List<GeminiPart>,
    sent: Set<Int>,
    onSend: (GeminiPart) -> Unit,
    onCopy: (GeminiPart) -> Unit,
) {
    SectionCard("Send in ${parts.size} parts", "gemini_parts_card") {
        Text(
            "That's a lot of text, so it goes in parts. Send them in order in the same Gemini chat; Gemini answers after the last one.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        parts.forEach { part ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (part.number in sent) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Sent", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
                Text(
                    "Part ${part.number} of ${part.total}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                IconButton(onClick = { onCopy(part) }, modifier = Modifier.testTag("gemini_copy_part_${part.number}")) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy part ${part.number}")
                }
                OutlinedButton(onClick = { onSend(part) }, modifier = Modifier.testTag("gemini_send_part_${part.number}")) {
                    Text("Send", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ImportCard(parseError: String?, onPasteClipboard: () -> Unit, onImportText: (String) -> Unit) {
    var pasted by rememberSaveable { mutableStateOf("") }
    SectionCard("3. Bring back Gemini's answer", "gemini_import_card") {
        Text(
            "In Gemini, tap Copy under its answer (or Share it to MyKeep), then come back. You'll see every change before anything is saved.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onPasteClipboard, modifier = Modifier.fillMaxWidth().testTag("gemini_paste_button")) {
            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Paste Gemini's answer", maxLines = 1)
        }
        OutlinedTextField(
            value = pasted,
            onValueChange = { pasted = it },
            label = { Text("Or paste it here") },
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("gemini_reply_input"),
        )
        if (pasted.isNotBlank()) {
            OutlinedButton(onClick = { onImportText(pasted) }, modifier = Modifier.testTag("gemini_review_button")) {
                Text("Review changes")
            }
        }
        parseError?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("gemini_parse_error"),
            )
        }
    }
}

/** Review of Gemini's proposed changes, each with its own checkbox. */
@Composable
private fun GeminiReviewContent(
    plan: GeminiPlan,
    viewModel: MyKeepViewModel,
    hasVaultPin: Boolean,
    vaultUnlocked: Boolean,
    onDone: () -> Unit,
) {
    val bridge = viewModel.gemini
    val scope = rememberCoroutineScope()
    var unchecked by remember(plan.changes.map { it.key }) { mutableStateOf(emptySet<String>()) }
    var unlocking by remember { mutableStateOf<GeminiChange.Edit?>(null) }
    var applying by remember { mutableStateOf(false) }

    fun applicable(change: GeminiChange): Boolean =
        change !is GeminiChange.Edit || bridge.isReadable(change.target.note)

    val chosen = plan.changes.filter { it.key !in unchecked && applicable(it) }

    Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).testTag("gemini_review_list"),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (plan.summary.isNotBlank()) {
                        Text("Gemini: ${plan.summary}", style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(
                        if (plan.changes.isEmpty()) "Gemini didn't suggest any changes."
                        else "${plan.changes.size} suggested ${if (plan.changes.size == 1) "change" else "changes"}. Untick any you don't want.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("gemini_review_count"),
                    )
                }
            }
            items(plan.changes, key = { it.key }) { change ->
                ChangeCard(
                    change = change,
                    readable = applicable(change),
                    checked = change.key !in unchecked && applicable(change),
                    onChecked = { on -> unchecked = if (on) unchecked - change.key else unchecked + change.key },
                    onUnlock = { unlocking = change as? GeminiChange.Edit },
                )
            }
            if (plan.skipped.isNotEmpty()) {
                item {
                    Text(
                        "Left out: " + plan.skipped.joinToString("; "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { bridge.clearReply() }, modifier = Modifier.testTag("gemini_discard_button")) {
                Text("Discard", maxLines = 1)
            }
            Button(
                onClick = {
                    applying = true
                    scope.launch {
                        viewModel.applyGeminiChanges(chosen)
                        applying = false
                        onDone()
                    }
                },
                enabled = chosen.isNotEmpty() && !applying,
                modifier = Modifier.testTag("gemini_apply_button"),
            ) {
                Text("Apply ${chosen.size}", maxLines = 1)
            }
        }
    }

    unlocking?.let { edit ->
        val note = edit.target.note
        val done: () -> Unit = {
            unlocking = null
            scope.launch { bridge.refreshPlan() }
        }
        if (note.isSensitive) {
            NotePasswordDialog(
                heading = "Unlock sensitive note",
                detail = "Enter this note's own password to review and apply Gemini's change to it.",
                onUnlock = { pw -> viewModel.unlockSensitiveForGemini(note.id, pw).also { if (it) done() } },
                onSkip = { unlocking = null },
                skipLabel = "Cancel",
            )
        } else if (!vaultUnlocked) {
            VaultUnlockGateDialog(
                hasPin = hasVaultPin,
                onSetPinAndUnlock = viewModel::setupVaultPin,
                onVerifyPin = viewModel::verifyAndUnlockVault,
                onUnlocked = done,
                onDismiss = { unlocking = null },
            )
        } else {
            done()
        }
    }
}

@Composable
private fun ChangeCard(
    change: GeminiChange,
    readable: Boolean,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    onUnlock: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("gemini_change_${change.key}"),
    ) {
        Row(
            modifier = Modifier
                .toggleable(value = checked, enabled = readable, role = Role.Checkbox, onValueChange = onChecked)
                .padding(start = 4.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = readable, modifier = Modifier.padding(12.dp))
            Column(modifier = Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (change) {
                    is GeminiChange.Create -> {
                        ChangeHeading(Icons.Default.NoteAdd, "New note")
                        Text(change.note.title.ifBlank { "Untitled note" }, style = MaterialTheme.typography.titleSmall)
                        ContentPreview(change.note.body, change.note.items)
                        if (change.note.tags.isNotEmpty()) TagLine(change.note.tags)
                    }
                    is GeminiChange.Archive -> {
                        ChangeHeading(Icons.Default.Archive, "Archive")
                        Text(GeminiPlan.titleOf(change.target), style = MaterialTheme.typography.titleSmall)
                    }
                    is GeminiChange.Edit -> {
                        if (!readable) {
                            ChangeHeading(Icons.Default.Lock, "Change to a private note")
                            Text(
                                "Unlock it to see and apply this change.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = onUnlock, modifier = Modifier.testTag("gemini_unlock_${change.target.note.id}")) {
                                Text("Unlock")
                            }
                        } else {
                            ChangeHeading(Icons.Default.Edit, if (change.changesContent) "Edit" else "Add tags")
                            Text(GeminiPlan.titleOf(change.target), style = MaterialTheme.typography.titleSmall)
                            if (change.newTitle != null) BeforeAfter("Title", change.target.note.title, change.newTitle)
                            if (change.newBody != null) BeforeAfter("Text", change.target.note.body, change.newBody)
                            if (change.newItems != null) {
                                BeforeAfter(
                                    "Checklist",
                                    itemsText(change.target.sortedChecklist.map { GeminiReply.Item(it.text, it.isChecked) }),
                                    itemsText(change.newItems),
                                )
                            }
                            if (change.addTags.isNotEmpty()) TagLine(change.addTags)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeHeading(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
private fun BeforeAfter(label: String, before: String, after: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$label before", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            before.ifBlank { "(empty)" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Text("$label after", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(after.ifBlank { "(empty)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 10, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ContentPreview(body: String, items: List<GeminiReply.Item>) {
    val text = listOf(body.trim(), itemsText(items)).filter { it.isNotEmpty() }.joinToString("\n")
    if (text.isNotEmpty()) {
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 10, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TagLine(tags: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tags.forEach { tag ->
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                    "+ $tag",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

/** Asks for one sensitive note's own password. */
@Composable
private fun NotePasswordDialog(
    heading: String,
    detail: String,
    onUnlock: suspend (String) -> Boolean,
    onSkip: () -> Unit,
    skipLabel: String,
) {
    val scope = rememberCoroutineScope()
    var password by remember(heading) { mutableStateOf("") }
    var error by remember(heading) { mutableStateOf<String?>(null) }
    var checking by remember(heading) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text(heading) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(detail, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Note password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("gemini_note_password"),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (password.isEmpty() || checking) return@Button
                    checking = true
                    scope.launch {
                        val ok = onUnlock(password)
                        checking = false
                        if (!ok) {
                            error = "Wrong password"
                            password = ""
                        }
                    }
                },
                modifier = Modifier.testTag("gemini_note_password_unlock"),
            ) { Text("Unlock") }
        },
        dismissButton = { TextButton(onClick = onSkip, modifier = Modifier.testTag("gemini_note_password_skip")) { Text(skipLabel) } },
    )
}

private fun itemsText(items: List<GeminiReply.Item>): String =
    items.joinToString("\n") { (if (it.done) "☑ " else "☐ ") + it.text }

private fun plural(n: Int) = if (n == 1) "note" else "notes"

package com.example.ai

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.capture.WebImageKeyStore
import com.example.capture.WebImageResult
import com.example.ui.components.RemoteWebImage
import com.example.ui.components.WebImagePreviewDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** What the note screen does with a Deeper insights answer. */
class DeepInsightsActions(
    val onOpenNote: (String) -> Unit,
    /** Adds [[title]] to the note; null when the note can't be changed. */
    val onLinkNote: ((String) -> Unit)?,
    val onAddTag: (String) -> Unit,
    val onSetReminder: (Long) -> Unit,
    /** Adds the to-dos to this note (list items, or "- [ ]" lines in a text note); null when it can't be changed. */
    val onAddTodos: ((List<String>) -> Unit)?,
    val onNewChecklist: (List<String>) -> Unit,
    /** Adds Markdown text (facts, links, answers) at the end of the note, as one version; null when it can't be changed. */
    val onAppendText: ((text: String, label: String) -> Unit)? = null,
    /** Downloads and attaches selected suggested web images into this note offline; null when it can't be changed. */
    val onAddImages: (suspend (List<WebImageResult>) -> Int)? = null,
)

private fun fmt(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

private sealed interface PendingDeepAction {
    data class Initial(val unmasked: Boolean) : PendingDeepAction
    data class More(val unmasked: Boolean) : PendingDeepAction
    data class FollowUp(val question: String, val unmasked: Boolean) : PendingDeepAction
}

/**
 * ✨ Conversational Deeper insights inside a note's Insights panel: starts with either a one-tap
 * full web-grounded research report or a direct custom question, then continues as a multi-turn
 * thread where every reply returns a direct answer plus fresh actionable facts, links, suggestions,
 * to-dos, dates, tags, and tappable follow-up chips. Persisted locally per note with an Expand
 * full-height dialog for longer threads. Same section on the web (insights.tsx).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeepInsightsSection(
    keys: AiKeyStore,
    details: NoteWithDetails,
    allNotes: List<NoteWithDetails>,
    noteTagPaths: List<String>,
    allTagPaths: List<String>,
    actions: DeepInsightsActions,
    tags: List<TagEntity> = emptyList(),
    /** When true, starts Deeper insights once (e.g. opened from the ✨ AI menu) and calls [onAutoRunConsumed]. */
    autoRun: Boolean = false,
    onAutoRunConsumed: () -> Unit = {},
    /** Opens the "Add an AI key" screen when no AI key is configured on this phone yet. */
    onSetupAiKey: (() -> Unit)? = null,
    /** Opt-in encrypted AI key sync actions (used when importing a synced key inline). */
    syncActions: AiSyncActions = AiSyncActions(),
) {
    val keyState by keys.state.collectAsState()
    val context = LocalContext.current
    val syncScope = rememberCoroutineScope()
    LaunchedEffect(details.note.id, details.note.isLocked, details.note.sensitiveKey) {
        if (details.note.isPrivate) {
            AiDeepInsights.clearThread(context, details.note.id)
            AiDeepInsights.resetSeenHistory(context, details.note.id)
        }
    }
    if (details.note.isPrivate) return
    if (!keyState.configured) {
        val remoteEnv = if (keyState.hasImportableRemote) keyState.remoteSyncEnvelope else null
        if (remoteEnv != null) {
            var syncPw by remember(remoteEnv.updatedAt) { mutableStateOf("") }
            var syncBusy by remember(remoteEnv.updatedAt) { mutableStateOf(false) }
            var syncErr by remember(remoteEnv.updatedAt) { mutableStateOf<String?>(null) }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .testTag("deep_insights_sync_unlock"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(AiIcon, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Deeper insights", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        "Synced ${remoteEnv.provider.label} key found in Google Drive" +
                            (if (remoteEnv.updatedBy.isNotBlank()) " (from ${remoteEnv.updatedBy})" else "") +
                            ". Enter your AI sync passphrase to unlock and import it on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = syncPw,
                        onValueChange = { syncPw = it; syncErr = null },
                        label = { Text("AI sync passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().testTag("deep_insights_sync_password"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            enabled = syncPw.isNotEmpty() && !syncBusy,
                            onClick = {
                                syncScope.launch {
                                    syncBusy = true
                                    syncErr = null
                                    val payload = withContext(Dispatchers.Default) { AiKeySyncCrypto.open(remoteEnv, syncPw) }
                                    if (payload == null) {
                                        syncBusy = false
                                        syncErr = "Wrong AI sync passphrase. Try again or add your key on the AI screen."
                                        return@launch
                                    }
                                    if (!AiKeyStore.isDeviceSecure(context)) {
                                        syncBusy = false
                                        syncErr = "Set a screen lock (PIN, pattern or password) on this phone first."
                                        return@launch
                                    }
                                    aiAuthenticate(
                                        context,
                                        "Protect your synced AI key",
                                        onSuccess = {
                                            syncBusy = false
                                            if (keys.importFromSyncPayload(payload, remoteEnv)) {
                                                syncActions.onApplySerperKey(payload.serperKey)
                                                syncPw = ""
                                            } else {
                                                syncErr = "This phone couldn't protect the key. Check that a screen lock is set."
                                            }
                                        },
                                        onError = { msg ->
                                            syncBusy = false
                                            syncErr = msg
                                        },
                                    )
                                }
                            },
                            modifier = Modifier.testTag("deep_insights_sync_submit"),
                        ) {
                            Text(if (syncBusy) "Unlocking…" else "Unlock & import")
                        }
                        if (onSetupAiKey != null) {
                            TextButton(
                                onClick = onSetupAiKey,
                                modifier = Modifier.testTag("deep_insights_setup_btn"),
                            ) {
                                Text("Add different key")
                            }
                        }
                    }
                    syncErr?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            return
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .testTag("deep_insights_setup"),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(AiIcon, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Deeper insights", style = MaterialTheme.typography.titleSmall)
                }
                Text(
                    "Set up an AI key on this phone (or enable encrypted AI key sync on another device) to research notes on the web.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onSetupAiKey != null) {
                    FilledTonalButton(
                        onClick = onSetupAiKey,
                        modifier = Modifier.testTag("deep_insights_setup_btn"),
                    ) {
                        Text("Add an AI key")
                    }
                }
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var thread by remember(details.note.id) { mutableStateOf(AiDeepInsights.loadThread(context, details.note.id)) }
    var includeImages by remember { mutableStateOf(AiDeepInsights.getIncludeImages(context)) }
    var hasSeenHistory by remember(details.note.id) { mutableStateOf(AiDeepInsights.hasSeenHistory(context, details.note.id)) }
    val selectedImagesByTurn = remember(details.note.id) { mutableStateMapOf<String, Set<String>>() }
    var savingImagesForTurn by remember(details.note.id) { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Separate from [job]: a request that finishes before launch returns must still end "busy".
    var busy by remember { mutableStateOf(false) }
    var busyWeb by remember { mutableStateOf(true) }
    var busyMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var wantUnlock by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<PendingDeepAction?>(null) }
    var draftQ by remember(details.note.id) { mutableStateOf("") }
    var webSearch by remember(details.note.id) { mutableStateOf(true) }
    var expanded by remember(details.note.id) { mutableStateOf(false) }
    var previewTurnId by remember(details.note.id) { mutableStateOf<String?>(null) }
    var previewImages by remember(details.note.id) { mutableStateOf<List<WebImageResult>>(emptyList()) }
    var previewIndex by remember(details.note.id) { mutableStateOf(0) }
    val showSourcesMap = remember(details.note.id) { mutableStateMapOf<String, Boolean>() }
    val showSentMap = remember(details.note.id) { mutableStateMapOf<String, Boolean>() }

    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    val mask = keyState.maskPersonal
    val activeProvider = keyState.provider
    val activeModel = keyState.model.ifBlank { activeProvider?.defaultModel.orEmpty() }
    val linkedKeys = remember(details) {
        com.example.domain.NoteLinks.linkedTitleKeys(details.note.body, details.checklistItems.map { it.text })
    }
    val turns = thread?.turns.orEmpty()
    val latestFollowUps = turns.lastOrNull()?.result?.followUps.orEmpty()
    val firstKind = turns.firstOrNull()?.result?.kind

    fun commitThread(nextTurns: List<DeepTurn>) {
        val next = DeepThread(noteId = details.note.id, updatedAt = System.currentTimeMillis(), turns = nextTurns)
        AiDeepInsights.saveThread(context, next)
        thread = next
    }

    fun markAdded(turnId: String, key: String) {
        AiDeepInsights.markTurnAdded(context, details.note.id, turnId, key)?.let { thread = it }
    }

    fun triggerUnlock(action: PendingDeepAction) {
        wantUnlock = true
        pendingAction = action
        aiAuthenticate(
            context,
            "Unlock your AI key",
            onSuccess = {
                if (!keys.unlock()) {
                    error = "Couldn't open the key. If you changed your screen lock, delete the key in AI settings and add it again."
                }
            },
            onError = { /* Keep AiUnlockCard visible so the user can retry or unlock manually. */ },
        )
    }

    fun runInitial(unmasked: Boolean = false) {
        val cfg = keys.config()
        if (cfg == null) {
            triggerUnlock(PendingDeepAction.Initial(unmasked))
            return
        }
        wantUnlock = false
        pendingAction = null
        error = null
        busy = true
        busyWeb = true
        busyMore = hasSeenHistory
        job = scope.launch {
            try {
                val seen = AiDeepInsights.loadSeenHistory(context, details.note.id)
                val googleKey = if (includeImages) WebImageKeyStore.create(context).getGoogleImagesKey() else ""
                val opts = AiDeepInsights.Options(
                    mask = mask && !unmasked,
                    maskNames = keyState.maskNames,
                    webSearch = true,
                    includeImages = includeImages,
                )
                val r = AiDeepInsights.run(
                    cfg = cfg,
                    note = details,
                    all = allNotes,
                    tags = tags,
                    noteTagPaths = noteTagPaths,
                    allTags = allTagPaths,
                    opts = opts,
                    seen = seen,
                    googleImageApiKey = googleKey,
                )
                val updatedSeen = AiDeepInsights.recordSeenHistory(context, details.note.id, r)
                hasSeenHistory = AiDeepInsights.hasSeenHistory(context, details.note.id)
                AiDeepInsights.remember(details, r)
                val roundLabel = if (!seen.isEmpty) "Fresh insights · Round ${updatedSeen.rounds.coerceAtLeast(2)}" else null
                val turn = DeepTurn(id = UUID.randomUUID().toString(), question = null, webSearch = true, result = r, roundLabel = roundLabel)
                commitThread(listOf(turn))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                busy = false
                busyMore = false
            }
        }
    }

    fun runMore(unmasked: Boolean = false) {
        if (busy) return
        val cfg = keys.config()
        if (cfg == null) {
            triggerUnlock(PendingDeepAction.More(unmasked))
            return
        }
        wantUnlock = false
        pendingAction = null
        error = null
        busy = true
        busyWeb = true
        busyMore = true
        val prior = thread?.turns.orEmpty()
        job = scope.launch {
            try {
                val seen = AiDeepInsights.loadSeenHistory(context, details.note.id)
                val googleKey = if (includeImages) WebImageKeyStore.create(context).getGoogleImagesKey() else ""
                val opts = AiDeepInsights.Options(
                    mask = mask && !unmasked,
                    maskNames = keyState.maskNames,
                    webSearch = true,
                    includeImages = includeImages,
                )
                val r = AiDeepInsights.run(
                    cfg = cfg,
                    note = details,
                    all = allNotes,
                    tags = tags,
                    noteTagPaths = noteTagPaths,
                    allTags = allTagPaths,
                    opts = opts,
                    seen = seen,
                    googleImageApiKey = googleKey,
                )
                val updatedSeen = AiDeepInsights.recordSeenHistory(context, details.note.id, r)
                hasSeenHistory = AiDeepInsights.hasSeenHistory(context, details.note.id)
                val nextRound = updatedSeen.rounds.coerceAtLeast(prior.size + 1)
                val turn = DeepTurn(
                    id = UUID.randomUUID().toString(),
                    question = null,
                    webSearch = true,
                    result = r,
                    roundLabel = "More insights · Round $nextRound",
                )
                commitThread(prior + turn)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                busy = false
                busyMore = false
            }
        }
    }

    fun sendQuestion(rawQuestion: String, unmasked: Boolean = false) {
        val q = rawQuestion.trim()
        if (q.isEmpty() || busy) return
        val cfg = keys.config()
        if (cfg == null) {
            triggerUnlock(PendingDeepAction.FollowUp(q, unmasked))
            return
        }
        wantUnlock = false
        pendingAction = null
        draftQ = ""
        error = null
        busy = true
        busyWeb = webSearch
        val prior = thread?.turns.orEmpty()
        job = scope.launch {
            try {
                val seen = AiDeepInsights.loadSeenHistory(context, details.note.id)
                val googleKey = if (includeImages) WebImageKeyStore.create(context).getGoogleImagesKey() else ""
                val opts = AiDeepInsights.Options(
                    mask = mask && !unmasked,
                    maskNames = keyState.maskNames,
                    webSearch = webSearch,
                    includeImages = includeImages,
                )
                val r = AiDeepInsights.askFollowUp(
                    cfg = cfg,
                    note = details,
                    all = allNotes,
                    tags = tags,
                    noteTagPaths = noteTagPaths,
                    allTags = allTagPaths,
                    priorTurns = prior,
                    question = q,
                    opts = opts,
                    seen = seen,
                    googleImageApiKey = googleKey,
                )
                AiDeepInsights.recordSeenHistory(context, details.note.id, r)
                hasSeenHistory = AiDeepInsights.hasSeenHistory(context, details.note.id)
                val turn = DeepTurn(id = UUID.randomUUID().toString(), question = q, webSearch = webSearch, result = r)
                commitThread(prior + turn)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
                draftQ = q
            } finally {
                busy = false
            }
        }
    }

    fun resetThread() {
        job?.cancel()
        AiDeepInsights.clearThread(context, details.note.id)
        AiDeepInsights.clearCache()
        thread = null
        error = null
        draftQ = ""
        expanded = false
        previewTurnId = null
        previewImages = emptyList()
    }

    fun resetSeenHistoryForNote() {
        AiDeepInsights.resetSeenHistory(context, details.note.id)
        hasSeenHistory = false
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("MyKeep AI answer", text))
    }

    // Unlocking from here carries straight on with the pending request.
    LaunchedEffect(wantUnlock, keyState.unlocked) {
        if (wantUnlock && keyState.unlocked) {
            when (val a = pendingAction) {
                is PendingDeepAction.Initial -> runInitial(unmasked = a.unmasked)
                is PendingDeepAction.More -> runMore(unmasked = a.unmasked)
                is PendingDeepAction.FollowUp -> sendQuestion(a.question, unmasked = a.unmasked)
                null -> {}
            }
        }
    }
    LaunchedEffect(autoRun) {
        if (autoRun) {
            onAutoRunConsumed()
            if (turns.isEmpty() && !busy) runInitial()
        }
    }

    @Composable
    fun MaskControls(inDialog: Boolean) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().testTag(if (inDialog) "exp_deep_include_images_row" else "deep_include_images_row"),
        ) {
            Checkbox(
                checked = includeImages,
                onCheckedChange = {
                    includeImages = it
                    AiDeepInsights.setIncludeImages(context, it)
                },
                modifier = Modifier.testTag(if (inDialog) "exp_deep_include_images" else "deep_include_images"),
            )
            Text("Include web images", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().let { if (!inDialog) it.testTag("deep_mask") else it },
        ) {
            Checkbox(
                checked = mask,
                onCheckedChange = { keys.setMaskPersonal(it) },
                modifier = if (!inDialog) Modifier.testTag("deep_mask_toggle") else Modifier,
            )
            Text("Mask personal details", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        if (mask) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = keyState.maskNames, onCheckedChange = { keys.setMaskNames(it) })
                Text("Also mask names", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
        }
    }

    @Composable
    fun DoneMark(tag: String? = null, label: String = "Done") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = if (tag != null) Modifier.testTag(tag) else Modifier) {
            Icon(Icons.Default.Check, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    fun TurnBlock(turn: DeepTurn, idx: Int, inDialog: Boolean) {
        val r = turn.result
        val isFirst = idx == 0 && !inDialog
        val done = turn.addedKeys.toSet()
        fun tid(base: String, indexed: String) = if (inDialog) "exp_${indexed}_$idx" else if (isFirst) base else "${indexed}_$idx"
        val addHeading = if (!turn.question.isNullOrBlank()) "### ${turn.question}" else "## From the web"

        Column(
            modifier = Modifier.fillMaxWidth().testTag(if (inDialog) "exp_deep_turn_$idx" else "deep_turn_$idx"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (idx > 0) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            turn.question?.let { q ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.testTag(if (inDialog) "exp_deep_question_$idx" else "deep_turn_question_$idx"),
                ) {
                    Text(
                        text = q + if (!turn.webSearch) " · Note only" else "",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            } ?: turn.roundLabel?.let { lbl ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag(if (inDialog) "exp_deep_round_label_$idx" else "deep_round_label_$idx"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(AiIcon, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
            if (r.usedBackupKey) {
                Text(
                    "Your main key is out of credits or quota, so your backup key answered.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (isFirst) Modifier.testTag("deep_used_backup") else Modifier,
                )
            }
            r.summary?.let { summary ->
                Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(tid("deep_summary", "deep_turn_answer")))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    actions.onAppendText?.let { add ->
                        if ("answer" in done) {
                            DoneMark(tid("deep_answer_done", "deep_turn_answer_done"))
                        } else {
                            TextButton(
                                onClick = {
                                    add(AiDeepInsights.answerAsMarkdown(turn.question, summary), "AI answer added")
                                    markAdded(turn.id, "answer")
                                },
                                modifier = Modifier.testTag(tid("deep_add_answer", "deep_turn_add_answer")),
                            ) {
                                Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                                Text("Add answer to note")
                            }
                        }
                    }
                    TextButton(onClick = { copyToClipboard(summary) }) {
                        Icon(Icons.Default.ContentCopy, null, Modifier.size(15.dp)); Spacer(Modifier.width(4.dp))
                        Text("Copy")
                    }
                }
            }

            if (r.facts.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Key facts", style = MaterialTheme.typography.labelLarge)
                    actions.onAppendText?.let { add ->
                        if ("web" in done) DoneMark(tid("deep_add_all_done", "deep_turn_add_all_done"))
                        else TextButton(
                            onClick = { add(AiDeepInsights.asMarkdown(r, addHeading), "Facts and links added by AI"); markAdded(turn.id, "web") },
                            modifier = Modifier.testTag(tid("deep_add_all", "deep_turn_add_all")),
                        ) { Text("Add facts and links to note") }
                    }
                }
                Column(Modifier.testTag(tid("deep_facts", "deep_turn_facts"))) {
                    r.facts.forEachIndexed { i, (label, value) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, style = MaterialTheme.typography.bodyMedium)
                            }
                            val add = actions.onAppendText
                            if (add != null && "web" !in done && "fact$i" !in done) {
                                TextButton(onClick = { add("- **$label:** $value", "Fact added by AI"); markAdded(turn.id, "fact$i") }) { Text("Add") }
                            }
                        }
                    }
                }
            }

            if (r.links.isNotEmpty()) {
                Text("Useful links", style = MaterialTheme.typography.labelLarge)
                Column(Modifier.testTag(tid("deep_links", "deep_turn_links"))) {
                    r.links.forEachIndexed { i, (title, url, why) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f).clickable { runCatching { uri.openUri(url) } }.padding(vertical = 4.dp)) {
                                Text(title, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(AiProviders.hostOf(url) + if (why.isNotBlank()) " · $why" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                            val add = actions.onAppendText
                            if (add != null && "web" !in done && "link$i" !in done) {
                                TextButton(onClick = { add("[$title]($url)", "Link added by AI"); markAdded(turn.id, "link$i") }) { Text("Add") }
                            }
                        }
                    }
                }
            }

            if (r.suggestions.isNotEmpty()) {
                Text("Suggestions", style = MaterialTheme.typography.labelLarge)
                Column(Modifier.testTag(tid("deep_suggestions", "deep_turn_suggestions"))) {
                    r.suggestions.forEachIndexed { i, s ->
                        val key = "sug$i"
                        val ms = if (s.type == "reminder") s.at?.let { AiTools.parseLocalTime(it) } else null
                        val target = s.noteId?.let { id -> allNotes.firstOrNull { it.note.id == id } }
                        Text("• ${s.text}", style = MaterialTheme.typography.bodyMedium)
                        when {
                            key in done -> DoneMark()
                            ms != null && ms > System.currentTimeMillis() -> TextButton(onClick = { actions.onSetReminder(ms); markAdded(turn.id, key) }) {
                                Icon(Icons.Default.Alarm, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp)); Text("Remind me ${fmt(ms)}")
                            }
                            s.type == "todo" && s.value != null && actions.onAddTodos != null -> TextButton(onClick = { actions.onAddTodos.invoke(listOf(s.value)); markAdded(turn.id, key) }) { Text("Add to-do") }
                            s.type == "tag" && s.value != null -> TextButton(onClick = { actions.onAddTag(s.value); markAdded(turn.id, key) }) { Text("Add tag ${s.value}") }
                            s.type == "link_note" && target != null && target.note.title.isNotBlank() && actions.onLinkNote != null -> {
                                if (com.example.domain.NoteLinks.normalize(target.note.title) in linkedKeys) {
                                    DoneMark(if (isFirst) "deep_sug_linked_${target.note.id}" else null, "Linked")
                                } else {
                                    TextButton(onClick = { actions.onLinkNote.invoke(target.note.title.trim()); markAdded(turn.id, key) }) { Text("Link ${target.note.title.trim()}") }
                                }
                            }
                            actions.onAppendText != null -> TextButton(onClick = { actions.onAppendText.invoke("- ${s.text}", "Suggestion added by AI"); markAdded(turn.id, key) }) { Text("Add to note") }
                            else -> {}
                        }
                    }
                }
            }

            val byId = allNotes.associateBy { it.note.id }
            val related = r.related.filter { byId.containsKey(it.first) }
            if (related.isNotEmpty()) {
                Text("Related in meaning", style = MaterialTheme.typography.labelLarge)
                related.forEach { (id, why) ->
                    val n = byId.getValue(id)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().let { if (isFirst) it.testTag("deep_related_$id") else it }) {
                        Column(Modifier.weight(1f).clickable { actions.onOpenNote(id) }.padding(vertical = 4.dp)) {
                            Text(Insights.noteTitle(INote.from(n)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (why.isNotBlank()) Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        val link = actions.onLinkNote
                        val relKey = "rel:$id"
                        val alreadyLinked = n.note.title.isNotBlank() &&
                            (relKey in done || com.example.domain.NoteLinks.normalize(n.note.title) in linkedKeys)
                        if (alreadyLinked) {
                            DoneMark(if (isFirst) "deep_related_linked_$id" else null, "Linked")
                        } else if (link != null && n.note.title.isNotBlank()) {
                            TextButton(onClick = { link(n.note.title.trim()); markAdded(turn.id, relKey) }) { Text("Link it") }
                        }
                    }
                }
            }
            if (r.tags.isNotEmpty()) {
                Text("Suggested tags", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag(tid("deep_tags", "deep_turn_tags"))) {
                    r.tags.forEach { t ->
                        val added = "tag:$t" in done
                        AssistChip(
                            onClick = { if (!added) { actions.onAddTag(t); markAdded(turn.id, "tag:$t") } },
                            enabled = !added,
                            label = { Text(if (added) "✓ $t" else "+ $t") },
                            modifier = if (isFirst) Modifier.testTag("deep_tag_$t") else Modifier,
                        )
                    }
                }
            }
            if (r.dates.isNotEmpty()) {
                Text("Dates", style = MaterialTheme.typography.labelLarge)
                r.dates.forEachIndexed { i, (what, at) ->
                    val ms = AiTools.parseLocalTime(at)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(what.ifBlank { "Date" }, style = MaterialTheme.typography.bodyMedium)
                            Text(ms?.let { fmt(it) } ?: at, style = MaterialTheme.typography.bodySmall)
                        }
                        if (ms != null && ms > System.currentTimeMillis()) {
                            if ("date$i" in done) Text("Reminder set", style = MaterialTheme.typography.bodySmall)
                            else TextButton(
                                onClick = { actions.onSetReminder(ms); markAdded(turn.id, "date$i") },
                                modifier = if (isFirst) Modifier.testTag("deep_set_reminder") else Modifier,
                            ) {
                                Icon(Icons.Default.Alarm, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp)); Text("Remind me")
                            }
                        }
                    }
                }
            }
            if (r.todos.isNotEmpty()) {
                Text("To-dos", style = MaterialTheme.typography.labelLarge)
                r.todos.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                if ("todos" in done) {
                    DoneMark(tid("deep_todos_done", "deep_turn_todos_done"))
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        actions.onAddTodos?.let { add ->
                            TextButton(
                                onClick = { add(r.todos); markAdded(turn.id, "todos") },
                                modifier = Modifier.testTag(tid("deep_todos_add", "deep_turn_todos_add")),
                            ) { Text("Add to this note") }
                        }
                        TextButton(
                            onClick = { actions.onNewChecklist(r.todos); markAdded(turn.id, "todos") },
                            modifier = Modifier.testTag(tid("deep_todos_new", "deep_turn_todos_new")),
                        ) { Text("New checklist") }
                    }
                }
            }
            if (r.suggestedImages.isNotEmpty()) {
                val selectedUrls = selectedImagesByTurn[turn.id].orEmpty()
                val savingImgs = savingImagesForTurn == turn.id
                val addImgAction = actions.onAddImages
                val pickedImages = r.suggestedImages.filter { img ->
                    val k = AiDeepInsights.normalizeUrlKey(img.imageUrl)
                    k in selectedUrls && "img:$k" !in done
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().testTag(tid("deep_images_section", "deep_turn_images_section")),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Suggested images", style = MaterialTheme.typography.labelLarge)
                        if (addImgAction != null && pickedImages.isNotEmpty()) {
                            Button(
                                enabled = !savingImgs,
                                onClick = {
                                    scope.launch {
                                        savingImagesForTurn = turn.id
                                        val saved = runCatching { addImgAction(pickedImages) }.getOrDefault(0)
                                        if (saved > 0) {
                                            pickedImages.forEach { img -> markAdded(turn.id, "img:${AiDeepInsights.normalizeUrlKey(img.imageUrl)}") }
                                            selectedImagesByTurn[turn.id] = emptySet()
                                        }
                                        savingImagesForTurn = null
                                    }
                                },
                                modifier = Modifier.testTag(tid("deep_images_add_selected", "deep_turn_images_add_selected")),
                            ) {
                                Text(if (savingImgs) "Adding…" else "Add ${pickedImages.size} to note")
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        r.suggestedImages.forEachIndexed { imgIdx, img ->
                            val urlKey = AiDeepInsights.normalizeUrlKey(img.imageUrl)
                            val added = "img:$urlKey" in done
                            val selected = urlKey in selectedUrls && !added
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .width(134.dp)
                                    .testTag(if (inDialog) "exp_deep_turn_image_tile_${idx}_$imgIdx" else if (isFirst) "deep_image_tile_$imgIdx" else "deep_turn_image_tile_${idx}_$imgIdx"),
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(92.dp)
                                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = "Preview ${img.title.ifBlank { "suggested image" }}",
                                            ) {
                                                previewTurnId = turn.id
                                                previewImages = r.suggestedImages
                                                previewIndex = imgIdx
                                            }
                                            .testTag(if (inDialog) "exp_deep_turn_image_thumb_${idx}_$imgIdx" else if (isFirst) "deep_image_thumb_$imgIdx" else "deep_turn_image_thumb_${idx}_$imgIdx"),
                                    ) {
                                        RemoteWebImage(
                                            item = img,
                                            preferFullRes = false,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        if (!added && addImgAction != null) {
                                            val selectLabel = if (selected) {
                                                "Deselect ${img.title.ifBlank { "suggested image" }}"
                                            } else {
                                                "Select ${img.title.ifBlank { "suggested image" }}"
                                            }
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(5.dp)
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (selected) MaterialTheme.colorScheme.primary
                                                        else Color.Black.copy(alpha = 0.5f),
                                                    )
                                                    .border(
                                                        width = 1.5.dp,
                                                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.9f),
                                                        shape = CircleShape,
                                                    )
                                                    .semantics { contentDescription = selectLabel }
                                                    .clickable(role = Role.Checkbox) {
                                                        selectedImagesByTurn[turn.id] =
                                                            if (selected) selectedUrls - urlKey else selectedUrls + urlKey
                                                    }
                                                    .testTag(if (inDialog) "exp_deep_turn_image_select_${idx}_$imgIdx" else if (isFirst) "deep_image_select_$imgIdx" else "deep_turn_image_select_${idx}_$imgIdx"),
                                            ) {
                                                if (selected) {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = img.title.ifBlank { img.source.ifBlank { "Web image" } },
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (added) {
                                            DoneMark(label = "Added")
                                        } else if (addImgAction != null) {
                                            TextButton(
                                                enabled = !savingImgs,
                                                onClick = {
                                                    scope.launch {
                                                        savingImagesForTurn = turn.id
                                                        val saved = runCatching { addImgAction(listOf(img)) }.getOrDefault(0)
                                                        if (saved > 0) {
                                                            markAdded(turn.id, "img:$urlKey")
                                                            selectedImagesByTurn[turn.id] = selectedUrls - urlKey
                                                        }
                                                        savingImagesForTurn = null
                                                    }
                                                },
                                                modifier = Modifier.testTag(if (inDialog) "exp_deep_turn_image_add_${idx}_$imgIdx" else if (isFirst) "deep_image_add_$imgIdx" else "deep_turn_image_add_${idx}_$imgIdx"),
                                            ) { Text("+ Add") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (r.allFilteredAsSeen && r.facts.isEmpty() && r.links.isEmpty() && r.suggestions.isEmpty() && related.isEmpty() && r.tags.isEmpty() && r.dates.isEmpty() && r.todos.isEmpty() && r.suggestedImages.isEmpty()) {
                Text(
                    "Everything found was already suggested before or is already in your note. Ask a specific follow-up or tap Reset history for a fresh pass.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(tid("deep_all_seen_notice", "deep_turn_all_seen_notice")),
                )
            } else if (r.summary == null && r.facts.isEmpty() && r.links.isEmpty() && r.suggestions.isEmpty() && related.isEmpty() && r.tags.isEmpty() && r.dates.isEmpty() && r.todos.isEmpty() && r.suggestedImages.isEmpty()) {
                Text("The AI found nothing more to add.", style = MaterialTheme.typography.bodySmall)
            }

            val showSources = showSourcesMap[turn.id] == true
            if (r.sources.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { showSourcesMap[turn.id] = !showSources }.testTag(tid("deep_sources_toggle", "deep_turn_sources_toggle")),
                ) {
                    val searched = if (r.queries.isEmpty()) "" else " · searched for " + r.queries.take(3).joinToString(", ") { "“$it”" }
                    Text("Sources (${r.sources.size})$searched", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Icon(if (showSources) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
                if (showSources) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).testTag(tid("deep_sources", "deep_turn_sources"))) {
                        r.sources.take(12).forEachIndexed { i, s ->
                            Text(
                                "${i + 1}. ${s.title}",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { runCatching { uri.openUri(s.url) } }.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            r.searchWidget?.let { SearchSuggestions(it) }

            val showSent = showSentMap[turn.id] == true
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { showSentMap[turn.id] = !showSent }.testTag(tid("deep_sent_toggle", "deep_turn_sent_toggle")),
            ) {
                val masked = if (r.masked.isEmpty()) "" else " (${r.masked.size} detail${if (r.masked.size == 1) "" else "s"} masked)"
                Text("What was sent$masked" + (r.model?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Icon(if (showSent) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (showSent) {
                if (r.masked.isNotEmpty()) {
                    Text(
                        "Masked before sending: " + r.masked.joinToString(", ") { "${it.token} ${it.kind.label}" } + ". The real values were put back on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().testTag(tid("deep_sent", "deep_turn_sent"))) {
                    Text(
                        r.sent,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(8.dp),
                    )
                }
            }
        }
    }

    @Composable
    fun ComposerBlock(inDialog: Boolean) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (turns.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { runMore() },
                        enabled = !busy,
                        modifier = Modifier.testTag(if (inDialog) "exp_deep_more_insights" else "deep_more_insights"),
                    ) {
                        Icon(AiIcon, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("More insights")
                    }
                }
            }
            if (!busy && turns.isNotEmpty() && latestFollowUps.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().testTag(if (inDialog) "exp_deep_followups" else "deep_followups"),
                ) {
                    latestFollowUps.forEachIndexed { i, q ->
                        AssistChip(
                            onClick = { sendQuestion(q) },
                            leadingIcon = { Icon(AiIcon, null, Modifier.size(15.dp)) },
                            label = { Text(q, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.testTag(if (inDialog) "exp_deep_followup_chip_$i" else "deep_followup_chip_$i"),
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedTextField(
                    value = draftQ,
                    onValueChange = { draftQ = it },
                    enabled = !busy,
                    placeholder = {
                        Text(
                            if (turns.isNotEmpty()) "Ask a follow-up…" else "Or ask a question about this note…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendQuestion(draftQ) }),
                    modifier = Modifier.weight(1f).testTag(if (inDialog) "exp_deep_followup_input" else "deep_followup_input"),
                )
                Button(
                    onClick = { sendQuestion(draftQ) },
                    enabled = !busy && draftQ.isNotBlank(),
                    modifier = Modifier.testTag(if (inDialog) "exp_deep_followup_send" else "deep_followup_send"),
                ) {
                    Text("Ask")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = webSearch,
                    onClick = { webSearch = !webSearch },
                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(16.dp)) },
                    label = { Text(if (webSearch) "Web search: On" else "Web search: Off") },
                    modifier = Modifier.testTag(if (inDialog) "exp_deep_web_toggle" else "deep_web_toggle"),
                )
                if (turns.isNotEmpty() && mask) {
                    TextButton(
                        onClick = {
                            val lastQ = turns.lastOrNull()?.question
                            if (lastQ != null) sendQuestion(lastQ, unmasked = true) else runInitial(unmasked = true)
                        },
                        modifier = Modifier.testTag(if (inDialog) "exp_deep_run_unmasked" else "deep_run_unmasked"),
                    ) { Text("Send without masking this time") }
                }
            }
        }
    }

    @Composable
    fun BusyRow(inDialog: Boolean) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(if (inDialog) "exp_deep_insights_busy" else "deep_insights_busy")) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(
                when {
                    busyMore -> "Finding more new insights and images…"
                    busyWeb -> "Searching the web and reading your notes…"
                    else -> "Thinking from your note and conversation…"
                },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { job?.cancel() }) { Text("Stop") }
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("deep_insights"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (turns.isEmpty() && !busy) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { runInitial() }, modifier = Modifier.testTag("deep_insights_run")) {
                        Icon(AiIcon, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Deeper insights")
                    }
                    if (hasSeenHistory) {
                        TextButton(onClick = { resetSeenHistoryForNote() }, modifier = Modifier.testTag("deep_reset_history")) {
                            Text("Reset history")
                        }
                    }
                }
                if (wantUnlock && !keyState.unlocked) AiUnlockCard(keys)
                if (activeProvider != null) {
                    Text(
                        "Using ${activeProvider.label} · $activeModel" +
                            if (!keyState.unlocked) " (locked — tap to unlock)" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("deep_insights_model_info"),
                    )
                }
                Text(
                    "Your AI researches this note on the web: facts, official links, next steps and related notes — then keep asking follow-ups. Locked notes are never sent.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ComposerBlock(inDialog = false)
                MaskControls(inDialog = false)
            } else if (wantUnlock && !keyState.unlocked) {
                AiUnlockCard(keys)
            }
            if (turns.isEmpty() && busy) BusyRow(inDialog = false)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("deep_insights_error")) }
            if (turns.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AiIcon, null, Modifier.size(16.dp)); Spacer(Modifier.size(6.dp))
                        val countNote = if (turns.size > 1) " · ${turns.size} replies" else ""
                        Text(
                            "Deeper insights" + (firstKind?.let { " · $it" } ?: "") + countNote,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("deep_expand")) {
                            Icon(Icons.Default.OpenInFull, null, Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)); Text("Expand")
                        }
                        TextButton(onClick = { runInitial() }, enabled = !busy, modifier = Modifier.testTag("deep_insights_refresh")) { Text("Refresh") }
                        TextButton(onClick = { resetThread() }, enabled = !busy, modifier = Modifier.testTag("deep_thread_clear")) { Text("Clear") }
                        if (hasSeenHistory) {
                            TextButton(onClick = { resetSeenHistoryForNote() }, enabled = !busy, modifier = Modifier.testTag("deep_reset_history")) { Text("Reset history") }
                        }
                    }
                }
                turns.forEachIndexed { idx, turn ->
                    TurnBlock(turn = turn, idx = idx, inDialog = false)
                }
                if (busy) BusyRow(inDialog = false)
                ComposerBlock(inDialog = false)
                MaskControls(inDialog = false)
            }
        }
    }

    if (expanded) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f).testTag("deep_expanded_dialog"),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(AiIcon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(
                            "Deeper insights · ${Insights.noteTitle(INote.from(details))}",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { expanded = false }, modifier = Modifier.testTag("deep_expanded_close")) {
                            Icon(Icons.Default.Close, contentDescription = "Close expanded Deeper insights")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        turns.forEachIndexed { idx, turn ->
                            TurnBlock(turn = turn, idx = idx, inDialog = true)
                        }
                        if (busy) BusyRow(inDialog = true)
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ComposerBlock(inDialog = true)
                    MaskControls(inDialog = true)
                    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (hasSeenHistory) {
                            TextButton(onClick = { resetSeenHistoryForNote() }, enabled = !busy, modifier = Modifier.testTag("exp_deep_reset_history")) { Text("Reset history") }
                        }
                        TextButton(onClick = { resetThread() }, enabled = !busy) { Text("Clear thread") }
                        TextButton(onClick = { expanded = false }) { Text("Done") }
                    }
                }
            }
        }
    }

    val pTurnId = previewTurnId
    if (pTurnId != null && previewImages.isNotEmpty()) {
        val pTurn = turns.firstOrNull { it.id == pTurnId }
        val pDone = pTurn?.addedKeys?.toSet().orEmpty()
        val addImgAction = actions.onAddImages
        WebImagePreviewDialog(
            images = previewImages,
            initialIndex = previewIndex,
            isCompleted = { img -> "img:${AiDeepInsights.normalizeUrlKey(img.imageUrl)}" in pDone },
            isBusy = savingImagesForTurn == pTurnId,
            actionLabel = { _, isDone -> if (isDone) "Added" else "Add to note" },
            allowActionWhenCompleted = false,
            onPrimaryAction = if (addImgAction != null) {
                { img ->
                    val urlKey = AiDeepInsights.normalizeUrlKey(img.imageUrl)
                    scope.launch {
                        savingImagesForTurn = pTurnId
                        val saved = runCatching { addImgAction(listOf(img)) }.getOrDefault(0)
                        if (saved > 0) {
                            markAdded(pTurnId, "img:$urlKey")
                            val prevSel = selectedImagesByTurn[pTurnId].orEmpty()
                            selectedImagesByTurn[pTurnId] = prevSel - urlKey
                        }
                        savingImagesForTurn = null
                    }
                }
            } else null,
            onDismiss = { previewTurnId = null },
        )
    }
}

/** Google's Search suggestions for a grounded Gemini answer, shown as Google provides them; links open in the browser. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SearchSuggestions(html: String) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url?.scheme in setOf("http", "https")) {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        return true
                    }
                }
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        modifier = Modifier.fillMaxWidth().height(64.dp).testTag("deep_search_widget"),
    )
}

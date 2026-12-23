package com.example.ai

import androidx.annotation.VisibleForTesting
import androidx.compose.material3.FilledIconButton
import androidx.compose.material.icons.filled.AddComment
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.TipsAndUpdates
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * AI assistant (bring your own key). Without a key this screen is the one place that offers to
 * add one; nothing else in the app shows AI. With a key: a chat that can search, create, change,
 * tag, remind and organise notes in any language, with the notes it used shown as cards and an
 * Undo for everything each answer changed. Same screen on the web (web/src/ui/AiScreen.tsx).
 */

private fun Context.fragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/** Test-only hook so headless Robolectric UI tests can stub the system BiometricPrompt. */
@VisibleForTesting
internal var aiAuthenticateOverride: ((Context, String, () -> Unit, (String) -> Unit) -> Unit)? = null

/** Asks for the fingerprint, face or screen lock; the AI key's keystore key works for 30 seconds after. */
fun aiAuthenticate(context: Context, title: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
    aiAuthenticateOverride?.let { return it(context, title, onSuccess, onError) }
    val activity = context.fragmentActivity() ?: return onError("Can't show the unlock prompt here")
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onError(errString.toString())
    })
    val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle("Use your fingerprint, face or screen lock")
        .setAllowedAuthenticators(authenticators)
        .build()
    runCatching { prompt.authenticate(info) }.onFailure { onError(it.message ?: "Couldn't unlock") }
}

/** **bold** and "- " bullets, enough for the assistant's short replies. */
fun simpleMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    text.lines().forEachIndexed { i, raw ->
        if (i > 0) append('\n')
        val line = Regex("^\\s*[-*]\\s+").replace(raw) { "• " }.removePrefix("### ").removePrefix("## ").removePrefix("# ")
        var rest = line
        while (true) {
            val start = rest.indexOf("**")
            val end = if (start >= 0) rest.indexOf("**", start + 2) else -1
            if (start < 0 || end < 0) { append(rest); break }
            append(rest.substring(0, start))
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(rest.substring(start + 2, end)) }
            rest = rest.substring(end + 2)
        }
    }
}

/** Actions wiring opt-in end-to-end encrypted AI key sync to Google Drive appDataFolder. */
data class AiSyncActions(
    val onPushSyncedKey: suspend (String) -> Pair<Boolean, String> = { false to "Google Drive sync isn't connected here" },
    val onDeleteRemoteKey: suspend () -> Pair<Boolean, String> = { false to "Google Drive sync isn't connected here" },
    val onApplySerperKey: (String?) -> Unit = {},
)

enum class AiSyncUnlockMode { IMPORT, UPDATE }

@Composable
fun AiAssistantScreen(
    keys: AiKeyStore,
    controller: AiAssistantController,
    notes: List<NoteWithDetails>,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Prompted journaling: start a journal note with today's question. */
    onWriteJournal: (String) -> Unit = {},
    /** For "Include locked notes": whether the vault has a PIN and is locked now, and how to unlock it. */
    vault: AiVaultAccess = AiVaultAccess(),
    /** Opt-in encrypted AI key sync actions (Drive push/delete + Serper key apply). */
    syncActions: AiSyncActions = AiSyncActions(),
) {
    val state by keys.state.collectAsState()
    var settings by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    LaunchedEffect(state.unlocked) {
        while (state.unlocked) { delay(30_000); keys.lockIfIdle() }
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().testTag("ai_screen")) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(
                if (state.configured || state.hasImportableRemote) "AI assistant" else "Add an AI key",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (state.unlocked) IconButton(onClick = { tools = true }, modifier = Modifier.testTag("ai_tools")) { Icon(Icons.Default.Dashboard, contentDescription = "AI tools") }
            if (state.unlocked) IconButton(onClick = { keys.lock() }, modifier = Modifier.testTag("ai_lock")) { Icon(Icons.Default.Lock, contentDescription = "Lock the AI key") }
            if (state.configured) IconButton(onClick = { settings = true }, modifier = Modifier.testTag("ai_settings")) { Icon(Icons.Default.Settings, contentDescription = "AI settings") }
        }
        if (state.configured) AiUsageLine(Modifier.padding(start = 16.dp, bottom = 4.dp))
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(modifier = Modifier.fillMaxSize().widthIn(max = com.example.ui.components.FormMaxWidth)) {
                val newerRemote = if (state.hasNewerRemote) state.remoteSyncEnvelope else null
                when {
                    !state.configured -> AiSetup(
                        keys = keys,
                        onSaved = {
                            if (!keys.state.value.syncEnabled) {
                                onMessage("AI key saved, protected by your screen lock")
                            }
                        },
                        syncActions = syncActions,
                        onMessage = onMessage,
                    )
                    !state.unlocked -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (newerRemote != null) {
                            AiSyncUnlockCard(
                                keys = keys,
                                envelope = newerRemote,
                                mode = AiSyncUnlockMode.UPDATE,
                                syncActions = syncActions,
                                onMessage = onMessage,
                            )
                        }
                        AiUnlockCard(keys)
                    }
                    else -> {
                        if (newerRemote != null) {
                            AiSyncUnlockCard(
                                keys = keys,
                                envelope = newerRemote,
                                mode = AiSyncUnlockMode.UPDATE,
                                syncActions = syncActions,
                                onMessage = onMessage,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            AiChat(controller, keys, notes, onOpenNote, onMessage, onWriteJournal, vault)
                        }
                    }
                }
            }
        }
    }
    if (tools) AiToolsSheet(keys, controller, notes, onOpenNote, onMessage, onDismiss = { tools = false })
    if (settings) AiSettingsDialog(
        keys = keys,
        syncActions = syncActions,
        onMessage = onMessage,
        onClose = { settings = false },
        onDeleted = { msg -> controller.clear(); onMessage(msg) },
    )
}

/**
 * Unlocks an end-to-end encrypted AI key pulled from Google Drive (`mykeep_ai_key.enc.json`),
 * either on a fresh phone (`IMPORT`) or when another device uploaded a newer key (`UPDATE`).
 * Same card on the web (`AiSyncUnlockCard` in `web/src/ui/AiScreen.tsx`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSyncUnlockCard(
    keys: AiKeyStore,
    envelope: AiKeySyncEnvelope,
    mode: AiSyncUnlockMode,
    syncActions: AiSyncActions = AiSyncActions(),
    onMessage: (String) -> Unit = {},
    onDone: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val whenLabel = remember(envelope.updatedAt) {
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date(envelope.updatedAt))
    }
    val sourceLine = if (envelope.updatedBy.isNotBlank()) {
        "${envelope.provider.label} · synced from ${envelope.updatedBy} ($whenLabel)"
    } else {
        "${envelope.provider.label} · synced $whenLabel"
    }

    fun submit() {
        if (pw.isEmpty() || busy) return
        scope.launch {
            busy = true
            error = null
            val payload = withContext(Dispatchers.Default) { AiKeySyncCrypto.open(envelope, pw) }
            if (payload == null) {
                busy = false
                error = "Wrong AI sync passphrase. Try again, or add your key again to overwrite the synced copy."
                return@launch
            }
            if (!AiKeyStore.isDeviceSecure(context)) {
                busy = false
                error = "Set a screen lock (PIN, pattern or password) on this phone first. MyKeep needs it to protect your key."
                return@launch
            }
            aiAuthenticate(
                context,
                "Protect your synced AI key",
                onSuccess = {
                    busy = false
                    if (keys.importFromSyncPayload(payload, envelope)) {
                        syncActions.onApplySerperKey(payload.serperKey)
                        pw = ""
                        onMessage(
                            if (mode == AiSyncUnlockMode.IMPORT) {
                                "${envelope.provider.label} key unlocked and synced to this phone"
                            } else {
                                "Updated ${envelope.provider.label} key from Google Drive"
                            },
                        )
                        onDone()
                    } else {
                        error = "This phone couldn't protect the key. Check that a screen lock is set, then try again."
                    }
                },
                onError = { msg ->
                    busy = false
                    error = msg
                },
            )
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag(if (mode == AiSyncUnlockMode.IMPORT) "ai_sync_import" else "ai_sync_update_banner"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.CloudDone, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    if (mode == AiSyncUnlockMode.IMPORT) "Unlock your synced AI key" else "Newer synced AI key available",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                "$sourceLine. Enter your AI sync passphrase to decrypt and ${if (mode == AiSyncUnlockMode.IMPORT) "enable AI on this phone" else "apply the updated key"}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = pw,
                onValueChange = { pw = it; error = null },
                label = { Text("AI sync passphrase") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(if (mode == AiSyncUnlockMode.IMPORT) "ai_sync_import_password" else "ai_sync_update_password"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { submit() },
                    enabled = pw.isNotEmpty() && !busy,
                    modifier = Modifier.testTag(if (mode == AiSyncUnlockMode.IMPORT) "ai_sync_import_submit" else "ai_sync_update_submit"),
                ) {
                    Text(
                        when {
                            busy -> "Unlocking…"
                            mode == AiSyncUnlockMode.IMPORT -> "Unlock & import"
                            else -> "Unlock & apply"
                        },
                    )
                }
                if (mode == AiSyncUnlockMode.UPDATE) {
                    TextButton(
                        onClick = { keys.dismissRemoteEnvelope(envelope.updatedAt) },
                        modifier = Modifier.testTag("ai_sync_update_dismiss"),
                    ) { Text("Dismiss") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (mode == AiSyncUnlockMode.IMPORT) {
                Text(
                    "End-to-end encrypted (Argon2id + AES-256-GCM) in your Google Drive AppData.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { confirmRemove = true },
                    modifier = Modifier.testTag("ai_sync_import_delete"),
                ) { Text("Forgot passphrase? Delete synced copy") }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Delete synced AI key from Google Drive?") },
            text = { Text("This removes the encrypted AI key file from Google Drive. Devices that already have a local key aren't affected, and you can paste your API key below to set up a new passphrase.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        scope.launch {
                            val (_, msg) = syncActions.onDeleteRemoteKey()
                            onMessage(msg)
                        }
                    },
                ) { Text("Delete from Drive", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun AiUnlockCard(keys: AiKeyStore, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by keys.state.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    Card(modifier.fillMaxWidth().testTag("ai_unlock")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your ${state.provider?.label ?: "AI"} key is locked.", style = MaterialTheme.typography.titleMedium)
            Text("Unlock it with your fingerprint, face or screen lock. It locks again after ${state.idleMinutes} minutes without use.", style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = {
                    error = null
                    aiAuthenticate(context, "Unlock your AI key", onSuccess = {
                        if (!keys.unlock()) error = "Couldn't open the key. If you changed your screen lock, delete the key in AI settings and add it again."
                    }, onError = { error = it })
                },
                modifier = Modifier.testTag("ai_unlock_button"),
            ) { Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.size(8.dp)); Text("Unlock") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

// ---------------- Setup ----------------
@Composable
fun AiSetup(
    keys: AiKeyStore,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
    syncActions: AiSyncActions = AiSyncActions(),
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by keys.state.collectAsState()
    var provider by rememberSaveable { mutableStateOf(AiProvider.GEMINI) }
    var key by remember { mutableStateOf("") }
    var model by rememberSaveable(provider) { mutableStateOf(provider.defaultModel) }
    var models by remember(provider) { mutableStateOf<List<String>>(emptyList()) }
    var test by remember(provider) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var providerMenu by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    var syncOptIn by remember { mutableStateOf(state.syncEnabled) }
    var syncPw by remember { mutableStateOf("") }
    var syncPw2 by remember { mutableStateOf("") }
    val secure = remember { AiKeyStore.isDeviceSecure(context) }
    val importable = if (onCancel == null && state.hasImportableRemote) state.remoteSyncEnvelope else null
    val syncPwError = when {
        !syncOptIn -> null
        syncPw.isNotEmpty() && syncPw.length < AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH ->
            "Use at least ${AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH} characters for your AI sync passphrase."
        syncPw2.isNotEmpty() && syncPw != syncPw2 -> "The passphrases don't match."
        else -> null
    }
    val syncReady = !syncOptIn || (syncPw.length >= AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH && syncPw == syncPw2)

    suspend fun runTest(): Boolean {
        busy = true
        val r = AiProviders.testKey(provider, key.trim())
        busy = false
        return when (r) {
            is AiProviders.KeyTest.Ok -> { models = r.models; test = true to "The key works." + if (r.models.isNotEmpty()) " ${r.models.size} models available." else ""; true }
            is AiProviders.KeyTest.Failed -> { test = false to r.reason; false }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("ai_setup"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (onCancel == null) {
            Text(
                "MyKeep's AI features are optional. Bring your own key from Google, OpenAI or Anthropic and you get an assistant that understands requests in any language: it finds notes, answers questions about them, writes lists, sets reminders, tags and tidies up. Inside a note, ✨ summarises, translates, fixes grammar, pulls out to-dos and reads text from photos.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (importable != null) {
            AiSyncUnlockCard(
                keys = keys,
                envelope = importable,
                mode = AiSyncUnlockMode.IMPORT,
                syncActions = syncActions,
                onMessage = onMessage,
                onDone = onSaved,
            )
            Text(
                "Or add a different key below:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth().testTag("ai_provider")) { Text("Service: ${provider.label}") }
            DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                AiProvider.entries.forEach { p -> DropdownMenuItem(text = { Text(p.label) }, onClick = { provider = p; providerMenu = false }) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyUrl))) } }, modifier = Modifier.testTag("ai_get_key")) {
                Icon(Icons.Default.Key, null); Spacer(Modifier.size(6.dp)); Text(if (provider == AiProvider.GEMINI) "Get a free key" else "Get a key")
            }
            Text(
                if (provider == AiProvider.GEMINI) "Sign in to Google AI Studio and tap Create API key. It's free." else "Paid by use on your own account.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = key, onValueChange = { key = it; test = null }, label = { Text("API key") }, placeholder = { Text(provider.keyHint) },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag("ai_key"),
        )
        Box {
            OutlinedTextField(
                value = model, onValueChange = { model = it }, label = { Text("Model") }, singleLine = true,
                trailingIcon = { TextButton(onClick = { modelMenu = true }) { Text("Pick") } },
                modifier = Modifier.fillMaxWidth().testTag("ai_model"),
            )
            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                (provider.models + models).distinct().take(40).forEach { m -> DropdownMenuItem(text = { Text(m) }, onClick = { model = m; modelMenu = false }) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { runTest() } }, enabled = key.trim().length >= 10 && !busy, modifier = Modifier.testTag("ai_test")) {
                Text(if (busy) "Checking…" else "Test key")
            }
            test?.let { (ok, text) ->
                Text((if (ok) "✓ " else "") + text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).testTag("ai_test_result"))
            }
        }
        Text("Protect the key", style = MaterialTheme.typography.titleSmall)
        Text(
            "The key is encrypted with a key that never leaves this phone, and opens only with your fingerprint, face or screen lock. By default it stays only on this phone and locks itself after a while without use. On the web, MyKeep uses a password instead.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { syncOptIn = !syncOptIn },
        ) {
            Checkbox(
                checked = syncOptIn,
                onCheckedChange = { syncOptIn = it },
                modifier = Modifier.testTag("ai_sync_optin"),
            )
            Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Sync AI key across my devices (end-to-end encrypted)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    "Optional. Encrypts your AI key, backup key, model, effort settings & Google Images key with a passphrase (8+ chars) into a separate file in your private Google Drive AppData folder — never in notes or exports. Use the same passphrase on MyKeep Web.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (syncOptIn) {
            OutlinedTextField(
                value = syncPw,
                onValueChange = { syncPw = it },
                label = { Text("AI sync passphrase (8+ characters)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("ai_sync_new_passphrase"),
            )
            OutlinedTextField(
                value = syncPw2,
                onValueChange = { syncPw2 = it },
                label = { Text("Repeat AI sync passphrase") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("ai_sync_new_passphrase2"),
            )
            syncPwError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (!secure) {
            Text("Set a screen lock (PIN, pattern or password) on this phone first. MyKeep needs it to protect your key.", color = MaterialTheme.colorScheme.error)
        }
        if (provider == AiProvider.GEMINI) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Info, null, modifier = Modifier.size(18.dp))
                    Text("With a free Gemini key, Google may use what you send to improve its products. Use a paid (billing-enabled) key if your notes are sensitive. Locked notes are never sent.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        var saveError by remember { mutableStateOf<String?>(null) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
            onCancel?.let { TextButton(onClick = it) { Text("Cancel") } }
            Button(
                onClick = {
                    scope.launch {
                        saveError = null
                        if (test?.first != true && !runTest()) return@launch
                        aiAuthenticate(context, "Protect your AI key", onSuccess = {
                            if (keys.save(provider, model, key)) {
                                if (models.isNotEmpty()) keys.setModels(models)
                                val pushPass = if (syncOptIn) syncPw else null
                                key = ""
                                syncPw = ""
                                syncPw2 = ""
                                if (pushPass != null) {
                                    scope.launch {
                                        val (_, msg) = syncActions.onPushSyncedKey(pushPass)
                                        onMessage(msg)
                                        onSaved()
                                    }
                                } else {
                                    onSaved()
                                }
                            } else {
                                saveError = "This phone couldn't protect the key. Check that a screen lock is set, then try again."
                            }
                        }, onError = { saveError = it })
                    }
                },
                enabled = secure && key.trim().length >= 10 && syncReady && !busy,
                modifier = Modifier.testTag("ai_save"),
            ) { Text("Save key") }
        }
        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

// ---------------- Settings ----------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiKeySyncSettingsSection(
    keys: AiKeyStore,
    syncActions: AiSyncActions,
    onMessage: (String) -> Unit,
) {
    val state by keys.state.collectAsState()
    val scope = rememberCoroutineScope()
    var askPass by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var confirmRemoveDrive by remember { mutableStateOf(false) }

    val statusText = when {
        state.pendingRemoteDelete -> "Queued removal from Google Drive on your next sync."
        state.syncEnabled -> when {
            state.pendingSyncUpload != null -> "On · encrypted update queued (will upload on your next Google Drive sync)."
            state.lastKeySyncedAt > 0L -> {
                val formatted = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(state.lastKeySyncedAt))
                "On · end-to-end encrypted in Google Drive (synced $formatted)."
            }
            else -> "On · end-to-end encrypted in Google Drive."
        }
        else -> "Off · kept on this phone only."
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_sync_settings")) {
        Text("Encrypted AI key sync", style = MaterialTheme.typography.labelLarge)
        Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.hasNewerRemote) {
            state.remoteSyncEnvelope?.let { env ->
                AiSyncUnlockCard(
                    keys = keys,
                    envelope = env,
                    mode = AiSyncUnlockMode.UPDATE,
                    syncActions = syncActions,
                    onMessage = onMessage,
                )
            }
        }
        if (!askPass) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!state.syncEnabled) {
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = {
                            err = null
                            if (!state.unlocked) {
                                err = "Unlock your AI key first, then enable encrypted sync."
                            } else {
                                askPass = true
                            }
                        },
                        modifier = Modifier.testTag("ai_sync_enable"),
                    ) {
                        Icon(Icons.Default.CloudUpload, null, Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (busy) "Syncing…" else "Enable encrypted sync")
                    }
                } else {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            err = null
                            if (!state.unlocked) {
                                err = "Unlock your AI key first to push an update to Google Drive."
                            } else {
                                askPass = true
                            }
                        },
                        modifier = Modifier.testTag("ai_sync_push"),
                    ) {
                        Icon(Icons.Default.Sync, null, Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (busy) "Syncing…" else "Push latest to Drive")
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { confirmRemoveDrive = true },
                        modifier = Modifier.testTag("ai_sync_remove_drive"),
                    ) { Text("Turn off & remove from Drive") }
                }
            }
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter your AI sync passphrase (at least ${AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH} characters). MyKeep encrypts your key, backup key, model, effort settings & Google Images key before uploading to Google Drive.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = pw,
                        onValueChange = { pw = it; err = null },
                        label = { Text("AI sync passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().testTag("ai_sync_passphrase"),
                    )
                    OutlinedTextField(
                        value = pw2,
                        onValueChange = { pw2 = it; err = null },
                        label = { Text("Repeat passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().testTag("ai_sync_passphrase2"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { askPass = false; pw = ""; pw2 = ""; err = null }) { Text("Cancel") }
                        Button(
                            enabled = !busy && pw.length >= AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH && pw == pw2,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    err = null
                                    val (ok, msg) = syncActions.onPushSyncedKey(pw)
                                    busy = false
                                    if (ok) {
                                        askPass = false
                                        pw = ""
                                        pw2 = ""
                                        onMessage(msg)
                                    } else {
                                        err = msg
                                    }
                                }
                            },
                            modifier = Modifier.testTag("ai_sync_passphrase_confirm"),
                        ) { Text(if (busy) "Encrypting…" else "Encrypt & sync") }
                    }
                }
            }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }

    if (confirmRemoveDrive) {
        AlertDialog(
            onDismissRequest = { confirmRemoveDrive = false },
            title = { Text("Turn off AI key sync?") },
            text = { Text("This removes the encrypted AI key file from Google Drive. Your AI key stays saved on this phone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemoveDrive = false
                        scope.launch {
                            busy = true
                            val (ok, msg) = syncActions.onDeleteRemoteKey()
                            busy = false
                            if (ok) onMessage(msg) else err = msg
                        }
                    },
                ) { Text("Turn off & remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveDrive = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiSettingsDialog(
    keys: AiKeyStore,
    syncActions: AiSyncActions = AiSyncActions(),
    onMessage: (String) -> Unit = {},
    onClose: () -> Unit,
    onDeleted: (String) -> Unit,
) {
    val state by keys.state.collectAsState()
    val scope = rememberCoroutineScope()
    var replace by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleteFromDrive by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(state.model) }
    val hasCloudCopy = state.syncEnabled || state.remoteSyncEnvelope != null
    if (replace) {
        AlertDialog(
            onDismissRequest = onClose, confirmButton = {}, title = { Text("Change AI key") },
            text = {
                AiSetup(
                    keys = keys,
                    onSaved = onClose,
                    onCancel = onClose,
                    syncActions = syncActions,
                    onMessage = onMessage,
                    modifier = Modifier.height(520.dp),
                )
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { keys.setModel(model); onClose() },
        confirmButton = { TextButton(onClick = { keys.setModel(model); onClose() }) { Text("Done") } },
        title = { Text("AI settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("ai_settings_dialog"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${state.provider?.label} key, saved ${java.text.DateFormat.getDateInstance().format(java.util.Date(state.savedAt))}. ${if (state.unlocked) "Unlocked now." else "Locked."}")
                // Key actions first, so they're in view without scrolling to the end of the dialog.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { replace = true }, modifier = Modifier.testTag("ai_change_key")) { Text("Change key") }
                    if (state.unlocked) OutlinedButton(onClick = { keys.lock() }) { Text("Lock now") }
                    OutlinedButton(
                        onClick = { deleteFromDrive = false; confirmDelete = true },
                        modifier = Modifier.testTag("ai_delete_key"),
                    ) { Text("Delete key", color = MaterialTheme.colorScheme.error) }
                }
                state.provider?.let { p -> ModelPicker(keys, p, model, onPick = { model = it; keys.setModel(it) }) }
                state.provider?.let { p -> EffortField(keys, p, model.trim().ifEmpty { p.defaultModel }) }
                state.provider?.let { p -> BackupKeyField(keys, p) }
                Text("Lock after this long without use", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 15, 30, 60, 240).forEach { m ->
                        FilterChip(
                            selected = state.idleMinutes == m, onClick = { keys.setIdleMinutes(m) },
                            label = { Text(if (m < 60) "$m min" else "${m / 60} h") },
                        )
                    }
                }
                AiKeySyncSettingsSection(keys, syncActions, onMessage)
                AiUsageSettingsSection(state.provider)
                if (state.savedPrompts.isNotEmpty()) {
                    Text("Saved prompts (tap to remove)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.savedPrompts.forEach { p ->
                            InputChip(selected = false, onClick = { keys.removePrompt(p) }, label = { Text(p, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
                        }
                    }
                }
                WishList(state.wishes, onRemove = keys::removeWish, onClear = keys::clearWishes)
                Text("Locked notes are never sent to the AI. Other notes are sent only when you ask the assistant something, and only the parts it needs.", style = MaterialTheme.typography.bodySmall)
            }
        },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete the AI key?") },
            text = {
                if (hasCloudCopy) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_delete_dialog")) {
                        Text("Choose where to remove your AI key. Your notes aren't affected.")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = !deleteFromDrive,
                                onClick = { deleteFromDrive = false },
                                label = { Text("This phone only") },
                                modifier = Modifier.testTag("ai_delete_local_only"),
                            )
                            FilterChip(
                                selected = deleteFromDrive,
                                onClick = { deleteFromDrive = true },
                                label = { Text("This phone & Google Drive") },
                                modifier = Modifier.testTag("ai_delete_include_drive"),
                            )
                        }
                    }
                } else {
                    Text("AI features will be hidden until you add a key again. Your notes aren't affected.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        keys.delete()
                        confirmDelete = false
                        if (hasCloudCopy && deleteFromDrive) {
                            scope.launch {
                                val (_, msg) = syncActions.onDeleteRemoteKey()
                                onDeleted(msg)
                            }
                        } else if (hasCloudCopy) {
                            keys.disableSyncLocal()
                            onDeleted("AI key removed from this phone only (encrypted Google Drive copy kept)")
                        } else {
                            onDeleted("AI key deleted")
                        }
                        onClose()
                    },
                    modifier = Modifier.testTag("ai_delete_confirm"),
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/**
 * An optional second key for the same service, used when the main key runs out of credits or quota
 * (say a free Gemini key from a second AI Studio project, next to a paid one). Encrypted like the
 * main key, kept only on this phone.
 */
@Composable
private fun BackupKeyField(keys: AiKeyStore, provider: AiProvider) {
    val state by keys.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("ai_backup_key")) {
        Text("Backup key", style = MaterialTheme.typography.labelLarge)
        if (state.hasBackup) {
            Text("A backup ${provider.label} key is saved. If your main key runs out of credits or quota, it answers instead and the reply says so.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { keys.removeBackup() }, modifier = Modifier.testTag("ai_backup_remove")) { Text("Remove backup key") }
        } else {
            Text(
                "Optional. A second ${provider.label} key" + (if (provider == AiProvider.GEMINI) " from a separate AI Studio project without billing (free)" else "") +
                    ", used only when your main key runs out of credits or quota.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = key, onValueChange = { key = it; error = null }, label = { Text("Backup API key") }, placeholder = { Text(provider.keyHint) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().testTag("ai_backup_input"),
            )
            OutlinedButton(
                enabled = key.trim().length > 10 && !busy,
                onClick = {
                    scope.launch {
                        busy = true; error = null
                        when (val t = AiProviders.testKey(provider, key.trim())) {
                            is AiProviders.KeyTest.Failed -> { error = t.reason; busy = false }
                            is AiProviders.KeyTest.Ok -> aiAuthenticate(context, "Protect your backup AI key", onSuccess = {
                                busy = false
                                if (keys.saveBackup(key)) key = "" else error = "This phone couldn't protect the key. Check that a screen lock is set, then try again."
                            }, onError = { error = it; busy = false })
                        }
                    }
                },
                modifier = Modifier.testTag("ai_backup_save"),
            ) { Text(if (busy) "Checking…" else "Save backup key") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/**
 * The Model menu: every chat model the saved key can use, listed live from the service (like
 * `client.models.list()`) and cached for a day, with Refresh and a typed name for anything else.
 * Same as ModelPicker in web/src/ui/AiScreen.tsx.
 */
@Composable
private fun ModelPicker(keys: AiKeyStore, provider: AiProvider, model: String, onPick: (String) -> Unit) {
    val state by keys.state.collectAsState()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = model.trim().ifEmpty { provider.defaultModel }
    val listed = state.models.ifEmpty { provider.models }
    val options = if (current in listed) listed else listOf(current) + listed

    fun refresh() {
        val cfg = keys.config() ?: run { error = "Unlock the assistant to list your models."; return }
        if (cfg.provider != provider) return
        scope.launch {
            loading = true; error = null
            when (val r = AiProviders.testKey(provider, cfg.apiKey)) {
                is AiProviders.KeyTest.Ok -> if (r.models.isEmpty()) error = "The service listed no chat models for this key." else keys.setModels(r.models)
                is AiProviders.KeyTest.Failed -> error = r.reason
            }
            loading = false
        }
    }
    LaunchedEffect(provider, state.unlocked) {
        if (state.unlocked && (state.models.isEmpty() || System.currentTimeMillis() - state.modelsAt > 24 * 60 * 60 * 1000L)) refresh()
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Model", style = MaterialTheme.typography.labelLarge)
        if (typing) {
            OutlinedTextField(
                value = typed, onValueChange = { typed = it }, label = { Text("Model name") }, singleLine = true,
                trailingIcon = { TextButton(onClick = { if (typed.isNotBlank()) onPick(typed.trim()); typing = false }) { Text("Use") } },
                modifier = Modifier.fillMaxWidth().testTag("ai_model_typed"),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("ai_settings_model")) { Text(current, Modifier.weight(1f)); Text("▾") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                        options.forEach { m -> DropdownMenuItem(text = { Text(m) }, onClick = { onPick(m); open = false }) }
                        DropdownMenuItem(text = { Text("Other (type a name)…") }, onClick = { typed = current; typing = true; open = false }, modifier = Modifier.testTag("ai_model_other"))
                    }
                }
                IconButton(onClick = { refresh() }, enabled = !loading, modifier = Modifier.testTag("ai_models_refresh")) { Icon(Icons.Default.Refresh, "Refresh the model list") }
            }
        }
        Text(
            when {
                loading -> "Listing the models your key can use…"
                error != null -> error!!
                state.models.isNotEmpty() -> "${state.models.size} models from your key, updated ${android.text.format.DateUtils.getRelativeTimeSpanString(state.modelsAt)}."
                else -> "Suggested models. Unlock the assistant to list every model your key can use."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (error != null && !loading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("ai_models_status"),
        )
    }
}

/**
 * Thinking effort for the model in the Model box. The choices are built for that model: from the
 * provider when the key is unlocked (Claude lists the levels each model takes; Gemini says whether
 * it thinks at all), otherwise from the providers' documented tables. Hidden for models that don't think.
 */
@Composable
private fun EffortField(keys: AiKeyStore, provider: AiProvider, model: String) {
    val state by keys.state.collectAsState()
    var info by remember(provider, model) { mutableStateOf(AiEffort.staticEffort(provider, model)) }
    var checking by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(provider, model, state.unlocked) {
        info = AiEffort.staticEffort(provider, model)
        val cfg = if (state.unlocked) keys.config() else null
        if (cfg == null || cfg.provider != provider) return@LaunchedEffect
        delay(400)
        checking = true
        try { info = AiEffort.fetchEffort(provider, cfg.apiKey, model) } finally { checking = false }
    }
    val current = info
    if (current == null) {
        Text(if (checking) "Checking this model…" else "This model has no thinking effort setting.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("ai_effort_none"))
        return
    }
    val saved = state.efforts[AiKeyStore.effortKey(provider, model)]?.takeIf { s -> current.options.any { it.value == s } }
    val defaultLabel = current.options.firstOrNull { it.value == current.default }?.label ?: current.default
    val shown = saved?.let { s -> current.options.first { it.value == s }.label } ?: "Default for this model: $defaultLabel"
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Thinking effort", style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("ai_effort")) { Text(shown, Modifier.weight(1f)); Text("▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("Default for this model: $defaultLabel") }, onClick = { keys.setEffort(provider, model, ""); open = false })
                current.options.forEach { o ->
                    DropdownMenuItem(text = { Text(o.label) }, onClick = { keys.setEffort(provider, model, o.value); open = false }, modifier = Modifier.testTag("ai_effort_${o.value}"))
                }
            }
        }
        Text(
            if (checking) "Checking what this model supports…" else "More thinking can give better answers but takes longer and uses more of your quota.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------------- Chat ----------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiChat(
    controller: AiAssistantController,
    keys: AiKeyStore,
    notes: List<NoteWithDetails>,
    onOpenNote: (String) -> Unit,
    onMessage: (String) -> Unit,
    onWriteJournal: (String) -> Unit,
    vault: AiVaultAccess,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chat by controller.state.collectAsState()
    val keyState by keys.state.collectAsState()
    var text by rememberSaveable { mutableStateOf(controller.takeDraft()) }
    var showLibraryEditor by rememberSaveable { mutableStateOf(false) }
    if (showLibraryEditor) PromptLibraryEditor(store = PromptLibraryStore.get(context), onMessage = onMessage, onClose = { showLibraryEditor = false })
    val images = remember { mutableStateListOf<AiImage>() }
    val listState = rememberLazyListState()
    val byId = remember(notes) { notes.associateBy { it.note.id } }
    LaunchedEffect(chat.entries.size, chat.busy, chat.pending) { if (chat.entries.isNotEmpty()) listState.animateScrollToItem(chat.entries.size + if (chat.pending != null) 2 else 1) }

    fun addImage(load: () -> AiImage?) {
        scope.launch {
            val img = withContext(Dispatchers.IO) { load() }
            if (img == null) onMessage("Couldn't read that image") else if (images.size < 4) images += img
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { u -> addImage { AiImages.fromUri(context, u) } } }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val f = cameraFile
        cameraFile = null
        if (saved && f != null) addImage { AiImages.fromFile(f.absolutePath).also { f.delete() } } else f?.delete()
    }
    // Dictate: the system speech dialog, in the phone's language; the words go into the message box.
    val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (r.resultCode == android.app.Activity.RESULT_OK && !said.isNullOrEmpty()) text = if (text.isBlank()) said else text.trimEnd() + " " + said
    }
    // Voice conversation: listen for one request, send it, read the answer aloud, listen again.
    // Same as the web's; it stops when turned off or when the speech dialog is cancelled.
    var voice by remember { mutableStateOf(false) }
    var spokenUpTo by remember { mutableStateOf(chat.entries.lastOrNull()?.id ?: 0L) }
    var listenAgain by remember { mutableStateOf(0) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val tts = remember { mutableStateOf<android.speech.tts.TextToSpeech?>(null) }
    val voiceListen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (voice && r.resultCode == android.app.Activity.RESULT_OK && !said.isNullOrEmpty()) controller.send(said) else voice = false
    }
    fun listenForVoice() {
        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Talk to MyKeep")
        }
        runCatching { voiceListen.launch(intent) }.onFailure { voice = false; onMessage("Speech recognition isn't available on this phone") }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { tts.value?.run { stop(); shutdown() }; tts.value = null }
    }
    LaunchedEffect(voice) {
        if (!voice) { tts.value?.stop(); return@LaunchedEffect }
        spokenUpTo = chat.entries.lastOrNull()?.id ?: 0L
        if (tts.value == null) {
            tts.value = android.speech.tts.TextToSpeech(context) { }.apply {
                setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) { mainHandler.post { listenAgain++ } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { mainHandler.post { listenAgain++ } }
                })
            }
        }
        listenForVoice()
    }
    LaunchedEffect(listenAgain) { if (voice && listenAgain > 0) listenForVoice() }
    LaunchedEffect(chat.entries.size, chat.busy, voice) {
        val last = chat.entries.lastOrNull()
        if (!voice || chat.busy != null || last == null || last is ChatEntry.User || last.id <= spokenUpTo) return@LaunchedEffect
        spokenUpTo = last.id
        val words = AiAgent.speakable(when (last) { is ChatEntry.Ai -> last.text; is ChatEntry.Error -> last.text; else -> "" }).ifEmpty { "Done." }
        val engine = tts.value
        if (engine == null || engine.speak(words, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "ai-${last.id}") != android.speech.tts.TextToSpeech.SUCCESS) listenAgain++
    }

    fun submit(t: String = text) {
        if (t.isBlank() && images.isEmpty()) return
        controller.send(t, images.toList())
        text = ""
        images.clear()
    }

    Column(Modifier.fillMaxSize().imePadding().testTag("ai_chat")) {
        LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                chat.context?.let { c ->
                    InputChip(selected = true, onClick = { controller.setContext(null) }, label = { Text("About: ${c.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Stop using this note", Modifier.size(16.dp)) })
                }
                if (chat.entries.isEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Ask in any language. I can search your notes, answer questions about them, create notes and checklists, set reminders, tag, pin, archive, merge, split and tidy up. I ask before big changes, and every change can be undone.")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AiAgent.STARTER_PROMPTS.forEach { p -> AssistChip(onClick = { submit(p) }, label = { Text(p) }) }
                            }
                        }
                    }
                    // Prompted journaling: today's question, written up as a journal note in one tap. Same card on the web.
                    val question = remember { AiAgent.journalQuestion() }
                    Card(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("ai_journal")) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Today's journal question", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text(question, style = MaterialTheme.typography.bodyLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { onWriteJournal(question) }, modifier = Modifier.testTag("ai_journal_write")) { Text("Write it") }
                                TextButton(onClick = { submit("Reflect gently on my journal notes from the past week: mood, themes and one small suggestion") }) { Text("Reflect on my week") }
                            }
                        }
                    }
                }
            }
            items(chat.entries, key = { it.id }) { e ->
                ChatBubble(e, byId, onOpenNote, onUndo = { entry -> controller.undo(entry) { onMessage("AI changes undone") } }, selected = chat.selected, onSelect = controller::setSelected, onRetry = { controller.send(it) }, busy = chat.busy != null)
            }
            chat.pending?.let { p -> item(key = "approval") { ApprovalCard(p.approval, onAnswer = controller::answer) } }
            item {
                chat.busy?.takeIf { chat.pending == null }?.let { step ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_busy")) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(step, modifier = Modifier.weight(1f, fill = false))
                        TextButton(onClick = { controller.stop() }) { Text("Stop") }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (chat.selected.isNotEmpty()) {
                // Quick follow-ups for the ticked notes; the same chips on the web.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("ai_selection")) {
                    InputChip(
                        selected = true, onClick = controller::clearSelected,
                        label = { Text("${chat.selected.size} note${if (chat.selected.size > 1) "s" else ""} selected") },
                        trailingIcon = { Icon(Icons.Default.Close, "Clear the selection", Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("ai_selection_clear"),
                    )
                    AiAgent.SELECTION_PROMPTS.forEach { p -> AssistChip(onClick = { submit(p) }, enabled = chat.busy == null, label = { Text(p) }) }
                }
            }
            IncludeLockedChip(chat.includeLocked, keyState.provider?.label ?: "the AI provider", vault, onChange = controller::setIncludeLocked)
            if (keyState.savedPrompts.isNotEmpty()) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(keyState.savedPrompts) { p -> AssistChip(onClick = { submit(p) }, label = { Text(p, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) }) }
                }
            }
            if (images.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    images.forEachIndexed { i, _ -> InputChip(selected = false, onClick = { images.removeAt(i) }, label = { Text("Photo ${i + 1}") }, trailingIcon = { Icon(Icons.Default.Close, "Remove photo", Modifier.size(16.dp)) }) }
                }
            }
            // The composer is one card: the message on top, its tools beneath, Send on the right (same on the web).
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, placeholder = { Text("Ask or tell MyKeep anything…") },
                maxLines = 5, modifier = Modifier.fillMaxWidth().testTag("ai_input"),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              // The tools wrap onto a second line on narrow phones so Send always keeps its room.
              FlowRow(Modifier.weight(1f), itemVerticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Add a photo")
                }
                IconButton(onClick = {
                    val f = AiImages.cameraFile(context)
                    cameraFile = f
                    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                    runCatching { takePhoto.launch(uri) }.onFailure { cameraFile = null; onMessage("No camera app found") }
                }, modifier = Modifier.testTag("ai_camera")) { Icon(Icons.Default.CameraAlt, contentDescription = "Take a photo") }
                IconButton(onClick = {
                    val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Ask or tell MyKeep anything")
                    }
                    runCatching { dictate.launch(intent) }.onFailure { onMessage("Speech recognition isn't available on this phone") }
                }, modifier = Modifier.testTag("ai_mic")) { Icon(Icons.Default.Mic, contentDescription = "Dictate") }
                IconButton(onClick = { voice = !voice }, modifier = Modifier.testTag("ai_voice")) {
                    Icon(
                        if (voice) Icons.Default.RecordVoiceOver else Icons.Default.VolumeUp,
                        contentDescription = if (voice) "Stop voice conversation" else "Voice conversation",
                        tint = if (voice) MaterialTheme.colorScheme.primary else androidx.compose.material3.LocalContentColor.current,
                    )
                }
                // Prompt library: pick a group, then a preset; it goes into the box and is sent.
                Box {
                    var presetsOpen by remember { mutableStateOf(false) }
                    var presetGroup by remember { mutableStateOf<String?>(null) }
                    val libraryStore = remember { PromptLibraryStore.get(context) }
                    val library by libraryStore.state.collectAsState()
                    var presetQuery by remember { mutableStateOf("") }
                    val uses = remember(presetsOpen) { PresetUses.all(context) }
                    val all = remember(library, uses) { PromptLibrary.resolve(library).filter { it.prompts.isNotEmpty() }.map { g -> g.copy(prompts = PresetUses.byUse(g.prompts, uses) { it.text }) } }
                    // Presets that fit the note the assistant was opened from come first.
                    val fit = AiActions.contextGroups(chat.context?.let { byId[it.noteId]?.note?.noteType })
                    val suggested = AiActions.ALL.filter { it.group in fit }.map { it.preset }.distinct().map { LibraryPrompt(it, builtIn = true) }
                    val groups = if (suggested.isEmpty()) all else listOf(LibraryGroup("suggested", "For this note", true, suggested, 0)) + all
                    fun pick(p: String) {
                        presetsOpen = false
                        PresetUses.note(context, p)
                        if (AiAgent.needsCompletion(p)) text = p.dropLast(1) else { text = p; submit(p) }
                    }
                    IconButton(onClick = { presetGroup = null; presetQuery = ""; presetsOpen = true }, modifier = Modifier.testTag("ai_presets")) {
                        Icon(Icons.Default.TipsAndUpdates, contentDescription = "Prompt library")
                    }
                    DropdownMenu(
                        expanded = presetsOpen, onDismissRequest = { presetsOpen = false },
                        modifier = Modifier.widthIn(max = 340.dp).testTag("ai_presets_menu"),
                    ) {
                        val open = groups.firstOrNull { it.id == presetGroup }
                        if (open == null) {
                            Text("Prompt library", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            OutlinedTextField(
                                value = presetQuery, onValueChange = { presetQuery = it }, placeholder = { Text("Search presets") }, singleLine = true,
                                modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth().testTag("ai_presets_search"),
                            )
                            if (presetQuery.isNotBlank()) {
                                val found = PresetUses.search(all, presetQuery)
                                found.forEach { p -> DropdownMenuItem(text = { Text(p.text) }, enabled = chat.busy == null, onClick = { pick(p.text) }, modifier = Modifier.testTag("ai_preset")) }
                                if (found.isEmpty()) Text("No preset matches.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            } else groups.forEach { g ->
                                DropdownMenuItem(text = { Text(g.name) }, onClick = { presetGroup = g.id },
                                    trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) })
                            }
                            if (groups.isEmpty()) Text("Every preset is hidden.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            androidx.compose.material3.HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Edit library", color = MaterialTheme.colorScheme.primary) },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                                onClick = { presetsOpen = false; showLibraryEditor = true },
                                modifier = Modifier.testTag("ai_presets_edit"),
                            )
                        } else {
                            DropdownMenuItem(text = { Text(open.name, style = MaterialTheme.typography.titleSmall) }, onClick = { presetGroup = null },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back to groups") })
                            open.prompts.forEach { p ->
                                DropdownMenuItem(text = { Text(p.text) }, enabled = chat.busy == null, onClick = { pick(p.text) }, modifier = Modifier.testTag("ai_preset"))
                            }
                        }
                    }
                }
                IconButton(onClick = { keys.savePrompt(text); onMessage("Prompt saved") }, enabled = text.isNotBlank()) {
                    Icon(Icons.Default.BookmarkAdd, contentDescription = "Save this prompt")
                }
                if (chat.entries.isNotEmpty()) IconButton(onClick = { controller.clear() }, modifier = Modifier.testTag("ai_new_chat")) {
                    Icon(Icons.Default.AddComment, contentDescription = "New chat")
                }
              }
                FilledIconButton(onClick = { submit() }, enabled = chat.busy == null && (text.isNotBlank() || images.isNotEmpty()), modifier = Modifier.testTag("ai_send")) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
            }
            }
        }
    }
}

/** How the assistant can reach the vault for "Include locked notes". */
data class AiVaultAccess(
    val hasPin: Boolean = false,
    val unlocked: Boolean = false,
    /** Checks the PIN and unlocks the vault; true when it worked. */
    val unlock: suspend (String) -> Boolean = { false },
)

/**
 * "Include locked notes" in the prompt box. Off by default. Turning it on shows what that means
 * for privacy and asks for the vault PIN when the vault is locked; only notes unlocked right now
 * are used. Same switch on the web.
 */
@Composable
private fun IncludeLockedChip(on: Boolean, provider: String, vault: AiVaultAccess, onChange: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var warn by remember { mutableStateOf(false) }
    var askPin by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.FilterChip(
        selected = on,
        onClick = { if (on) onChange(false) else warn = true },
        label = { Text("Include locked notes") },
        leadingIcon = { Icon(Icons.Default.Lock, null, Modifier.size(16.dp)) },
        modifier = Modifier.testTag("ai_include_locked"),
    )
    if (warn) {
        AlertDialog(
            onDismissRequest = { warn = false },
            title = { Text("Include locked notes?") },
            text = { Text("For this chat, locked notes that are unlocked right now (the vault, or a note you opened with its own password) are sent to $provider when the assistant needs them, and it can change them. Free API tiers may keep what you send and use it to improve their models, so only do this with a paid key or if you're fine with that. Changed notes stay locked.") },
            confirmButton = {
                TextButton(onClick = { warn = false; if (vault.hasPin && !vault.unlocked) askPin = true else onChange(true) }, modifier = Modifier.testTag("ai_include_locked_confirm")) { Text("Include them") }
            },
            dismissButton = { TextButton(onClick = { warn = false }) { Text("Cancel") } },
        )
    }
    if (askPin) {
        AlertDialog(
            onDismissRequest = { askPin = false; pin = "" },
            title = { Text("Unlock the vault") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pin, onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6); pinError = null }, label = { Text("Vault PIN") }, singleLine = true,
                        isError = pinError != null, supportingText = pinError?.let { { Text(it) } },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        modifier = Modifier.testTag("ai_vault_pin"),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (vault.unlock(pin)) { askPin = false; pin = ""; onChange(true) } else { pinError = "Wrong PIN"; pin = "" }
                    }
                }, enabled = pin.length >= 4) { Text("Unlock") }
            },
            dismissButton = { TextButton(onClick = { askPin = false; pin = "" }) { Text("Cancel") } },
        )
    }
}

/** Asks before a merge, split or move, or shows a plan with what can and can't be done. Same card on the web. */
@Composable
private fun ApprovalCard(a: AiApproval, onAnswer: (Boolean) -> Unit) {
    // A plan's steps can be unticked; only the ticked ones run.
    val picked = remember(a) { androidx.compose.runtime.mutableStateListOf(*a.lines.indices.map { a.pickable.getOrElse(it) { false } }.toTypedArray()) }
    val pickable = a.plan && a.pickable.any { it }
    val count = picked.count { it }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp),
        modifier = Modifier.fillMaxWidth().testTag("ai_approval"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(a.title, style = MaterialTheme.typography.titleSmall)
            a.lines.forEachIndexed { i, line ->
                if (pickable && a.pickable.getOrElse(i) { false }) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { picked[i] = !picked[i] }) {
                        androidx.compose.material3.Checkbox(checked = picked[i], onCheckedChange = { picked[i] = it }, modifier = Modifier.testTag("ai_plan_step"))
                        Text(line.removePrefix("✓ "), style = MaterialTheme.typography.bodyMedium)
                    }
                } else Text(if (a.plan) line else "• $line", style = MaterialTheme.typography.bodyMedium)
            }
            when {
                a.question -> Text("Either way, Undo puts everything back.", style = MaterialTheme.typography.bodySmall)
                pickable -> Text("Untick any step you don't want. Undo puts everything back.", style = MaterialTheme.typography.bodySmall)
                !a.plan -> Text("You can undo it afterwards.", style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { if (a.plan) { a.picked.clear(); a.picked.addAll(picked) }; onAnswer(true) },
                    enabled = !pickable || count > 0,
                    modifier = Modifier.testTag("ai_approve"),
                ) {
                    Text(a.yes ?: when {
                        pickable -> "Run ${if (count == a.lines.size) "all" else "$count"} ${if (count == 1) "step" else "steps"}"
                        a.plan -> "Run the doable steps"
                        else -> "Apply"
                    })
                }
                if (a.question) androidx.compose.material3.Button(onClick = { onAnswer(false) }, modifier = Modifier.testTag("ai_decline")) { Text(a.no ?: "Cancel") }
                else TextButton(onClick = { onAnswer(false) }, modifier = Modifier.testTag("ai_decline")) { Text(a.no ?: "Cancel") }
            }
        }
    }
}

/** Steps the assistant couldn't do, for deciding what to build next. Same list on the web. */
@Composable
private fun WishList(wishes: List<AiWish>, onRemove: (String) -> Unit, onClear: () -> Unit) {
    Text("AI wish list", style = MaterialTheme.typography.labelLarge)
    if (wishes.isEmpty()) {
        Text("Things you ask for that the assistant can't do yet show up here.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("ai_wishes_empty"))
        return
    }
    Column(Modifier.testTag("ai_wishes"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        wishes.forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(w.step, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { onRemove(w.step) }) { Icon(Icons.Default.Close, "Remove ${w.step}", Modifier.size(16.dp)) }
            }
        }
        TextButton(onClick = onClear) { Text("Clear the wish list") }
    }
}

@Composable
private fun ChatBubble(
    e: ChatEntry, notes: Map<String, NoteWithDetails>, onOpenNote: (String) -> Unit, onUndo: (ChatEntry.Ai) -> Unit,
    selected: List<String> = emptyList(), onSelect: (List<String>, Boolean) -> Unit = { _, _ -> },
    onRetry: (String) -> Unit = {}, busy: Boolean = false,
) {
    @Composable fun RetryButton(text: String) =
        TextButton(onClick = { onRetry(text) }, enabled = !busy, modifier = Modifier.testTag("ai_retry")) {
            Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text("Retry")
        }
    when (e) {
        is ChatEntry.User -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp)) {
                Text(e.text + if (e.images > 0) " · ${e.images} photo${if (e.images > 1) "s" else ""}" else "", modifier = Modifier.padding(12.dp))
            }
        }
        is ChatEntry.Error -> Column {
            Text(e.text, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("ai_error"))
            e.retry?.let { RetryButton(it) }
        }
        is ChatEntry.Ai -> Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp),
            modifier = Modifier.fillMaxWidth().testTag("ai_reply"),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(simpleMarkdown(e.text))
                if (e.usedBackupKey) Text("Your main key is out of credits or quota, so your backup key answered.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ai_used_backup"))
                e.answeredBy?.let { m ->
                    Text("Answered by $m because ${e.busyModel ?: "your model"} was busy.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ai_answered_by"))
                }
                e.effects.actions.forEach { a ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(a, style = MaterialTheme.typography.bodySmall)
                    }
                }
                val shown = e.effects.sources.take(12).mapNotNull { notes[it] }.filter { !it.note.isPrivate }
                shown.forEach { d ->
                    val on = d.note.id in selected
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = on, onCheckedChange = { onSelect(listOf(d.note.id), it) },
                            modifier = Modifier.testTag("ai_select").semantics { contentDescription = "Select ${d.note.title.ifBlank { "Untitled" }}" },
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f).clickable { onOpenNote(d.note.id) }.testTag("ai_source"),
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text(d.note.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val preview = if (d.note.noteType == NoteType.CHECKLIST) d.sortedChecklist.take(3).joinToString("  ") { (if (it.isChecked) "☑ " else "☐ ") + it.text }
                                else d.note.body.replace(Regex("\\s+"), " ").take(90)
                                Text(
                                    (if (d.note.isTrashed) "In trash · " else if (d.note.isArchived) "Archived · " else "") + preview,
                                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (shown.size > 1) {
                    val ids = shown.map { it.note.id }
                    val all = ids.all { it in selected }
                    TextButton(onClick = { onSelect(ids, !all) }, modifier = Modifier.testTag("ai_select_all")) { Text(if (all) "Clear selection" else "Select all ${ids.size}") }
                }
                e.retry?.let { RetryButton(it) }
                if (e.effects.permanent.isNotEmpty()) Text("Undo can't bring back: ${e.effects.permanent.joinToString("; ")}.", style = MaterialTheme.typography.bodySmall)
                if (e.effects.changed) {
                    if (e.undone) Text("Undone", style = MaterialTheme.typography.bodySmall)
                    else TextButton(onClick = { onUndo(e) }, modifier = Modifier.testTag("ai_undo")) {
                        Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text("Undo")
                    }
                }
            }
        }
    }
}

/** The ✨ icon used for every AI entry point. */
val AiIcon = Icons.Default.AutoAwesome

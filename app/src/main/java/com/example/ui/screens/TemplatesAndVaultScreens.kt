package com.example.ui.screens

import com.example.ui.components.FormMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.text.style.TextOverflow
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import com.example.ui.components.MyKeepModalDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.data.local.NoteTemplateEntity
import com.example.data.local.NoteType
import com.example.data.preferences.UserPreferences
import com.example.domain.KnowledgeTools
import com.example.ui.components.SnippetsManagerContent
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.NoteColorTint
import kotlinx.coroutines.launch

@Composable
fun TemplatesScreen(
    templates: List<NoteTemplateEntity>,
    onBack: () -> Unit,
    onUseTemplate: (NoteTemplateEntity) -> Unit,
    onSaveCustomTemplate: (NoteTemplateEntity) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMeetingNotes: (() -> Unit)? = null,
    snippets: List<KnowledgeTools.TextSnippet> = KnowledgeTools.BUILT_IN_SNIPPETS,
    onSaveSnippet: ((KnowledgeTools.TextSnippet) -> Unit)? = null,
    onDeleteSnippet: ((String) -> Unit)? = null,
) {
    var showNewDialog by remember { mutableStateOf(false) }
    var showNewSnippetDialog by remember { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableStateOf(0) }
    val showSnippetsTab = onSaveSnippet != null && onDeleteSnippet != null
    val isDark = LocalIsDarkTheme.current

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("templates_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        if (showSnippetsTab && activeTab == 1) "Snippets" else "Templates",
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (showSnippetsTab && activeTab == 1) showNewSnippetDialog = true
                            else showNewDialog = true
                        },
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag(if (showSnippetsTab && activeTab == 1) "create_snippet_button" else "create_template_button"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New", maxLines = 1, softWrap = false)
                    }
                }
                if (showSnippetsTab) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentWidth(Alignment.CenterHorizontally)
                            .widthIn(max = FormMaxWidth)
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = activeTab == 0,
                            onClick = { activeTab = 0 },
                            label = { Text("Templates", maxLines = 1) },
                            modifier = Modifier.testTag("templates_tab_templates"),
                        )
                        FilterChip(
                            selected = activeTab == 1,
                            onClick = { activeTab = 1 },
                            label = { Text("Snippets (${snippets.size})", maxLines = 1) },
                            modifier = Modifier.testTag("templates_tab_snippets"),
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        if (showSnippetsTab && activeTab == 1) {
            SnippetsManagerContent(
                snippets = snippets,
                onSave = onSaveSnippet,
                onDelete = onDeleteSnippet,
                showCreateDialog = showNewSnippetDialog,
                onDismissCreate = { showNewSnippetDialog = false },
                modifier = Modifier.padding(innerPadding),
            )
        } else LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .navigationBarsPadding()
                .testTag("templates_list"),
        ) {
            if (onOpenMeetingNotes != null) {
                item(key = "calendar_meeting_notes") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenMeetingNotes)
                            .testTag("template_card_calendar_meeting"),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "WORK • FROM YOUR CALENDAR",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text("Meeting Notes from Calendar", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = "Pick the current or next meeting; title, time, place, attendees and agenda are filled in.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            items(templates, key = { it.id }) { tpl ->
                val tint = NoteColorTint.fromKey(tpl.defaultColorKey)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = tint.background(isDark),
                    border = BorderStroke(1.dp, tint.border(isDark)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUseTemplate(tpl) }
                        .testTag("template_card_${tpl.id}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${tpl.category.uppercase()} • ${tpl.defaultNoteType}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(tpl.name, style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = tpl.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!tpl.isBuiltIn) {
                            IconButton(onClick = { onDeleteTemplate(tpl.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete template")
                            }
                        }
                        Button(
                            onClick = { onUseTemplate(tpl) },
                            modifier = Modifier.testTag("use_template_${tpl.id}"),
                        ) {
                            Text("Use")
                        }
                    }
                }
            }
        }
    }

    if (showNewDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        MyKeepModalDialog(
            onDismissRequest = { showNewDialog = false },
            title = { Text("New template") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Template name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_template_name_input"),
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("Short description") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Starter Markdown content") },
                        minLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_template_body_input"),
                    )
                }
            },
            dismissButton = { TextButton(onClick = { showNewDialog = false }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onSaveCustomTemplate(
                                NoteTemplateEntity(
                                    name = name.trim(),
                                    description = desc.trim().ifBlank { "Custom reusable template" },
                                    category = "Custom",
                                    defaultTitle = name.trim(),
                                    defaultBody = body,
                                    defaultNoteType = NoteType.TEXT,
                                    defaultColorKey = "DEFAULT",
                                    isBuiltIn = false,
                                )
                            )
                            showNewDialog = false
                        }
                    },
                    modifier = Modifier.testTag("save_custom_template_button"),
                ) {
                    Text("Save")
                }
            }
        )
    }
    }
}

@Composable
fun VaultSecurityScreen(
    preferences: UserPreferences,
    vaultUnlocked: Boolean,
    onBack: () -> Unit,
    onSetPin: (String) -> Unit,
    onVerifyPin: suspend (String) -> Boolean,
    onUnlockBiometric: () -> Unit,
    onLockNow: () -> Unit,
    onClearPin: () -> Unit,
    onSetBiometricEnabled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onMakeRecoveryKit: suspend () -> String? = { null },
    onRecoverVault: suspend (String, String) -> Boolean = { _, _ -> false },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pinInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }

    val canUseBiometric = remember(context) {
        val manager = BiometricManager.from(context)
        manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("vault_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Private vault", style = MaterialTheme.typography.headlineSmall)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .navigationBarsPadding()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            if (vaultUnlocked) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (vaultUnlocked) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column {
                            Text(
                                text = when {
                                    !preferences.hasVaultPin -> "Vault PIN not set"
                                    vaultUnlocked -> "Vault is Unlocked"
                                    else -> "Vault is Locked"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.testTag("vault_status_text"),
                            )
                            Text(
                                text = "Locked notes mask their contents on the Home grid until unlocked.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pinInput = it },
                        label = { Text(if (preferences.hasVaultPin) "Enter 4–6 digit PIN" else "Create 4–6 digit Vault PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_pin_input"),
                    )

                    feedback?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (!preferences.hasVaultPin) {
                            Button(
                                onClick = {
                                    if (pinInput.length < 4) {
                                        feedback = "PIN must be at least 4 digits."
                                    } else {
                                        onSetPin(pinInput)
                                        pinInput = ""
                                        feedback = "Vault PIN saved & unlocked."
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_set_pin_button"),
                            ) {
                                Text("Set vault PIN")
                            }
                        } else if (!vaultUnlocked) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ok = onVerifyPin(pinInput)
                                        if (ok) {
                                            pinInput = ""
                                            feedback = "Vault unlocked."
                                        } else {
                                            feedback = "Incorrect PIN. Please try again."
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_unlock_button"),
                            ) {
                                Text("Unlock vault")
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    onLockNow()
                                    feedback = "Vault locked."
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_lock_now_button"),
                            ) {
                                Text("Lock now")
                            }
                            TextButton(
                                onClick = {
                                    onClearPin()
                                    feedback = "Vault PIN cleared."
                                },
                                modifier = Modifier.testTag("vault_clear_pin_button"),
                            ) {
                                Text("Remove PIN", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (preferences.hasVaultPin) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Fingerprint, contentDescription = null)
                                Text("Allow biometric unlock", style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(
                                checked = preferences.biometricEnabled,
                                onCheckedChange = onSetBiometricEnabled,
                                enabled = canUseBiometric,
                            )
                        }
                        if (preferences.biometricEnabled && !vaultUnlocked && canUseBiometric) {
                            val fragmentActivity = context as? FragmentActivity
                            OutlinedButton(
                                onClick = {
                                    if (fragmentActivity != null) {
                                        val prompt = BiometricPrompt(
                                            fragmentActivity,
                                            ContextCompat.getMainExecutor(context),
                                            object : BiometricPrompt.AuthenticationCallback() {
                                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                                    onUnlockBiometric()
                                                }
                                            }
                                        )
                                        val info = BiometricPrompt.PromptInfo.Builder()
                                            .setTitle("Unlock MyKeep Vault")
                                            .setSubtitle("Verify your identity to view locked notes")
                                            .setNegativeButtonText("Use PIN")
                                            .build()
                                        prompt.authenticate(info)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Fingerprint, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Unlock with biometrics")
                            }
                        }
                    }
                }
            }
            com.example.ui.components.VaultRecoveryCard(
                hasPin = preferences.hasVaultPin,
                vaultUnlocked = vaultUnlocked,
                recoveryCreatedAt = preferences.vaultRecoveryCreatedAt,
                onMakeKit = onMakeRecoveryKit,
                onRecover = onRecoverVault,
            )
        }
    }
}

@Composable
fun VaultUnlockGateDialog(
    hasPin: Boolean,
    onSetPinAndUnlock: (String) -> Unit,
    onVerifyPin: suspend (String) -> Boolean,
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hasPin) "Unlock Private Note" else "Create Vault PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hasPin) "Enter your Vault PIN to view this locked note."
                    else "Set a 4–6 digit Vault PIN to protect locked notes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pin = it },
                    label = { Text("PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gate_pin_input"),
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("gate_pin_error"))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                onClick = {
                    if (!hasPin) {
                        if (pin.length < 4) {
                            error = "Use at least 4 digits."
                        } else {
                            onSetPinAndUnlock(pin)
                            onUnlocked()
                        }
                    } else {
                        scope.launch {
                            if (onVerifyPin(pin)) {
                                onUnlocked()
                            } else {
                                error = "Incorrect PIN"
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("gate_unlock_confirm_button"),
            ) {
                Text(if (hasPin) "Unlock" else "Set & Open")
            }
        }
    )
}

package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.vault.SecureExport
import com.example.domain.Insights
import com.example.insights.InsightsController
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Context.findFragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

internal object AppLockSession {
    @Volatile var unlocked: Boolean = false
}

/** Whether this phone has a fingerprint, face unlock or screen lock that can unlock the app. */
fun canUseAppLock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

private fun authenticate(context: Context, onSuccess: () -> Unit, onError: (String) -> Unit) {
    val activity = context.findFragmentActivity() ?: return onError("Can't show the unlock prompt here")
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onError(errString.toString())
    })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock MyKeep")
        .setSubtitle("Use your fingerprint, face or screen lock")
        .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
        .build()
    runCatching { prompt.authenticate(info) }.onFailure { onError(it.message ?: "Couldn't unlock") }
}

/**
 * Covers the whole app until the person unlocks with their fingerprint, face or screen lock,
 * and again after [relockMinutes] in the background. (The web app uses a passkey instead.)
 */
@Composable
fun AppLockGate(enabled: Boolean, relockMinutes: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    // Process-wide, so rotation doesn't relock but a restarted app always starts locked.
    var locked by remember { mutableStateOf(enabled && !AppLockSession.unlocked) }
    LaunchedEffect(locked) { AppLockSession.unlocked = !locked }
    var hiddenAt by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(enabled) { if (!enabled) locked = false }
    DisposableEffect(lifecycle, enabled, relockMinutes) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> hiddenAt = SystemClock.elapsedRealtime()
                Lifecycle.Event.ON_START -> if (enabled && hiddenAt > 0 &&
                    SystemClock.elapsedRealtime() - hiddenAt >= relockMinutes * 60_000L) locked = true
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (!enabled || !locked) {
        content()
        return
    }
    LaunchedEffect(Unit) { authenticate(context, { locked = false; error = null }, { error = it }) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("app_lock_screen"), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(32.dp)) {
            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("MyKeep is locked", style = MaterialTheme.typography.headlineSmall)
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Button(onClick = { authenticate(context, { locked = false; error = null }, { error = it }) }, modifier = Modifier.testTag("app_lock_unlock")) {
                Icon(Icons.Default.Fingerprint, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Unlock")
            }
        }
    }
}

/** Settings for the app lock: on/off and how soon it locks again. */
@Composable
fun AppLockSettings(enabled: Boolean, minutes: Int, onEnabled: (Boolean) -> Unit, onMinutes: (Int) -> Unit) {
    val context = LocalContext.current
    val available = remember { canUseAppLock(context) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lock MyKeep", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (available) "Ask for your fingerprint, face or screen lock when MyKeep opens."
                    else "Set up a screen lock or fingerprint on this phone first.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = enabled,
                enabled = available || enabled,
                onCheckedChange = { on ->
                    // Turning it on needs one successful unlock, so nobody locks themselves out.
                    if (on) authenticate(context, { onEnabled(true) }, {}) else onEnabled(false)
                },
                modifier = Modifier.testTag("app_lock_switch"),
            )
        }
        if (enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Lock again after", style = MaterialTheme.typography.bodySmall)
                listOf(0, 1, 5, 15).forEach { m ->
                    val label = if (m == 0) "Always" else "$m min"
                    if (m == minutes) Button(onClick = {}) { Text(label) } else OutlinedButton(onClick = { onMinutes(m) }) { Text(label) }
                }
            }
        }
    }
}

/** A clip sent from another device: shown once, with Copy. */
@Composable
fun ClipboardBanner(clipboardBody: String?, clipUpdatedAt: Long, lastSeen: Long, onSeen: (Long) -> Unit) {
    if (clipboardBody == null || clipUpdatedAt <= lastSeen) return
    val (header, text) = Insights.latestClip(clipboardBody) ?: return
    if (header.contains(com.example.domain.DeviceName.current)) return
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("clipboard_banner")) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ContentPaste, contentDescription = null)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(header, style = MaterialTheme.typography.labelMedium)
                Text(text, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MyKeep", text))
                onSeen(clipUpdatedAt)
            }, modifier = Modifier.testTag("clipboard_copy")) { Text("Copy") }
            TextButton(onClick = { onSeen(clipUpdatedAt) }) { Text("Dismiss") }
        }
    }
}

/** Export and restore backups protected by a password (AES-256); the web app reads the same files. */
@Composable
fun EncryptedBackupCard(insights: InsightsController, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SecureExport.MIME)) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri != null && data != null) {
            val ok = runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) } }.isSuccess
            onMessage(if (ok) "Encrypted backup saved" else "Couldn't save the backup")
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } }.getOrNull().orEmpty()
            val result = when {
                !SecureExport.isSecureExport(text) -> "That isn't a MyKeep encrypted backup"
                else -> insights.restoreEncryptedBackup(text, password)?.let { "Restored: $it note(s) added or updated" } ?: "Wrong password, or the file is damaged"
            }
            busy = false
            onMessage(result)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("encrypted_backup_card")) {
        Text("Password-protected backup", style = MaterialTheme.typography.titleSmall)
        Text(
            "Saves all notes in a file locked with your password (AES-256). Keep the password safe: without it the file can't be opened. Restore it on this phone or in the web app.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it }, singleLine = true,
            label = { Text("Backup password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = { Text("At least ${SecureExport.MIN_PASSWORD} characters") },
            modifier = Modifier.fillMaxWidth().testTag("backup_password"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy && password.length >= SecureExport.MIN_PASSWORD,
                onClick = {
                    busy = true
                    scope.launch {
                        val data = runCatching { insights.encryptedBackup(password) }.getOrNull()
                        busy = false
                        if (data == null) { onMessage("Couldn't make the backup"); return@launch }
                        pendingExport = data
                        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                        createLauncher.launch("mykeep-backup-$stamp${SecureExport.FILE_EXTENSION}")
                    }
                },
                modifier = Modifier.testTag("backup_export"),
            ) { Text(if (busy) "Working…" else "Export") }
            OutlinedButton(
                enabled = !busy && password.length >= SecureExport.MIN_PASSWORD,
                onClick = { openLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                modifier = Modifier.testTag("backup_import"),
            ) { Text("Restore…") }
        }
        Spacer(Modifier.height(4.dp))
    }
}

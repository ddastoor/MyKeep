package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.data.vault.VaultRecovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * The vault recovery kit card on the vault screen: shows whether a kit exists, makes a new one
 * (the code is shown once, to print or save), and, while the vault is locked, opens it with the
 * code and a new PIN. Same flow as the web app's Vault screen.
 */
@Composable
fun VaultRecoveryCard(
    hasPin: Boolean,
    vaultUnlocked: Boolean,
    recoveryCreatedAt: Long,
    onMakeKit: suspend () -> String?,
    onRecover: suspend (code: String, newPin: String) -> Boolean,
) {
    if (!hasPin) return
    var kitCode by remember { mutableStateOf<String?>(null) }
    var confirmNew by remember { mutableStateOf(false) }
    var recovering by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().testTag("vault_recovery_card"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Recovery kit", style = MaterialTheme.typography.titleMedium)
            Text(
                if (recoveryCreatedAt > 0) {
                    "Made ${DateFormat.getDateInstance().format(Date(recoveryCreatedAt))}. If you forget the PIN, its code opens the vault."
                } else {
                    "No recovery kit yet. Without one, a forgotten PIN means your locked notes can't be opened." +
                        if (vaultUnlocked) "" else " Unlock the vault to make one."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (recoveryCreatedAt > 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("vault_recovery_status"),
            )
            if (vaultUnlocked) {
                OutlinedButton(
                    onClick = { if (recoveryCreatedAt > 0) confirmNew = true else scope.launch { kitCode = onMakeKit() } },
                    modifier = Modifier.testTag("vault_make_recovery_kit"),
                ) { Text(if (recoveryCreatedAt > 0) "Make a new kit" else "Make recovery kit") }
            } else if (recoveryCreatedAt > 0) {
                TextButton(onClick = { recovering = true }, modifier = Modifier.testTag("vault_forgot_pin")) { Text("Forgot PIN?") }
            }
        }
    }
    if (confirmNew) {
        MyKeepModalDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text("Make a new recovery kit?") },
            text = { Text("Your current printed code will stop working, here and on your other devices once they sync.") },
            dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Cancel") } },
            confirmButton = {
                Button(onClick = { confirmNew = false; scope.launch { kitCode = onMakeKit() } }, modifier = Modifier.testTag("vault_confirm_new_kit")) { Text("Make new kit") }
            },
        )
    }
    kitCode?.let { code -> RecoveryCodeDialog(code, onDone = { kitCode = null }) }
    if (recovering) RecoverVaultDialog(onRecover = onRecover, onDismiss = { recovering = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryCodeDialog(code: String, onDone: () -> Unit) {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    MyKeepModalDialog(
        onDismissRequest = { if (saved) onDone() },
        title = { Text("Your recovery code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("It is shown only now. Print it or save it somewhere safe and private before you close this.", style = MaterialTheme.typography.bodyMedium)
                Text(
                    code,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("vault_recovery_code")
                        .semantics { contentDescription = "Recovery code " + code.toList().joinToString(" ") },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) { RecoveryKitPdf.write(context, code) }
                            context.startActivity(RecoveryKitPdf.shareIntent(context, file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            saved = true
                        }
                    }, modifier = Modifier.testTag("vault_recovery_print")) { Text("Print or save PDF") }
                    OutlinedButton(onClick = {
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                            ?.setPrimaryClip(ClipData.newPlainText("MyKeep recovery code", code))
                        saved = true
                    }) { Text("Copy") }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDone, enabled = saved, modifier = Modifier.testTag("vault_recovery_done")) { Text(if (saved) "Done" else "Print or save it first") }
        },
    )
}

@Composable
private fun RecoverVaultDialog(onRecover: suspend (String, String) -> Boolean, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Forgot your PIN?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter the code from your printed recovery kit, then choose a new PIN.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase(); error = null },
                    label = { Text("Recovery code") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("vault_recover_code"),
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { pin = it; error = null } },
                    label = { Text("New PIN (4 to 6 digits)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("vault_recover_pin"),
                )
                OutlinedTextField(
                    value = pin2,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { pin2 = it; error = null } },
                    label = { Text("Confirm new PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("vault_recover_pin2"),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("vault_recover_error")) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                enabled = !busy && code.isNotBlank() && pin.isNotEmpty(),
                onClick = {
                    error = when {
                        VaultRecovery.normalize(code) == null -> "A recovery code has 24 letters and digits, like ABCD-EFGH-…"
                        pin.length < 4 -> "Choose a new PIN of 4 to 6 digits"
                        pin != pin2 -> "The new PINs don't match"
                        else -> null
                    }
                    if (error != null) return@Button
                    busy = true
                    scope.launch {
                        val ok = onRecover(code, pin)
                        busy = false
                        if (ok) onDismiss() else error = "That code doesn't open this vault. Check it, or use the newest kit you made."
                    }
                },
                modifier = Modifier.testTag("vault_recover_submit"),
            ) { Text(if (busy) "Checking…" else "Open vault") }
        },
    )
}

/** The printable recovery kit page as a PDF, shared so it can be printed or saved. */
object RecoveryKitPdf {
    fun write(context: Context, code: String, made: Date = Date()): File {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val c = page.canvas
        val margin = 56f
        val width = (595 - 2 * margin).toInt()
        var y = margin
        fun draw(text: String, paint: TextPaint, gap: Float) {
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            c.save(); c.translate(margin, y); layout.draw(c); c.restore()
            y += layout.height + gap
        }
        draw("MyKeep vault recovery kit", TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; typeface = Typeface.DEFAULT_BOLD }, 6f)
        draw("Made ${DateFormat.getDateTimeInstance().format(made)}", TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = 0xFF444444.toInt() }, 18f)
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f }
        draw("If you forget your vault PIN, open the Private Vault in MyKeep (Android or web), choose “Forgot PIN?”, enter this code and choose a new PIN.", body, 24f)
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        c.drawRoundRect(margin, y, margin + width, y + 64f, 8f, 8f, box)
        val codeWidth = codePaint.measureText(code)
        c.drawText(code, margin + (width - codeWidth) / 2, y + 41f, codePaint)
        y += 88f
        draw("• Keep this page somewhere safe and private, away from your phone.", body, 6f)
        draw("• Anyone with this code and access to your MyKeep data can open your locked notes.", body, 6f)
        draw("• Making a new kit in MyKeep makes this one stop working.", body, 6f)
        doc.finishPage(page)
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "MyKeep recovery kit.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Print or save the recovery kit",
        )
    }
}

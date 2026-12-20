package com.example.ui.screens

import com.example.ui.components.FormMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.integrations.CrossAppSyncModule
import com.example.ui.TakeoutUiState
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.drive.DriveTakeoutFile
import com.example.google.drive.DriveTakeoutImport
import kotlinx.coroutines.launch

@Composable
fun TakeoutImportScreen(
    state: TakeoutUiState,
    onBack: () -> Unit,
    onSelectFileUri: (android.net.Uri) -> Unit,
    onLaunchExternalIntent: (Intent) -> Unit,
    onResetState: () -> Unit,
    onViewImportedNotes: () -> Unit,
    modifier: Modifier = Modifier,
    onListDriveFiles: suspend (token: String, search: String) -> Result<List<DriveTakeoutFile>> = { _, _ -> Result.success(emptyList()) },
    onImportFromDrive: (token: String, file: DriveTakeoutFile) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var driveToken by remember { mutableStateOf<String?>(null) }
    var driveError by remember { mutableStateOf<String?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findHostActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token.isNullOrBlank()) driveError = "Google Drive access wasn't granted." else driveToken = token
    }
    fun openDrive() {
        driveError = null
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(DriveTakeoutImport.DRIVE_READONLY_SCOPE))) {
                is GoogleAuthResult.Token -> driveToken = auth.accessToken
                is GoogleAuthResult.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                is GoogleAuthResult.Failed -> driveError = auth.message
            }
        }
    }
    driveToken?.let { token ->
        DriveTakeoutPickerDialog(
            onList = { search -> onListDriveFiles(token, search) },
            onPick = { file -> driveToken = null; onImportFromDrive(token, file) },
            onDismiss = { driveToken = null },
        )
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onSelectFileUri(uri)
        }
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
                IconButton(onClick = onBack, modifier = Modifier.testTag("takeout_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Import from Google Keep", style = MaterialTheme.typography.headlineSmall)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_takeout_banner_1797627018916),
                contentDescription = "Google Keep Takeout migration illustration",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp)),
            )

            Text(
                text = "Bring your Google Keep archive into MyKeep",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Bring all your Google Keep notes into MyKeep with Google Takeout. Labels become tags (Work/Q4 nests), images and audio come along, and notes already imported are skipped. Nothing in Google Keep changes.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Step 1: Guided 1-tap launch to Google Takeout Keep
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("STEP 1 • EXPORT FROM GOOGLE KEEP", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "Open Google Takeout with only Keep selected and press Next step. Under Destination choose \"Add to Drive\", then Create export.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(
                        onClick = { onLaunchExternalIntent(CrossAppSyncModule.buildGoogleTakeoutKeepIntent()) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_google_takeout_web_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Google Takeout (Keep pre-selected)")
                    }
                }
            }

            // Step 2: Select Takeout ZIP or JSON directly (browses Device + Google Drive natively via SAF)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("STEP 2 • IMPORT FROM GOOGLE DRIVE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    Text(
                        "When Google emails you that the export is ready, pick it straight from your Google Drive. Nothing to download first.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = ::openDrive,
                        enabled = state !is TakeoutUiState.Importing && state !is TakeoutUiState.Downloading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_from_drive_button"),
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Import from Google Drive")
                    }
                    driveError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "*/*"))
                        },
                        enabled = state !is TakeoutUiState.Importing && state !is TakeoutUiState.Downloading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_takeout_file_button"),
                    ) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Choose a downloaded .zip instead")
                    }
                }
            }

            // Import Status / Summary
            when (state) {
                TakeoutUiState.Idle -> Unit
                is TakeoutUiState.Downloading -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth().testTag("takeout_downloading_indicator"),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Downloading from Google Drive: ${DriveTakeoutImport.formatSize(state.done)}" +
                                    if (state.total > 0) " of ${DriveTakeoutImport.formatSize(state.total)}" else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (state.total > 0) {
                                LinearProgressIndicator(progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                TakeoutUiState.Importing -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("takeout_importing_indicator"),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
                            Text("Parsing Google Keep notes, tags & attachments…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                is TakeoutUiState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("takeout_success_card"),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Text("Takeout import complete", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                text = "• ${state.summary.importedNotes} notes imported\n" +
                                    "• ${state.summary.skippedDuplicates} duplicate(s) safely skipped\n" +
                                    "• ${state.summary.tagsCreated} hierarchical tag(s) created\n" +
                                    "• ${state.summary.attachmentsExtracted} attachment(s) extracted",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (state.summary.errors.isNotEmpty()) {
                                Text(
                                    text = "Notes: ${state.summary.errors.joinToString("; ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onViewImportedNotes,
                                    modifier = Modifier.testTag("view_imported_notes_button"),
                                ) {
                                    Text("View notes")
                                }
                                OutlinedButton(onClick = onResetState) { Text("Import another") }
                            }
                        }
                    }
                }
                is TakeoutUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("takeout_error_card"),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Import problem", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                            Text(state.message, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = onResetState) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
    }
}

/** Lists the Takeout archives in Google Drive to pick one, like the web app's Drive picker. */
@Composable
private fun DriveTakeoutPickerDialog(
    onList: suspend (String) -> Result<List<DriveTakeoutFile>>,
    onPick: (DriveTakeoutFile) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<DriveTakeoutFile>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    fun load() {
        files = null
        error = null
        scope.launch {
            onList(search).onSuccess { files = it }.onFailure { error = it.message ?: "Couldn't read Google Drive."; files = emptyList() }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { load() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import from Google Drive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Takeout files in your Google Drive, newest first.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        singleLine = true,
                        placeholder = { Text("Search by file name") },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = ::load) { Text("Search") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                when {
                    files == null -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Looking in your Google Drive…")
                    }
                    files!!.isEmpty() && error == null -> Text(
                        "No .zip files found. If your export is still being made, wait for Google's email, then try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("drive_takeout_empty"),
                    )
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(files!!, key = { it.id }) { f ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(f) }
                                    .padding(vertical = 10.dp)
                                    .testTag("drive_takeout_file"),
                            ) {
                                Text(f.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${DriveTakeoutImport.formatSize(f.size)} · ${f.modifiedTime.take(10)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

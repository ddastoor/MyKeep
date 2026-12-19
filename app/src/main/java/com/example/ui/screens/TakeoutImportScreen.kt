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

@Composable
fun TakeoutImportScreen(
    state: TakeoutUiState,
    onBack: () -> Unit,
    onSelectFileUri: (android.net.Uri) -> Unit,
    onLaunchExternalIntent: (Intent) -> Unit,
    onResetState: () -> Unit,
    onViewImportedNotes: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                Text("Google Takeout Import", style = MaterialTheme.typography.headlineSmall)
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
                text = "Import your Google Takeout Keep ZIP archive directly from Downloads or Google Drive. MyKeep preserves checklists, colors, pinned/archived status, timestamps, images, link previews, and automatically turns slash labels (like Work/Q4) into hierarchical tags while skipping duplicates.",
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
                        "Open Google Takeout pre-selected for Google Keep, choose \"Add to Drive\" or \"Download\", and export as .zip.",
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
                        Text("Open Google Takeout (Keep Pre-Selected)")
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
                    Text("STEP 2 • IMPORT ZIP OR JSON", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    Text(
                        "Pick your takeout-*.zip file from Device Storage or Google Drive directly in the Android picker.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = {
                            filePicker.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "*/*"))
                        },
                        enabled = state !is TakeoutUiState.Importing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_takeout_file_button"),
                    ) {
                        Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Select Takeout ZIP or JSON File")
                    }
                }
            }

            // Import Status / Summary
            when (state) {
                TakeoutUiState.Idle -> Unit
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
                                Text("Takeout Import Complete", style = MaterialTheme.typography.titleMedium)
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
                                    Text("View Notes")
                                }
                                OutlinedButton(onClick = onResetState) { Text("Import Another") }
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
                            Text("Import Issue", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                            Text(state.message, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = onResetState) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
    }
}

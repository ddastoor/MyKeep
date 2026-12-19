package com.example.connect

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.BuildConfig
import com.example.connect.automation.AutomationContract
import com.example.connect.export.MarkdownFolderSync
import com.example.connect.places.PlaceCategory
import com.example.connect.places.PlaceGeofences
import com.example.connect.places.PlaceLink
import com.example.connect.places.PlaceMatcher
import com.example.connect.places.PlacesStore
import com.example.connect.places.SavedPlace
import com.example.connect.wear.WearBridge
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.google.ui.GoogleAppsCard
import com.example.google.ui.PersonNotesDialog
import com.example.integrations.LocationReminderManager
import com.example.ui.components.MyKeepModalDialog
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One screen for everything that connects MyKeep to other apps and devices. */
@Composable
fun ConnectedAppsScreen(
    repository: NotesRepository,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Opens a note, e.g. from a person's page in Google apps. */
    onOpenNote: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val settings = remember { ConnectSettings(context) }
    var openPerson by remember { mutableStateOf<com.example.data.local.NoteContactEntity?>(null) }
    val state by settings.state.collectAsState(initial = ConnectState())
    val notes by repository.allNotesFlow.collectAsState(initial = emptyList())
    val placesStore = remember { PlacesStore.get(context) }
    val places by placesStore.data.collectAsState()

    var showAddPlace by remember { mutableStateOf(false) }
    var linkingPlace by remember { mutableStateOf<SavedPlace?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("connect_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("Connected apps", style = MaterialTheme.typography.headlineSmall)
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                GoogleAppsCard(repository = repository, onShowMessage = onShowMessage, onOpenPerson = { openPerson = it })
                PlacesCard(
                    places = places.places,
                    links = places.links,
                    notes = notes,
                    smartMatching = state.smartPlaceMatching,
                    onToggleSmart = { enabled -> settingsLaunch(settings) { setSmartPlaceMatching(enabled) } },
                    onAddPlace = { showAddPlace = true },
                    onLinkNote = { linkingPlace = it },
                    onRemovePlace = { place ->
                        placesStore.removePlace(place.id)
                        ConnectGraph.appScope.launch { PlaceGeofences.syncAll(context.applicationContext) }
                        onShowMessage("Removed ${place.name}")
                    },
                    onUnlink = { placesStore.unlink(it) },
                    onShowMessage = onShowMessage,
                )
                MarkdownExportCard(state = state, settings = settings, repository = repository, onShowMessage = onShowMessage)
                AutomationCard(state = state, settings = settings, onShowMessage = onShowMessage)
                WearCard(repository = repository, onShowMessage = onShowMessage)
            }
        }

        if (showAddPlace) {
            AddPlaceDialog(
                onDismiss = { showAddPlace = false },
                onSaved = { place ->
                    showAddPlace = false
                    placesStore.addPlace(place)
                    ConnectGraph.appScope.launch {
                        val error = PlaceGeofences.syncAll(context.applicationContext)
                        onShowMessage(error ?: "Saved ${place.name}. Link notes to it to see them when you arrive.")
                    }
                },
            )
        }

        openPerson?.let { person ->
            PersonNotesDialog(
                person = person,
                repository = repository,
                onDismiss = { openPerson = null },
                onOpenNote = { id -> openPerson = null; onOpenNote(id) },
                onShowMessage = onShowMessage,
            )
        }

        linkingPlace?.let { place ->
            LinkNoteDialog(
                place = place,
                notes = notes,
                onDismiss = { linkingPlace = null },
                onLink = { link ->
                    placesStore.link(link)
                    linkingPlace = null
                },
            )
        }
    }
}

private fun settingsLaunch(settings: ConnectSettings, block: suspend ConnectSettings.() -> Unit) {
    ConnectGraph.appScope.launch { settings.block() }
}

@Composable
private fun SectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun SwitchRow(label: String, detail: String?, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun CodeBlock(text: String, copyLabel: String, tag: String, onCopied: () -> Unit) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )
            IconButton(
                onClick = {
                    copyToClipboard(context, copyLabel, text)
                    onCopied()
                },
                modifier = Modifier.testTag(tag),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy $copyLabel", modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Places
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlacesCard(
    places: List<SavedPlace>,
    links: List<PlaceLink>,
    notes: List<NoteWithDetails>,
    smartMatching: Boolean,
    onToggleSmart: (Boolean) -> Unit,
    onAddPlace: () -> Unit,
    onLinkNote: (SavedPlace) -> Unit,
    onRemovePlace: (SavedPlace) -> Unit,
    onUnlink: (PlaceLink) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        permissionTick++
        onPauseOrDispose { }
    }
    val hasLocation = remember(permissionTick) { PlaceGeofences.hasForegroundLocation(context) }
    val hasBackground = remember(permissionTick) { PlaceGeofences.hasBackgroundLocation(context) }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionTick++
        if (!granted) onShowMessage("Without \"Allow all the time\", arrival alerts only work while MyKeep is open.")
        ConnectGraph.appScope.launch { PlaceGeofences.syncAll(context.applicationContext) }
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        permissionTick++
        if (grants.values.any { it }) {
            ConnectGraph.appScope.launch { PlaceGeofences.syncAll(context.applicationContext) }
        } else {
            onShowMessage("Location access is needed to know when you arrive somewhere.")
        }
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val notesById = remember(notes) { notes.associateBy { it.note.id } }

    SectionCard(
        icon = Icons.Default.Place,
        title = "Places",
        subtitle = "Save the stores and places you go to. When you arrive, MyKeep shows the notes that belong there, like your shopping list at the grocery store.",
        tag = "connect_places_card",
    ) {
        if (places.isNotEmpty() && !hasLocation) {
            OutlinedButton(
                onClick = {
                    locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                modifier = Modifier.testTag("places_grant_location"),
            ) { Text("Allow location access") }
        } else if (places.isNotEmpty() && !hasBackground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Text(
                "To get alerts while MyKeep is closed, choose \"Allow all the time\" for location.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                onClick = { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                modifier = Modifier.testTag("places_grant_background"),
            ) { Text("Allow all the time") }
        }

        SwitchRow(
            label = "Match notes by name",
            detail = "Show notes titled or tagged like \"Groceries\" or \"Pharmacy\" at that kind of place, without linking them by hand.",
            checked = smartMatching,
            tag = "places_smart_switch",
            onChange = onToggleSmart,
        )

        if (places.isEmpty()) {
            Text(
                "No places yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        places.forEach { place ->
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("place_row_${place.name}")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(place.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${place.category.label} · ${place.address.ifBlank { "%.4f, %.4f".format(Locale.US, place.latitude, place.longitude) }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRemovePlace(place) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove ${place.name}")
                    }
                }
                val placeLinks = links.filter { it.placeId == place.id || it.category == place.category }
                    .filter { it.noteId in notesById }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    placeLinks.forEach { link ->
                        val title = notesById[link.noteId]?.note?.title?.ifBlank { "Untitled note" } ?: return@forEach
                        val label = if (link.category != null) "$title (every ${link.category.label.lowercase()})" else title
                        InputChip(
                            selected = false,
                            onClick = { onUnlink(link) },
                            label = { Text(label) },
                            trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Unlink", modifier = Modifier.size(16.dp)) },
                        )
                    }
                    TextButton(onClick = { onLinkNote(place) }, modifier = Modifier.testTag("place_link_${place.name}")) {
                        Text("Link a note")
                    }
                }
                if (smartMatching && place.category != PlaceCategory.OTHER) {
                    val matched = notes.filter {
                        !it.note.isTrashed && !it.note.isArchived && it.note.id !in placeLinks.map { l -> l.noteId } &&
                            PlaceMatcher.suggestCategory(it) == place.category
                    }
                    if (matched.isNotEmpty()) {
                        Text(
                            "Also shows by name: " + matched.take(4).joinToString(", ") { it.note.title.ifBlank { "Untitled" } } +
                                if (matched.size > 4) " and ${matched.size - 4} more" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Button(onClick = onAddPlace, modifier = Modifier.testTag("places_add_button")) { Text("Add a place") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddPlaceDialog(onDismiss: () -> Unit, onSaved: (SavedPlace) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locationManager = remember { LocationReminderManager(context.applicationContext) }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(PlaceCategory.GROCERY) }
    var radius by remember { mutableStateOf(150f) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) {
            scope.launch {
                busy = true
                val here = locationManager.fetchCurrentLocation()
                busy = false
                if (here != null) address = here.address else error = "Couldn't get your location. Type the address instead."
            }
        }
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a place") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name, like \"Trader Joe's on Main St\"") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_place_name"),
                )
                Text("Kind of place", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlaceCategory.entries.forEach { cat ->
                        FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat.label) })
                    }
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Address or \"lat, lng\"") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_place_address"),
                )
                TextButton(
                    onClick = {
                        if (locationManager.hasLocationPermission()) {
                            locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
                        } else {
                            locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    },
                ) { Text("Use where I am now") }
                Text("Alert distance", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(100f, 150f, 300f, 500f).forEach { r ->
                        FilterChip(selected = radius == r, onClick = { radius = r }, label = { Text("${r.toInt()} m") })
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && address.isNotBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        val resolved = locationManager.resolveAddressOrCoordinates(address)
                        busy = false
                        if (resolved == null) {
                            error = "Couldn't find that address. Try a fuller address, or \"lat, lng\"."
                        } else {
                            onSaved(
                                SavedPlace(
                                    name = name.trim().ifBlank { resolved.displayName },
                                    category = category,
                                    address = resolved.address,
                                    latitude = resolved.latitude,
                                    longitude = resolved.longitude,
                                    radiusMeters = radius,
                                )
                            )
                        }
                    }
                },
                modifier = Modifier.testTag("add_place_save"),
            ) { Text(if (busy) "Finding…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LinkNoteDialog(
    place: SavedPlace,
    notes: List<NoteWithDetails>,
    onDismiss: () -> Unit,
    onLink: (PlaceLink) -> Unit,
) {
    var everyPlaceOfKind by remember { mutableStateOf(false) }
    val candidates = remember(notes) {
        notes.filter { !it.note.isTrashed }
            .sortedWith(
                compareByDescending<NoteWithDetails> { PlaceMatcher.suggestCategory(it) == place.category }
                    .thenByDescending { it.note.updatedAt }
            )
    }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Show at ${place.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (place.category != PlaceCategory.OTHER) {
                    SwitchRow(
                        label = "At every ${place.category.label.lowercase()}",
                        detail = "Not just this one",
                        checked = everyPlaceOfKind,
                        tag = "link_every_switch",
                        onChange = { everyPlaceOfKind = it },
                    )
                }
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(candidates, key = { it.note.id }) { d ->
                        Text(
                            d.note.title.ifBlank { d.note.body.take(40).ifBlank { "Untitled note" } } +
                                if (d.note.isPrivate) " (private)" else "",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onLink(
                                        if (everyPlaceOfKind) PlaceLink(d.note.id, category = place.category)
                                        else PlaceLink(d.note.id, placeId = place.id)
                                    )
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

// ---------------------------------------------------------------------------------------------
// Markdown export
// ---------------------------------------------------------------------------------------------

@Composable
private fun MarkdownExportCard(
    state: ConnectState,
    settings: ConnectSettings,
    repository: NotesRepository,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf(false) }

    fun exportNow() {
        scope.launch {
            exporting = true
            val result = MarkdownFolderSync(context.applicationContext, repository, settings).exportNow()
            exporting = false
            onShowMessage(result.fold({ "Exported: ${it.summary}" }, { it.message ?: "Export failed" }))
        }
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { MarkdownFolderSync.persistFolderPermission(context, uri) }
            scope.launch {
                state.exportFolderUri?.takeIf { it != uri.toString() }?.let {
                    MarkdownFolderSync.releaseFolderPermission(context, Uri.parse(it))
                }
                settings.setExportFolder(uri.toString())
                exportNow()
            }
        }
    }

    SectionCard(
        icon = Icons.Default.FolderOpen,
        title = "Markdown folder (Obsidian)",
        subtitle = "Keep a copy of every note as a plain Markdown file in a folder you choose, such as your Obsidian vault. Checklists, tags and pictures come along.",
        tag = "connect_markdown_card",
    ) {
        val folder = state.exportFolderUri
        Text(
            if (folder == null) "No folder chosen" else "Folder: ${MarkdownFolderSync.folderLabel(context, folder)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state.lastExportAt > 0) {
            val locale = LocalConfiguration.current.locales[0]
            val ts = SimpleDateFormat("MMM d, h:mm a", locale).format(Date(state.lastExportAt))
            Text("Last export $ts: ${state.lastExportSummary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.testTag("markdown_choose_folder")) {
                Text(if (folder == null) "Choose folder" else "Change folder")
            }
            if (folder != null) {
                Button(onClick = { exportNow() }, enabled = !exporting, modifier = Modifier.testTag("markdown_export_now")) {
                    Text(if (exporting) "Exporting…" else "Export now")
                }
            }
        }
        if (folder != null) {
            SwitchRow(
                label = "Keep the folder up to date",
                detail = "Export changes each time you leave MyKeep",
                checked = state.exportAutomatically,
                tag = "markdown_auto_switch",
                onChange = { enabled -> settingsLaunch(settings) { setExportAutomatically(enabled) } },
            )
            SwitchRow(
                label = "Include archived notes",
                detail = null,
                checked = state.exportIncludeArchived,
                tag = "markdown_archived_switch",
                onChange = { enabled -> settingsLaunch(settings) { setExportIncludeArchived(enabled) } },
            )
            TextButton(onClick = {
                MarkdownFolderSync.releaseFolderPermission(context, Uri.parse(folder))
                settingsLaunch(settings) { setExportFolder(null) }
            }) { Text("Stop exporting") }
        }
        Text(
            "Vault notes and notes in the trash are never exported. MyKeep only changes files it wrote, and removes a file when its note is deleted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Automation (Tasker, Home Assistant)
// ---------------------------------------------------------------------------------------------

@Composable
private fun AutomationCard(state: ConnectState, settings: ConnectSettings, onShowMessage: (String) -> Unit) {
    val context = LocalContext.current
    val packageName = context.packageName

    SectionCard(
        icon = Icons.Default.SmartToy,
        title = "Tasker & Home Assistant",
        subtitle = "Let automation apps create notes or add to a list, for example \"add milk to Groceries when the fridge sensor says so\".",
        tag = "connect_automation_card",
    ) {
        SwitchRow(
            label = "Allow automation apps",
            detail = "Apps must include your secret token",
            checked = state.automationEnabled,
            tag = "automation_enable_switch",
            onChange = { enabled -> settingsLaunch(settings) { setAutomationEnabled(enabled) } },
        )
        if (state.automationEnabled && state.automationToken.isNotBlank()) {
            Text("Your token", style = MaterialTheme.typography.labelMedium)
            CodeBlock(state.automationToken, "token", "automation_copy_token") { onShowMessage("Copied token") }
            TextButton(onClick = {
                settingsLaunch(settings) { regenerateAutomationToken() }
                onShowMessage("New token made. Update it in your automations.")
            }) { Text("Make a new token") }

            Text("Tasker: Send Intent, Target: Broadcast Receiver", style = MaterialTheme.typography.labelMedium)
            CodeBlock(
                """
                Action: ${AutomationContract.ACTION_APPEND_TO_NOTE}
                Package: $packageName
                Extra: token:${state.automationToken}
                Extra: note_title:Groceries
                Extra: items:Milk;Eggs
                """.trimIndent(),
                "Tasker setup",
                "automation_copy_tasker",
            ) { onShowMessage("Copied Tasker setup") }

            Text("Home Assistant (companion app notification command)", style = MaterialTheme.typography.labelMedium)
            CodeBlock(
                """
                action: notify.mobile_app_YOUR_PHONE
                data:
                  message: command_broadcast_intent
                  data:
                    intent_package_name: $packageName
                    intent_action: ${AutomationContract.ACTION_CREATE_NOTE}
                    intent_extras: "token:${state.automationToken},title:Laundry done,tags:Home"
                """.trimIndent(),
                "Home Assistant example",
                "automation_copy_ha",
            ) { onShowMessage("Copied Home Assistant example") }

            Text(
                "Actions: ${AutomationContract.ACTION_CREATE_NOTE} (title, text, items, checklist, tags, color, pinned) and " +
                    "${AutomationContract.ACTION_APPEND_TO_NOTE} (note_title or note_id, text, items, create_if_missing). " +
                    "Separate list entries with ; or |. Notes in your vault can't be changed this way.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Wear OS
// ---------------------------------------------------------------------------------------------

@Composable
private fun WearCard(repository: NotesRepository, onShowMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var watchStatus by remember { mutableStateOf("Looking for a watch…") }

    LaunchedEffect(Unit) {
        watchStatus = runCatching {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            if (nodes.isEmpty()) "No watch connected right now" else "Connected: " + nodes.joinToString { it.displayName }
        }.getOrElse { "Wear OS isn't set up on this phone" }
    }

    SectionCard(
        icon = Icons.Default.Watch,
        title = "Wear OS watch",
        subtitle = "See and tick off your checklists on your watch, add items, and dictate new notes. Install the MyKeep Wear app on the watch from the release page.",
        tag = "connect_wear_card",
    ) {
        Text(watchStatus, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scope.launch {
                        WearBridge.publish(context.applicationContext, repository.getAllNotesOnce(), force = true)
                        onShowMessage("Sent your checklists to the watch")
                    }
                },
                modifier = Modifier.testTag("wear_send_now"),
            ) { Text("Send checklists now") }
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.RELEASE_PAGE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("Get the watch app") }
        }
        Text(
            "The watch shows your 30 most recent checklists. Vault notes stay on the phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

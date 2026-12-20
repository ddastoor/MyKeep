package com.example.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private sealed interface PresetEdit {
    val groupId: String
    data class New(override val groupId: String) : PresetEdit
    data class Own(val id: String, override val groupId: String, val text: String) : PresetEdit
    data class BuiltIn(override val groupId: String, val text: String) : PresetEdit
}

/**
 * Edit the AI prompt library: add, edit and delete your own presets and groups, hide built-in
 * presets (and bring them back). Same screen on the web (PromptLibraryEditor.tsx).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptLibraryEditor(store: PromptLibraryStore, onMessage: (String) -> Unit, onClose: () -> Unit) {
    val lib by store.state.collectAsState()
    val groups = remember(lib) { PromptLibrary.resolve(lib) }
    val hidden = remember(lib) { PromptLibrary.hiddenBuiltIns(lib) }
    var editing by remember { mutableStateOf<PresetEdit?>(null) }
    var groupName by remember { mutableStateOf<Pair<String?, String>?>(null) } // (group id or null for new, name)
    var deleteGroup by remember { mutableStateOf<LibraryGroup?>(null) }
    var deletePreset by remember { mutableStateOf<LibraryPrompt?>(null) }
    var showHidden by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize().testTag("prompt_library_editor"),
            topBar = {
                TopAppBar(
                    title = { Text("Prompt library") },
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close") } },
                    actions = { TextButton(onClick = onClose) { Text("Done") } },
                )
            },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).imePadding().testTag("plib_list"), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 4.dp, 16.dp, 24.dp)) {
                item {
                    Text(
                        "Add your own presets and groups, change or hide the built-in ones. Your library syncs with Google Drive, so the phone and the web show the same presets.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                groups.forEach { g ->
                    item(key = "g-" + g.id) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp).testTag("plib_group_${g.name}")) {
                            Text(g.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (!g.builtIn) {
                                IconButton(onClick = { groupName = g.id to g.name }) { Icon(Icons.Default.Edit, contentDescription = "Rename ${g.name}") }
                                IconButton(onClick = { deleteGroup = g }, modifier = Modifier.testTag("plib_delete_group")) { Icon(Icons.Default.Delete, contentDescription = "Delete ${g.name}") }
                            }
                        }
                    }
                    items(g.prompts, key = { "p-" + g.id + (it.id ?: it.text) }) { p ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("plib_item")) {
                                Text(
                                    p.text + if (!p.builtIn && g.builtIn) " · yours" else "",
                                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 4.dp),
                                )
                                IconButton(onClick = {
                                    editing = if (p.builtIn) PresetEdit.BuiltIn(g.id, p.text) else PresetEdit.Own(p.id!!, g.id, p.text)
                                }, modifier = Modifier.testTag("plib_edit")) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                                if (p.builtIn) {
                                    IconButton(onClick = { store.hideBuiltIn(p.text); onMessage("Preset hidden. Show it again under Hidden presets.") }, modifier = Modifier.testTag("plib_hide")) {
                                        Icon(Icons.Default.VisibilityOff, contentDescription = "Hide")
                                    }
                                } else {
                                    IconButton(onClick = { deletePreset = p }, modifier = Modifier.testTag("plib_delete")) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    item(key = "add-" + g.id) {
                        if (g.prompts.isEmpty()) Text("No presets here yet.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp))
                        TextButton(onClick = { editing = PresetEdit.New(g.id) }, modifier = Modifier.testTag("plib_add")) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add a preset")
                        }
                    }
                }
                item {
                    OutlinedButton(onClick = { groupName = null to "" }, modifier = Modifier.padding(top = 12.dp).testTag("plib_new_group")) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New group")
                    }
                }
                if (hidden.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp)) {
                            TextButton(onClick = { showHidden = !showHidden }, modifier = Modifier.weight(1f).testTag("plib_show_hidden")) {
                                Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                                Text("Hidden presets (${hidden.size})", modifier = Modifier.weight(1f))
                            }
                            TextButton(onClick = { store.showAllBuiltIns() }) { Text("Show all") }
                        }
                    }
                    if (showHidden) items(hidden, key = { "h-" + it.second }) { (group, text) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("$text · $group", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 4.dp))
                            TextButton(onClick = { store.showBuiltIn(text) }) { Text("Show") }
                        }
                    }
                }
            }
        }
    }

    editing?.let { e -> PresetDialog(e, groups, store, onDone = { editing = null }) }

    groupName?.let { (id, initial) ->
        var name by remember(id) { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = { groupName = null },
            title = { Text(if (id == null) "New group" else "Rename group") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(PromptLibrary.MAX_GROUP_NAME) }, singleLine = true,
                    label = { Text("Group name") }, placeholder = { Text("e.g. Work") }, modifier = Modifier.testTag("plib_group_name"),
                )
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    if (id == null) editing = PresetEdit.New(store.addGroup(name)) else store.renameGroup(id, name)
                    groupName = null
                }, modifier = Modifier.testTag("plib_group_save")) { Text(if (id == null) "Add group" else "Save") }
            },
            dismissButton = { TextButton(onClick = { groupName = null }) { Text("Cancel") } },
        )
    }

    deleteGroup?.let { g ->
        AlertDialog(
            onDismissRequest = { deleteGroup = null },
            title = { Text("Delete “${g.name}”?") },
            text = { if (g.prompts.isNotEmpty()) Text("Its ${g.prompts.size} preset${if (g.prompts.size == 1) "" else "s"} will be deleted too.") },
            confirmButton = {
                TextButton(onClick = { store.deleteGroup(g.id); deleteGroup = null }, modifier = Modifier.testTag("plib_delete_group_ok")) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteGroup = null }) { Text("Cancel") } },
        )
    }

    deletePreset?.let { p ->
        AlertDialog(
            onDismissRequest = { deletePreset = null },
            title = { Text("Delete this preset?") },
            text = { Text(p.text) },
            confirmButton = {
                TextButton(onClick = { p.id?.let(store::deletePrompt); deletePreset = null }, modifier = Modifier.testTag("plib_delete_ok")) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deletePreset = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PresetDialog(editing: PresetEdit, groups: List<LibraryGroup>, store: PromptLibraryStore, onDone: () -> Unit) {
    val original = when (editing) { is PresetEdit.Own -> editing.text; is PresetEdit.BuiltIn -> editing.text; is PresetEdit.New -> "" }
    var text by remember(editing) { mutableStateOf(original) }
    var groupId by remember(editing) { mutableStateOf(editing.groupId) }
    var pickGroup by remember { mutableStateOf(false) }
    val ok = text.isNotBlank() && !(editing !is PresetEdit.New && text.trim() == original && groupId == editing.groupId)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (editing is PresetEdit.New) "Add a preset" else "Edit preset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(PromptLibrary.MAX_PROMPT_LENGTH) }, minLines = 2, maxLines = 6,
                    label = { Text("What should the AI do?") }, placeholder = { Text("e.g. List everything I need to buy this week") },
                    modifier = Modifier.fillMaxWidth().testTag("plib_text"),
                )
                Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { pickGroup = true }.padding(vertical = 4.dp).testTag("plib_group_select"),
                    ) {
                        Text("Group: ", style = MaterialTheme.typography.bodyMedium)
                        Text(groups.firstOrNull { it.id == groupId }?.name.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose group")
                    }
                    DropdownMenu(expanded = pickGroup, onDismissRequest = { pickGroup = false }) {
                        groups.forEach { g -> DropdownMenuItem(text = { Text(g.name) }, onClick = { groupId = g.id; pickGroup = false }) }
                    }
                }
                if (editing is PresetEdit.BuiltIn) {
                    Text("Saves your own copy and hides the original.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                when (editing) {
                    is PresetEdit.New -> store.addPrompt(groupId, text)
                    is PresetEdit.Own -> store.editPrompt(editing.id, text, groupId)
                    is PresetEdit.BuiltIn -> store.replaceBuiltIn(editing.text, groupId, text)
                }
                onDone()
            }, modifier = Modifier.testTag("plib_save")) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

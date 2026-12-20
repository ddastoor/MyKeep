package com.example.ui.screens

import com.example.ui.components.FormMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import com.example.ui.components.isTextCramped
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledIconButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import com.example.ui.components.MyKeepModalDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.TagEntity
import com.example.data.repository.NotesRepository
import com.example.data.repository.TagTreeNode

private val TagAccentOptions = listOf(
    0xFF3E6B5C, // Forest Sage
    0xFFC2593F, // Terracotta
    0xFFB5852A, // Warm Ochre
    0xFF3D5A80, // Slate Blue
    0xFF7B5EA7, // Muted Plum
    0xFF6B705C, // Olive Ink
)

@Composable
fun HierarchicalTagsScreen(
    tagTree: List<TagTreeNode>,
    allTags: List<TagEntity>,
    tagBreadcrumbs: Map<String, String>,
    onBack: () -> Unit,
    onFilterByTag: (String) -> Unit,
    onCreateTag: (name: String, parentId: String?, colorHex: Long) -> Unit,
    onUpdateTag: (tagId: String, newName: String, newParentId: String?, colorHex: Long) -> Unit,
    onDeleteTag: (tagId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var createDialogParentId by remember { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingTag by remember { mutableStateOf<TagEntity?>(null) }
    val collapsedIds = remember { mutableStateMapOf<String, Boolean>() }

    val visibleNodes = remember(tagTree, collapsedIds.toMap()) {
        val out = mutableListOf<TagTreeNode>()
        fun walk(node: TagTreeNode) {
            out.add(node)
            if (collapsedIds[node.tag.id] != true) {
                node.children.forEach { walk(it) }
            }
        }
        tagTree.forEach { walk(it) }
        out
    }

    val crampedHeader = isTextCramped(400)
    val crampedRows = isTextCramped(380)

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
          // Same header as the other screens (back, serif title, action); the hint sits on its own line
          // under the title instead of being squeezed beside the button.
          Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("tags_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Tags", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).padding(start = 8.dp))
                if (crampedHeader) {
                    FilledIconButton(
                        onClick = {
                            createDialogParentId = null
                            showCreateDialog = true
                        },
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag("create_root_tag_button"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "New tag")
                    }
                } else {
                    Button(
                        onClick = {
                            createDialogParentId = null
                            showCreateDialog = true
                        },
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag("create_root_tag_button"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New tag", maxLines = 1, softWrap = false)
                    }
                }
            }
            if (!crampedHeader) Text(
                "Nest tags like folders: a note tagged Work › Projects also shows under Work.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 64.dp, end = 16.dp, bottom = 8.dp),
            )
          }
        }
    ) { innerPadding ->
        if (visibleNodes.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .padding(32.dp)
                    .testTag("empty_tags_state"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Default.AccountTree,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text("No hierarchical tags yet", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Create tags like Work › Projects › Q4 or type paths with / to auto-build nested hierarchies.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding()
                    .testTag("tag_tree_list"),
            ) {
                items(visibleNodes, key = { it.tag.id }) { node ->
                    val hasChildren = node.children.isNotEmpty()
                    val isCollapsed = collapsedIds[node.tag.id] == true
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (node.depth * 20).dp)
                            .clickable { onFilterByTag(node.tag.id) }
                            .testTag("tag_row_${node.tag.name}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasChildren) {
                                IconButton(
                                    onClick = { collapsedIds[node.tag.id] = !isCollapsed },
                                    modifier = Modifier.testTag("expand_tag_${node.tag.name}"),
                                ) {
                                    Icon(
                                        if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                        contentDescription = if (isCollapsed) "Expand sub-tags" else "Collapse sub-tags",
                                    )
                                }
                            } else if (node.depth > 0) {
                                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.SubdirectoryArrowRight,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(node.tag.colorHex))
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = node.tag.name,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${node.totalNoteCount} total • ${node.directNoteCount} direct",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (crampedRows) {
                                var menuOpen by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(
                                        onClick = { menuOpen = true },
                                        modifier = Modifier.testTag("tag_menu_${node.tag.name}"),
                                    ) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "Actions for ${node.tag.name}")
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Add sub-tag") },
                                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                            onClick = {
                                                menuOpen = false
                                                createDialogParentId = node.tag.id
                                                showCreateDialog = true
                                            },
                                            modifier = Modifier.testTag("add_child_tag_${node.tag.name}"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Edit") },
                                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                            onClick = {
                                                menuOpen = false
                                                editingTag = node.tag
                                            },
                                            modifier = Modifier.testTag("edit_tag_${node.tag.name}"),
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                menuOpen = false
                                                onDeleteTag(node.tag.id)
                                            },
                                            modifier = Modifier.testTag("delete_tag_${node.tag.name}"),
                                        )
                                    }
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        createDialogParentId = node.tag.id
                                        showCreateDialog = true
                                    },
                                    modifier = Modifier.testTag("add_child_tag_${node.tag.name}"),
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add sub-tag under ${node.tag.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { editingTag = node.tag },
                                    modifier = Modifier.testTag("edit_tag_${node.tag.name}"),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit tag ${node.tag.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = { onDeleteTag(node.tag.id) },
                                    modifier = Modifier.testTag("delete_tag_${node.tag.name}"),
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete tag ${node.tag.name}",
                                        // Quiet like the other row actions; a red bin on every row shouted.
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        val parentLabel = createDialogParentId?.let { tagBreadcrumbs[it] } ?: "Top Level (Root)"
        TagEditorDialog(
            title = if (createDialogParentId == null) "Create Hierarchical Tag" else "New Sub-Tag under $parentLabel",
            initialName = "",
            initialColorHex = TagAccentOptions.first(),
            hint = "Tag name or path (e.g. Work/Projects/Q4)",
            onConfirm = { name, color ->
                onCreateTag(name, createDialogParentId, color)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    editingTag?.let { target ->
        TagEditorDialog(
            title = "Edit Tag \"${target.name}\"",
            initialName = target.name,
            initialColorHex = target.colorHex,
            hint = "Tag name",
            onConfirm = { newName, color ->
                onUpdateTag(target.id, newName, target.parentId, color)
                editingTag = null
            },
            onDismiss = { editingTag = null },
        )
    }
    }
}

@Composable
private fun TagEditorDialog(
    title: String,
    initialName: String,
    initialColorHex: Long,
    hint: String,
    onConfirm: (String, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var selectedColor by remember { mutableLongStateOf(initialColorHex) }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(hint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tag_name_dialog_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TagAccentOptions.forEach { hex ->
                        val isChosen = selectedColor == hex
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .clickable { selectedColor = hex }
                                .padding(3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isChosen) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onConfirm(name, selectedColor) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("tag_dialog_save_button"),
            ) {
                Text("Save")
            }
        }
    )
}

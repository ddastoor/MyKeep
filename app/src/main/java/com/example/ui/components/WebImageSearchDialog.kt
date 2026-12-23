package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.filled.ZoomIn
import com.example.capture.DownloadedWebImage
import com.example.capture.ImageSearchEngine
import com.example.capture.WebImageKeyStore
import com.example.capture.WebImageResult
import com.example.capture.WebImageSearch
import com.example.domain.CaptureAppend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/**
 * Full-height Search Web Images modal (1:1 parity with WebImageDialog.tsx):
 * - Zero-setup free search (Openverse + Wikimedia Commons / Wikipedia)
 * - Optional real Google Images via Serper.dev BYOK key (encrypted on this device only)
 * - "Open Google Images" quick-launch + Paste image URL flow
 * - Multi-select grid with numbered badges -> downloads locally as offline IMAGE attachments
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebImageSearchDialog(
    keyStore: WebImageKeyStore,
    destDir: File,
    targetLabel: String? = null,
    onDismiss: () -> Unit,
    onAdd: suspend (List<DownloadedWebImage>) -> Unit,
    onAddToExisting: ((List<DownloadedWebImage>) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedKey by remember { mutableStateOf(keyStore.getGoogleImagesKey()) }
    var engine by remember { mutableStateOf(if (savedKey.isNotEmpty()) ImageSearchEngine.GOOGLE else ImageSearchEngine.FREE) }
    var query by remember { mutableStateOf("") }
    var lastQuery by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var results by remember { mutableStateOf<List<WebImageResult>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var showKeySetup by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf(savedKey) }
    var pasteUrl by remember { mutableStateOf("") }
    var pastedDownloads by remember { mutableStateOf<List<DownloadedWebImage>>(emptyList()) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }

    fun runSearch(qRaw: String = query, eng: ImageSearchEngine = engine, nextPage: Int = 1, append: Boolean = false) {
        val q = qRaw.trim()
        if (q.isEmpty()) return
        if (eng == ImageSearchEngine.GOOGLE && savedKey.isEmpty()) {
            showKeySetup = true
            error = "Add a free Serper.dev API key below to search Google Images directly, or use Free web search."
            return
        }
        searching = true
        error = null
        if (!append) {
            results = emptyList()
            selectedIds = emptyList()
            notice = null
        }
        scope.launch {
            try {
                val res = WebImageSearch.search(q, eng, nextPage, savedKey)
                lastQuery = q
                page = nextPage
                hasMore = res.hasMore
                notice = res.notice
                results = if (append) {
                    val existing = results.map { it.imageUrl }.toSet()
                    results + res.results.filter { it.imageUrl !in existing }
                } else {
                    res.results
                }
            } catch (e: Exception) {
                error = e.message ?: "Image search failed."
            } finally {
                searching = false
            }
        }
    }

    fun addFromUrl(rawUrl: String) {
        val u = rawUrl.trim()
        if (!CaptureAppend.isAllowedImageUrl(u)) {
            error = "Enter a valid http(s) image link."
            return
        }
        downloading = true
        error = null
        scope.launch {
            try {
                val (file, mime) = WebImageSearch.downloadUrlToFile(u, destDir)
                val fake = WebImageResult(
                    id = "url-${System.currentTimeMillis()}",
                    title = u.substringAfterLast('/').substringBefore('?').ifEmpty { "Web image" },
                    imageUrl = u,
                    thumbnailUrl = u,
                    pageUrl = u,
                    source = runCatching { java.net.URI(u).host.orEmpty().removePrefix("www.") }.getOrDefault("Web"),
                    attribution = "Web",
                )
                pastedDownloads = pastedDownloads + DownloadedWebImage(
                    result = fake,
                    file = file,
                    mimeType = mime,
                    caption = CaptureAppend.sanitizeImageCaption(fake.title, fake.source),
                )
                pasteUrl = ""
            } catch (e: Exception) {
                error = e.message ?: "Couldn't download that image URL."
            } finally {
                downloading = false
            }
        }
    }

    val selectedItems = remember(selectedIds, results) {
        selectedIds.mapNotNull { id -> results.firstOrNull { it.id == id } }
    }
    val totalSelected = selectedItems.size + pastedDownloads.size

    fun collectAndSubmit(toExisting: Boolean) {
        if (totalSelected == 0 || downloading) return
        downloading = true
        error = null
        scope.launch {
            try {
                val allReady = pastedDownloads.toMutableList()
                if (selectedItems.isNotEmpty()) {
                    val (ok, failed) = WebImageSearch.downloadSelected(selectedItems, destDir)
                    allReady += ok
                    if (allReady.isEmpty() && failed.isNotEmpty()) {
                        error = "Couldn't download the selected image(s). Try another result."
                        return@launch
                    }
                }
                if (allReady.isEmpty()) return@launch
                if (toExisting && onAddToExisting != null) {
                    onAddToExisting(allReady)
                } else {
                    onAdd(allReady)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Download failed."
            } finally {
                downloading = false
            }
        }
    }

    val primaryLabel = when {
        downloading -> "Downloading…"
        targetLabel != null -> "Add ${if (totalSelected > 0) "$totalSelected " else ""}to $targetLabel"
        onAddToExisting != null -> "New note ($totalSelected)"
        totalSelected == 1 -> "Add 1 image"
        else -> "Add $totalSelected images"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
                .testTag("web_image_dialog"),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ImageSearch, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Search web images",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("web_image_close")) {
                        Icon(Icons.Default.Close, contentDescription = "Close web image search")
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("Search images (e.g. Goa beach, Sony XM5)…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch(query, engine, 1, false) }),
                        modifier = Modifier.weight(1f).testTag("web_image_query"),
                    )
                    Button(
                        onClick = { runSearch(query, engine, 1, false) },
                        enabled = query.isNotBlank() && !searching,
                        modifier = Modifier.testTag("web_image_search_btn"),
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Search", modifier = Modifier.size(18.dp))
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilterChip(
                        selected = engine == ImageSearchEngine.FREE,
                        onClick = {
                            engine = ImageSearchEngine.FREE
                            error = null
                            if (query.isNotBlank()) runSearch(query, ImageSearchEngine.FREE, 1, false)
                        },
                        label = { Text("Free web") },
                        modifier = Modifier.testTag("web_image_engine_free"),
                    )
                    FilterChip(
                        selected = engine == ImageSearchEngine.GOOGLE,
                        onClick = {
                            engine = ImageSearchEngine.GOOGLE
                            error = null
                            if (savedKey.isEmpty()) showKeySetup = true
                            else if (query.isNotBlank()) runSearch(query, ImageSearchEngine.GOOGLE, 1, false)
                        },
                        label = { Text(if (savedKey.isNotEmpty()) "Google Images" else "Google Images (key)") },
                        modifier = Modifier.testTag("web_image_engine_google"),
                    )
                    TextButton(
                        onClick = { showKeySetup = !showKeySetup },
                        modifier = Modifier.testTag("web_image_key_toggle"),
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (savedKey.isNotEmpty()) "Key ✓" else "Google key")
                    }
                    TextButton(
                        onClick = {
                            val url = WebImageSearch.googleImagesBrowserUrl(query)
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        },
                        modifier = Modifier.testTag("web_image_open_google"),
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open Google")
                    }
                }

                if (showKeySetup) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().testTag("web_image_key_panel"),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Optional Google Images key: get 2,500 free searches at serper.dev (saved encrypted on this device only).",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedTextField(
                                value = keyDraft,
                                onValueChange = { keyDraft = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                placeholder = { Text("Paste Serper.dev API key") },
                                modifier = Modifier.fillMaxWidth().testTag("web_image_key_input"),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val clean = keyDraft.trim()
                                        keyStore.setGoogleImagesKey(clean)
                                        savedKey = clean
                                        engine = ImageSearchEngine.GOOGLE
                                        showKeySetup = false
                                        error = null
                                        if (query.isNotBlank()) runSearch(query, ImageSearchEngine.GOOGLE, 1, false)
                                    },
                                    enabled = keyDraft.isNotBlank(),
                                    modifier = Modifier.testTag("web_image_key_save"),
                                ) { Text("Save key") }
                                if (savedKey.isNotEmpty()) {
                                    TextButton(
                                        onClick = {
                                            keyStore.clearGoogleImagesKey()
                                            savedKey = ""
                                            keyDraft = ""
                                            engine = ImageSearchEngine.FREE
                                            showKeySetup = false
                                        },
                                        modifier = Modifier.testTag("web_image_key_clear"),
                                    ) { Text("Remove") }
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = pasteUrl,
                        onValueChange = { pasteUrl = it },
                        singleLine = true,
                        placeholder = { Text("Or paste an image URL…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (pasteUrl.isNotBlank()) addFromUrl(pasteUrl) }),
                        modifier = Modifier.weight(1f).testTag("web_image_paste_url"),
                    )
                    IconButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                            if (clip.isNotEmpty()) pasteUrl = clip
                        },
                        modifier = Modifier.testTag("web_image_paste_clip"),
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = "Paste URL from clipboard")
                    }
                    FilledTonalButton(
                        onClick = { addFromUrl(pasteUrl) },
                        enabled = pasteUrl.isNotBlank() && !downloading,
                        modifier = Modifier.testTag("web_image_paste_add"),
                    ) { Text("Add") }
                }

                if (pastedDownloads.isNotEmpty()) {
                    Text(
                        "Pasted URLs ready (${pastedDownloads.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("web_image_pasted_count"),
                    )
                }

                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("web_image_error")) }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        searching && results.isEmpty() -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        results.isEmpty() -> {
                            Text(
                                text = if (lastQuery.isNotEmpty()) {
                                    "No images found for “$lastQuery”. Try different keywords or tap Open Google above."
                                } else {
                                    "Search free web images (Openverse + Wikimedia) or add a free Serper.dev key for Google Images."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp).testTag("web_image_empty"),
                            )
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 112.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxSize().testTag("web_image_grid"),
                            ) {
                                itemsIndexed(results, key = { _, it -> it.id }) { idx, item ->
                                    val selIndex = selectedIds.indexOf(item.id)
                                    val isSelected = selIndex >= 0
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        border = BorderStroke(
                                            width = if (isSelected) 2.5.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                            }
                                            .testTag("web_image_tile_$idx"),
                                    ) {
                                        Column {
                                            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f)) {
                                                RemoteWebImage(
                                                    item = item,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(6.dp)
                                                        .size(28.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.58f))
                                                        .clickable(onClickLabel = "Preview full screen") { previewIndex = idx }
                                                        .testTag("web_image_preview_btn_$idx"),
                                                ) {
                                                    Icon(
                                                        Icons.Default.ZoomIn,
                                                        contentDescription = "Preview image full screen",
                                                        tint = androidx.compose.ui.graphics.Color.White,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                                if (isSelected) {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(6.dp)
                                                            .size(24.dp)
                                                            .clip(CircleShape)
                                                            .background(MaterialTheme.colorScheme.primary)
                                                            .border(1.dp, MaterialTheme.colorScheme.onPrimary, CircleShape)
                                                            .testTag("web_image_badge_$idx"),
                                                    ) {
                                                        Text(
                                                            "${selIndex + 1}",
                                                            color = MaterialTheme.colorScheme.onPrimary,
                                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                item.title,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                            Text(
                                                item.source,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 5.dp),
                                            )
                                        }
                                    }
                                }
                                if (hasMore) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                            FilledTonalButton(
                                                onClick = { runSearch(lastQuery.ifEmpty { query }, engine, page + 1, append = true) },
                                                enabled = !searching,
                                                modifier = Modifier.testTag("web_image_more"),
                                            ) {
                                                Text(if (searching) "Loading…" else "Load more")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(4.dp))
                    if (onAddToExisting != null) {
                        OutlinedButton(
                            onClick = { collectAndSubmit(toExisting = true) },
                            enabled = totalSelected > 0 && !downloading,
                            modifier = Modifier.testTag("web_image_add_existing"),
                        ) {
                            Text("Existing note…", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Button(
                        onClick = { collectAndSubmit(toExisting = false) },
                        enabled = totalSelected > 0 && !downloading,
                        modifier = Modifier.testTag("web_image_submit"),
                    ) {
                        Text(primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    previewIndex?.let { startIdx ->
        if (results.isNotEmpty()) {
            WebImagePreviewDialog(
                images = results,
                initialIndex = startIdx,
                isCompleted = { it.id in selectedIds },
                actionLabel = { _, sel -> if (sel) "Selected" else "Select" },
                allowActionWhenCompleted = true,
                onPrimaryAction = { img ->
                    selectedIds = if (img.id in selectedIds) selectedIds - img.id else selectedIds + img.id
                },
                onDismiss = { previewIndex = null },
            )
        }
    }
}

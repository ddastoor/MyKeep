package com.example.ui.components

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
import com.example.insights.DocumentText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A PDF or other document attached to a note: preview, page count, open in another app. */
@Composable
fun DocumentAttachmentRow(attachment: AttachmentEntity, canDelete: Boolean, onDelete: () -> Unit) {
    val context = LocalContext.current
    val file = remember(attachment.localPath) { File(attachment.localPath) }
    val isPdf = attachment.mimeType.contains("pdf") || file.extension.equals("pdf", true)
    var thumb by remember(attachment.id) { mutableStateOf<ImageBitmap?>(null) }
    var pages by remember(attachment.id) { mutableStateOf(0) }
    var expanded by rememberSaveable(attachment.id) { mutableStateOf(false) }
    LaunchedEffect(attachment.id) {
        if (isPdf && file.exists()) withContext(Dispatchers.IO) {
            pages = DocumentText.pageCount(file)
            thumb = DocumentText.pdfThumbnail(file)?.asImageBitmap()
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().testTag("document_${attachment.id}"),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val t = thumb
                if (t != null) {
                    Image(t, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 48.dp, height = 64.dp).clip(RoundedCornerShape(4.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)))
                } else {
                    Icon(if (isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable {
                    if (!file.exists()) return@clickable
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.mimeType.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(Intent.createChooser(view, attachment.caption)) }
                }) {
                    Text(attachment.caption.ifBlank { "Document" }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOfNotNull(
                        if (pages > 0) "$pages page(s)" else null,
                        if (file.exists()) "${(file.length() + 1023) / 1024} KB" else "On another device",
                        if (attachment.transcript.isNotBlank()) "searchable" else null,
                    ).joinToString(" · ")
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (attachment.transcript.isNotBlank()) {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = if (expanded) "Hide text" else "Show text")
                    }
                }
                if (canDelete) IconButton(onClick = onDelete) { Icon(Icons.Default.Close, contentDescription = "Remove document") }
            }
            if (expanded) {
                Text(attachment.transcript.take(4000), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp).testTag("document_text"))
            }
        }
    }
}

/** "Follow up in 3 days / 1 week / 2 weeks" (at 9 am), offered with the reminder presets. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FollowUpChips(onPick: (Long) -> Unit) {
    val options = remember { Insights.followUpOptions() }
    Text("Follow up", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("follow_up_chips")) {
        options.forEach { o -> SuggestionChip(onClick = { onPick(o.at) }, label = { Text(o.label.removePrefix("Follow up ")) }) }
    }
}

/** The cover shown above a note, or nothing. */
@Composable
fun NoteCover(details: NoteWithDetails, height: Int = 140, modifier: Modifier = Modifier) {
    val cover = Insights.parseCover(details.note.coverKey, details.attachments.map { it.id }) ?: return
    when (cover) {
        is Insights.Cover.Gradient -> Box(
            modifier.fillMaxWidth().height(height.dp).background(Brush.linearGradient(listOf(Color(cover.colors.first), Color(cover.colors.second)))).testTag("note_cover"),
        )
        is Insights.Cover.Image -> {
            val att = details.attachments.firstOrNull { it.id == cover.attachmentId } ?: return
            AsyncImage(model = File(att.localPath), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = modifier.fillMaxWidth().height(height.dp).testTag("note_cover"))
        }
    }
}

/** Pick a gradient or one of the note's images as its cover. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoverDialog(details: NoteWithDetails, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val images = details.attachments.filter { (it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING) && File(it.localPath).exists() }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cover") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Insights.COVER_GRADIENTS.forEach { (name, colors) ->
                        Box(
                            Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(8.dp))
                                .background(Brush.linearGradient(listOf(Color(colors.first), Color(colors.second))))
                                .clickable { onPick("grad:$name") }.testTag("cover_grad_$name"),
                        )
                    }
                }
                if (images.isNotEmpty()) {
                    Text("From this note", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        images.forEach { a ->
                            AsyncImage(model = File(a.localPath), contentDescription = a.caption, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(8.dp)).clickable { onPick("img:${a.id}") })
                        }
                    }
                } else {
                    Text("Add a photo or drawing to the note to use it as a cover.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        dismissButton = { if (details.note.coverKey != null) TextButton(onClick = { onPick(null) }) { Text("Remove cover") } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Insights for the open note: related notes (with "Link it"), people, places, dates and other
 * things it mentions, and tags similar notes use; with an AI key, ✨ Deeper insights on top.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoteInsightsPanel(
    details: NoteWithDetails,
    allNotes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    onOpenNote: (String) -> Unit,
    onLinkNote: ((String) -> Unit)?,
    onAddTag: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    /** Whether Deeper insights is available for this note (AI key configured and note not private). */
    hasDeepInsights: Boolean = false,
    /** Increment to expand the panel programmatically (e.g. from the top-bar ✨ AI menu). */
    externalOpenRequest: Int = 0,
    /** ✨ Deeper insights, shown first when the panel is open (only with an AI key). */
    deepInsights: (@Composable () -> Unit)? = null,
    /** Additional photo/content insight cards (e.g. reconstructed QR codes from photos). */
    extraInsights: (@Composable () -> Unit)? = null,
) {
    var open by rememberSaveable(details.note.id) { mutableStateOf(false) }
    var handledOpenReq by remember(details.note.id) { mutableIntStateOf(0) }
    LaunchedEffect(externalOpenRequest) {
        if (externalOpenRequest > handledOpenReq) {
            handledOpenReq = externalOpenRequest
            open = true
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = modifier.fillMaxWidth().testTag("note_insights"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { open = !open }.testTag("note_insights_toggle"),
            ) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text("Insights", style = MaterialTheme.typography.titleSmall)
                    if (!open && !details.note.isPrivate) {
                        Text(
                            if (hasDeepInsights) "Related notes, tags & Deeper insights" else "Related notes, tags and mentions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            if (!open) return@Column
            if (details.note.isPrivate) {
                Text("Locked and sensitive notes aren't analysed.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
                return@Column
            }
            deepInsights?.invoke()
            extraInsights?.invoke()
            val me = remember(details) { INote.from(details) }
            val inotes = remember(allNotes) { allNotes.map(INote::from) }
            val related = remember(me, inotes, tags) { Insights.related(me, inotes, tags) }
            val entities = remember(me) { Insights.extractEntities(Insights.fullText(me)) }
            val suggested = remember(me, inotes, tags) { Insights.suggestTags(me, inotes, tags) }
            val linkedKeys = remember(details) {
                com.example.domain.NoteLinks.linkedTitleKeys(details.note.body, details.checklistItems.map { it.text })
            }
            Text("Related notes", style = MaterialTheme.typography.labelLarge)
            if (related.isEmpty()) Text("No similar notes yet.", style = MaterialTheme.typography.bodySmall)
            related.forEach { r ->
                val isAlreadyLinked = r.note.title.isNotBlank() &&
                    com.example.domain.NoteLinks.normalize(r.note.title) in linkedKeys
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("related_${r.note.id}")) {
                    Column(Modifier.weight(1f).clickable { onOpenNote(r.note.id) }.padding(vertical = 4.dp)) {
                        Text(Insights.noteTitle(r.note), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.reasons.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    if (isAlreadyLinked) {
                        Text(
                            "Linked",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp).testTag("related_linked_${r.note.id}"),
                        )
                    } else if (onLinkNote != null && r.note.title.isNotBlank()) {
                        TextButton(onClick = { onLinkNote(r.note.title) }) { Text("Link it") }
                    }
                }
            }
            if (!entities.isEmpty) {
                Spacer(Modifier.height(8.dp))
                Text("Mentioned", style = MaterialTheme.typography.labelLarge)
                val groups = listOf(
                    "People" to entities.people, "Places" to entities.places, "Dates" to entities.dates, "Amounts" to entities.amounts,
                    "Emails" to entities.emails, "Phones" to entities.phones, "Links" to entities.links, "Topics" to entities.topics,
                ).filter { it.second.isNotEmpty() }
                groups.forEach { (label, values) ->
                    Row(Modifier.padding(vertical = 2.dp)) {
                        Text("$label: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(values.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (suggested.isNotEmpty() && onAddTag != null) {
                Spacer(Modifier.height(8.dp))
                Text("Suggested tags", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggested.forEach { t -> AssistChip(onClick = { onAddTag(t.id) }, label = { Text("+ ${t.name}") }, modifier = Modifier.testTag("suggest_tag_${t.name}")) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

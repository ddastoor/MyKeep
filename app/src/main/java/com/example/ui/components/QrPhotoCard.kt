package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.capture.QrPhotoTools
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Process-wide cache of `attachmentId|path` -> decoded QR payload (or empty string if none). */
private val qrDecodeCache = ConcurrentHashMap<String, String>()

/** Clears the QR scan cache (primarily for tests). */
internal fun clearQrDecodeCache() {
    qrDecodeCache.clear()
}

private suspend fun scanImageAttachmentsForQr(
    context: android.content.Context,
    attachments: List<AttachmentEntity>,
    forceRescan: Boolean = false,
): List<String> {
    val found = LinkedHashSet<String>()
    for (att in attachments) {
        if (att.type != AttachmentType.IMAGE || QrPhotoTools.isCleanQrCaption(att.caption)) continue
        if (att.localPath.isBlank()) continue
        val file = File(att.localPath)
        if (!file.exists()) continue
        val key = "${att.id}|${att.localPath}"
        val cached = if (forceRescan) null else qrDecodeCache[key]
        val decoded = if (cached != null) {
            cached
        } else {
            val hit = QrPhotoTools.decodeQrFromFile(context, file).orEmpty()
            qrDecodeCache[key] = hit
            hit
        }
        if (decoded.isNotBlank()) found += decoded
    }
    return found.toList()
}

/**
 * Automatically scans note photos for QR codes and offers a crisp, reconstructed square QR preview
 * with one-tap "Insert clean QR" right below the note's photo strip.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QrPhotoDetectorBanner(
    attachments: List<AttachmentEntity>,
    manualScanRequest: Int,
    onInsertQr: (String) -> Unit,
    onCopyPayload: (String) -> Unit,
    onManualScanResult: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detectedPayloads by remember { mutableStateOf<List<String>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    val dismissed = remember { mutableStateListOf<String>() }

    val rawPhotoKeys = remember(attachments) {
        attachments
            .filter { it.type == AttachmentType.IMAGE && !QrPhotoTools.isCleanQrCaption(it.caption) && it.localPath.isNotBlank() }
            .map { "${it.id}|${it.localPath}" }
    }

    LaunchedEffect(rawPhotoKeys) {
        if (rawPhotoKeys.isEmpty()) {
            detectedPayloads = emptyList()
            return@LaunchedEffect
        }
        detectedPayloads = scanImageAttachmentsForQr(context, attachments, forceRescan = false)
    }

    LaunchedEffect(manualScanRequest) {
        if (manualScanRequest <= 0) return@LaunchedEffect
        dismissed.clear()
        scanning = true
        val hits = scanImageAttachmentsForQr(context, attachments, forceRescan = true)
        detectedPayloads = hits
        scanning = false
        onManualScanResult(hits.isNotEmpty())
    }

    val pending = remember(detectedPayloads, attachments, dismissed.toList()) {
        detectedPayloads.filter { payload ->
            payload !in dismissed && !QrPhotoTools.hasMatchingCleanQr(attachments, payload)
        }
    }

    if (scanning) {
        Text(
            text = "Scanning photos for QR codes…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(vertical = 4.dp),
        )
    }

    if (pending.isEmpty()) return

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        pending.forEachIndexed { idx, payload ->
            QrDetectedCard(
                payload = payload,
                cardTag = if (idx == 0) "qr_detected_card" else "qr_detected_card_$idx",
                insertTag = if (idx == 0) "insert_clean_qr_button" else "insert_clean_qr_button_$idx",
                alreadyAdded = false,
                onInsert = { onInsertQr(payload) },
                onCopy = { onCopyPayload(payload) },
                onDismiss = { dismissed += payload },
            )
        }
    }
}

/** QR reconstruction block shown inside Insights when a note contains photos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QrInsightsSection(
    attachments: List<AttachmentEntity>,
    onInsertQr: ((String) -> Unit)?,
    onCopyPayload: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rawPhotos = remember(attachments) {
        attachments.filter { it.type == AttachmentType.IMAGE && !QrPhotoTools.isCleanQrCaption(it.caption) && it.localPath.isNotBlank() }
    }
    if (rawPhotos.isEmpty()) return

    var payloads by remember { mutableStateOf<List<String>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }

    LaunchedEffect(rawPhotos.map { "${it.id}|${it.localPath}" }) {
        scanning = true
        payloads = scanImageAttachmentsForQr(context, attachments, forceRescan = false)
        scanning = false
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .testTag("insights_qr_section"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("QR codes in photos", style = MaterialTheme.typography.labelLarge)
            TextButton(
                enabled = !scanning,
                onClick = {
                    scope.launch {
                        scanning = true
                        payloads = scanImageAttachmentsForQr(context, attachments, forceRescan = true)
                        scanning = false
                    }
                },
                modifier = Modifier.testTag("insights_rescan_qr_button"),
            ) {
                Text(if (scanning) "Scanning…" else "Rescan")
            }
        }
        if (payloads.isEmpty() && !scanning) {
            Text(
                "No QR code detected in the attached photos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            payloads.forEach { payload ->
                val added = QrPhotoTools.hasMatchingCleanQr(attachments, payload)
                QrDetectedCard(
                    payload = payload,
                    cardTag = "insights_qr_card",
                    insertTag = "insights_insert_qr_button",
                    alreadyAdded = added,
                    onInsert = if (onInsertQr != null && !added) ({ onInsertQr(payload) }) else null,
                    onCopy = { onCopyPayload(payload) },
                    onDismiss = null,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QrDetectedCard(
    payload: String,
    cardTag: String,
    insertTag: String,
    alreadyAdded: Boolean,
    onInsert: (() -> Unit)?,
    onCopy: () -> Unit,
    onDismiss: (() -> Unit)?,
) {
    val summary = remember(payload) { QrPhotoTools.describePayload(payload) }
    var preview by remember(payload) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(payload) {
        preview = withContext(Dispatchers.Default) {
            runCatching { QrPhotoTools.renderCleanSquareQrBitmap(payload, sizePx = 320) }.getOrNull()
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(cardTag),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .padding(4.dp),
                ) {
                    val bmp = preview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Reconstructed square QR code preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(80.dp),
                        )
                    } else {
                        Icon(Icons.Default.QrCode2, contentDescription = null, tint = Color.Black, modifier = Modifier.size(44.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "QR code detected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (onDismiss != null) {
                            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss QR suggestion", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (summary.subtitle.isNotBlank()) {
                        Text(
                            text = summary.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (alreadyAdded) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clean QR added", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                    }
                } else if (onInsert != null) {
                    Button(
                        onClick = onInsert,
                        modifier = Modifier.testTag(insertTag),
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Insert clean QR")
                    }
                }
                OutlinedButton(
                    onClick = onCopy,
                    modifier = Modifier.testTag("copy_qr_payload_button"),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy")
                }
            }
        }
    }
}

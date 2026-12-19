package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.TextStats
import com.example.ui.theme.EditorialSerifFont

/**
 * Distraction-free, full-screen writing surface. Only the title, the text and a quiet word count
 * are shown. Edits go straight to the note's drafts, so leaving focus mode keeps everything.
 */
@Composable
fun FocusModeEditor(
    title: String,
    body: String,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onExit: () -> Unit,
    background: Color,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onExit)
    val stats = remember(body, title) { TextStats.of(if (title.isBlank()) body else "$title\n$body") }
    val bodyFocus = remember { FocusRequester() }
    var bodyField by rememberSyncedFieldValue(body)
    LaunchedEffect(Unit) { runCatching { bodyFocus.requestFocus() } }

    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("focus_mode"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onExit, modifier = Modifier.testTag("focus_mode_exit")) {
                    Icon(Icons.Default.CloseFullscreen, contentDescription = "Leave focus mode", tint = muted)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = buildString {
                        append("${stats.words} word${if (stats.words == 1) "" else "s"}")
                        append("  ·  ${stats.characters} characters")
                        if (stats.readingMinutes > 0) append("  ·  ${stats.readingMinutes} min read")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = muted.copy(alpha = 0.8f),
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .testTag("focus_word_count"),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    BasicTextField(
                        value = title,
                        onValueChange = onTitleChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = EditorialSerifFont,
                            fontSize = 30.sp,
                            lineHeight = 38.sp,
                            color = onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("focus_title_input"),
                        decorationBox = { inner ->
                            if (title.isEmpty()) {
                                Text("Title", style = TextStyle(fontFamily = EditorialSerifFont, fontSize = 30.sp), color = muted.copy(alpha = 0.5f))
                            }
                            inner()
                        },
                    )
                    BasicTextField(
                        value = bodyField,
                        onValueChange = { newValue ->
                            val changed = newValue.text != bodyField.text
                            bodyField = newValue
                            if (changed) onBodyChange(newValue.text)
                        },
                        textStyle = TextStyle(
                            fontFamily = EditorialSerifFont,
                            fontSize = 19.sp,
                            lineHeight = 31.sp,
                            color = onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(bodyFocus)
                            .testTag("focus_body_input"),
                        decorationBox = { inner ->
                            if (bodyField.text.isEmpty()) {
                                Text(
                                    "Start writing…",
                                    style = TextStyle(fontFamily = EditorialSerifFont, fontSize = 19.sp),
                                    color = muted.copy(alpha = 0.5f),
                                )
                            }
                            inner()
                        },
                    )
                    Spacer(Modifier.height(240.dp))
                }
            }
        }
    }
}

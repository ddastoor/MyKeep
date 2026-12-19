package com.example.wear

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Create
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Checkbox
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.example.wearprotocol.WearChecklist
import com.example.wearprotocol.WearCommand
import kotlinx.coroutines.launch

class WearMainActivity : ComponentActivity() {

    private lateinit var data: WatchData

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        data = WatchData(this)
        setContent { MaterialTheme { WearApp(data) } }
    }

    override fun onStart() {
        super.onStart()
        data.start()
        lifecycleScope.launch { data.refresh() }
    }

    override fun onStop() {
        data.stop()
        super.onStop()
    }
}

private fun speechIntent(prompt: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)

/** Launches dictation and hands back the recognised text. */
@Composable
private fun rememberDictation(onText: (String) -> Unit) =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let(onText)
        }
    }

@Composable
private fun WearApp(data: WatchData) {
    val navController = rememberSwipeDismissableNavController()
    val lists by data.checklists.collectAsStateWithLifecycle()
    val phoneConnected by data.phoneConnected.collectAsStateWithLifecycle()

    SwipeDismissableNavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(lists, phoneConnected, data, onOpen = { navController.navigate("list/$it") })
        }
        composable("list/{id}") { entry ->
            val id = entry.arguments?.getString("id")
            val list = lists?.firstOrNull { it.id == id }
            ChecklistScreen(list, data)
        }
    }
}

@Composable
private fun HomeScreen(
    lists: List<WearChecklist>?,
    phoneConnected: Boolean,
    data: WatchData,
    onOpen: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val dictate = rememberDictation { text ->
        scope.launch {
            val queued = data.send(WearCommand.NewNote(text))
            Toast.makeText(context, if (queued) "Saved to MyKeep" else "Couldn't save the note", Toast.LENGTH_SHORT).show()
        }
    }
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text("MyKeep") } }
            item {
                Chip(
                    onClick = { runCatching { dictate.launch(speechIntent("Say your note")) } },
                    label = { Text("Dictate a note") },
                    icon = { Icon(Icons.Default.Create, contentDescription = null) },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (!phoneConnected) {
                item {
                    Text(
                        "Phone not connected. Changes will sync when it's back.",
                        style = MaterialTheme.typography.caption2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            when {
                lists == null -> item { Text("Loading…") }
                lists.isEmpty() -> item {
                    Text(
                        "No checklists yet. Make one in MyKeep on your phone.",
                        style = MaterialTheme.typography.caption1,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> items(lists, key = { it.id }) { list ->
                    Chip(
                        onClick = { onOpen(list.id) },
                        label = { Text(list.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = {
                            Text(if (list.openCount == 0) "All done" else "${list.openCount} left")
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistScreen(list: WearChecklist?, data: WatchData) {
    val scope = rememberCoroutineScope()
    val listState = rememberScalingLazyListState()
    val addItem = rememberDictation { text ->
        if (list != null) scope.launch { data.send(WearCommand.AddItem(list.id, text)) }
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
            if (list == null) {
                item { Text("This checklist is no longer on your phone.", textAlign = TextAlign.Center) }
                return@ScalingLazyColumn
            }
            item { ListHeader { Text(list.title, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
            // Unticked first, like a shopping trip.
            val ordered = list.items.filterNot { it.checked } + list.items.filter { it.checked }
            items(ordered, key = { it.id }) { item ->
                ToggleChip(
                    checked = item.checked,
                    onCheckedChange = { checked -> scope.launch { data.toggle(list.id, item.id, checked) } },
                    label = { Text(item.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                    toggleControl = { Checkbox(checked = item.checked) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { runCatching { addItem.launch(speechIntent("Add an item")) } },
                    label = { Text("Add item") },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

package com.example.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.Routes

/** Drawer entries for the knowledge and insight features (the web's drawer has the same). */
@Composable
fun InsightDrawerItems(onNavigate: (String) -> Unit) {
    Text(
        "INSIGHTS",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp),
    )
    Item("Ask MyKeep", Icons.Default.QuestionAnswer, "drawer_ask") { onNavigate(Routes.ASK) }
    Item("Dashboard", Icons.Default.Dashboard, "drawer_dashboard") { onNavigate(Routes.DASHBOARD) }
    Item("Today's journal", Icons.Default.AutoStories, "drawer_journal") { onNavigate(Routes.ACTION_JOURNAL) }
    Item("Habits", Icons.Default.TaskAlt, "drawer_habits") { onNavigate(Routes.HABITS) }
    Item("Random note", Icons.Default.Shuffle, "drawer_random") { onNavigate(Routes.ACTION_RANDOM) }
    Item("Knowledge graph", Icons.Default.Hub, "drawer_graph") { onNavigate(Routes.GRAPH) }
    Item("Map", Icons.Default.Map, "drawer_map") { onNavigate(Routes.MAP) }
    Item("Statistics", Icons.Default.BarChart, "drawer_stats") { onNavigate(Routes.STATS) }
    Item("Spending & receipts", Icons.AutoMirrored.Filled.ReceiptLong, "drawer_spending") { onNavigate(Routes.SPENDING) }
    Item("Send clipboard to my devices", Icons.Default.ContentPaste, "drawer_send_clip") { onNavigate(Routes.ACTION_SEND_CLIP) }
    Item("Floating quick note", Icons.Default.PictureInPicture, "drawer_floating_note") { onNavigate(Routes.ACTION_FLOATING_NOTE) }
}

@Composable
private fun Item(label: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, contentDescription = null) },
        selected = false,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

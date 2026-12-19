package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.Recurrence
import java.util.Calendar

private enum class RepeatChoice(val label: String) { OFF("Off"), DAILY("Daily"), WEEKLY("Weekly"), MONTHLY("Monthly") }

/**
 * Picks the schedule for a recurring note. At each reset (local midnight) ticked checklist items
 * and Markdown tasks are unticked; the state before the reset is kept in version history.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecurrenceDialog(
    current: Recurrence?,
    onSave: (Recurrence?) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { Calendar.getInstance() }
    var choice by remember {
        mutableStateOf(
            when (current) {
                null -> RepeatChoice.OFF
                Recurrence.Daily -> RepeatChoice.DAILY
                is Recurrence.Weekly -> RepeatChoice.WEEKLY
                is Recurrence.Monthly -> RepeatChoice.MONTHLY
            }
        )
    }
    var weekday by remember {
        mutableIntStateOf((current as? Recurrence.Weekly)?.dayOfWeek ?: today.get(Calendar.DAY_OF_WEEK))
    }
    var monthDay by remember {
        mutableIntStateOf((current as? Recurrence.Monthly)?.dayOfMonth ?: today.get(Calendar.DAY_OF_MONTH))
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repeat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Unticks every item at the start of each period, so the list is ready to use again.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RepeatChoice.entries.forEach { option ->
                        FilterChip(
                            selected = choice == option,
                            onClick = { choice = option },
                            label = { Text(option.label) },
                            modifier = Modifier.testTag("repeat_choice_${option.name.lowercase()}"),
                        )
                    }
                }
                when (choice) {
                    RepeatChoice.WEEKLY -> {
                        Text("Reset on", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val firstDay = today.firstDayOfWeek
                            (0 until 7).map { ((firstDay - 1 + it) % 7) + 1 }.forEach { day ->
                                FilterChip(
                                    selected = weekday == day,
                                    onClick = { weekday = day },
                                    label = { Text(Recurrence.dayName(day).take(3)) },
                                    modifier = Modifier.testTag("repeat_weekday_$day"),
                                )
                            }
                        }
                    }
                    RepeatChoice.MONTHLY -> {
                        Text("Reset on day $monthDay of each month", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(1, 15, today.get(Calendar.DAY_OF_MONTH)).distinct().sorted().forEach { day ->
                                FilterChip(
                                    selected = monthDay == day,
                                    onClick = { monthDay = day },
                                    label = { Text(if (day == today.get(Calendar.DAY_OF_MONTH)) "$day (today)" else "$day") },
                                )
                            }
                        }
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        when (choice) {
                            RepeatChoice.OFF -> null
                            RepeatChoice.DAILY -> Recurrence.Daily
                            RepeatChoice.WEEKLY -> Recurrence.Weekly(weekday)
                            RepeatChoice.MONTHLY -> Recurrence.Monthly(monthDay)
                        }
                    )
                },
                modifier = Modifier.testTag("repeat_save_button"),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}


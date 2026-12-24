package dev.johboh.workouttracker.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private fun LocalDate.utcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** Picks a day, at most [latest]. [confirm]: the button's text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerDialog(title: String, initial: LocalDate, latest: LocalDate, onDismiss: () -> Unit, onPicked: (LocalDate) -> Unit, confirm: String = "OK") {
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.utcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = !day(utcTimeMillis).isAfter(latest)
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPicked(state.selectedDateMillis?.let(::day) ?: initial) }, modifier = Modifier.testTag("date_ok")) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state = state, title = { Text(title, modifier = Modifier.testTag("date_title")) }) }
}

/**
 * Picks a date, then a time of day, in the phone's time zone. Dates after [latest] cannot be
 * chosen (a workout cannot start or end in the future).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimePickerDialog(
    title: String,
    initial: Long,
    latest: Long,
    onDismiss: () -> Unit,
    onPicked: (Long) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val start = Instant.ofEpochMilli(initial).atZone(zone)
    val lastDay = Instant.ofEpochMilli(latest).atZone(zone).toLocalDate()
    var date by remember { mutableStateOf<LocalDate?>(null) }

    if (date == null) {
        DayPickerDialog(title, start.toLocalDate(), lastDay, onDismiss, onPicked = { date = it }, confirm = "Next")
    } else {
        val state = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    val t = date!!.atTime(LocalTime.of(state.hour, state.minute)).atZone(zone).toInstant().toEpochMilli()
                    onPicked(t)
                }, modifier = Modifier.testTag("time_ok")) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
}

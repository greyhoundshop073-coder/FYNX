package com.fynx.app.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val calendarFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

private fun isValidCalendarDate(value: String): Boolean {
    return try {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val parsed = formatter.parse(value)
        parsed != null && formatter.format(parsed) == value
    } catch (_: Exception) { false }
}

private fun isValidCalendarTime(value: String): Boolean {
    return try {
        val formatter = SimpleDateFormat("HH:mm", Locale.US).apply { isLenient = false }
        val parsed = formatter.parse(value)
        parsed != null && formatter.format(parsed) == value
    } catch (_: Exception) { false }
}
private const val PREFS = "fynx_calendar_events"

data class FynxCalendarEvent(val id: Long, val title: String, val date: String, val time: String = "", val notes: String = "", val repeat: String = "None")

private fun accountKey(context: Context): String =
    FynxAuthStore.accountStorageKey(context)?.let { it.trim().lowercase().map { c -> if (c.isLetterOrDigit()) c else '_' }.joinToString("").take(80).ifBlank { "account" } } ?: "signed_out"

private fun eventsKey(context: Context) = "events_${accountKey(context)}"

private fun encode(events: List<FynxCalendarEvent>) = events.joinToString("\n") { listOf(it.id, it.title, it.date, it.time, it.notes, it.repeat).joinToString("|") { v -> v.toString().replace("|", "/").replace("\n", " ") } }
private fun decode(raw: String) = raw.replace("\\n", "\n").lineSequence().mapNotNull { line ->
    val x = line.split("|", limit = 6)
    when {
        x.size == 6 -> x[0].toLongOrNull()?.let { FynxCalendarEvent(it, x[1], x[2], x[3], x[4], x[5]) }
        x.size == 5 -> x[0].toLongOrNull()?.let { FynxCalendarEvent(it, x[1], x[2], x[3], x[4]) }
        else -> null
    }
}.toList()
private fun save(c: Context, e: List<FynxCalendarEvent>) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(eventsKey(c), encode(e)).apply()

@Composable
fun CalendarPanel() {
    val c = LocalContext.current
    var offset by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(calendarFormat.format(Calendar.getInstance().time)) }
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("None") }
    var validationError by remember { mutableStateOf<String?>(null) }
    var events by remember { mutableStateOf(decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(eventsKey(c), "") ?: "")) }
    var nextId by remember { mutableLongStateOf((events.maxOfOrNull { it.id } ?: 0) + 1) }
    var editing by remember { mutableStateOf<FynxCalendarEvent?>(null) }

    if (editing != null) {
        EventEditor(editing!!, { editing = null }) { u ->
            CalendarReminderScheduler.cancel(c, u.id)
            events = events.map { if (it.id == u.id) u else it }
            save(c, events)
            CalendarReminderScheduler.schedule(c, u)
            selected = u.date
            editing = null
        }
        return
    }

    val month = Calendar.getInstance().apply { add(Calendar.MONTH, offset); set(Calendar.DAY_OF_MONTH, 1) }
    val cells = List(month.get(Calendar.DAY_OF_WEEK) - 1) { null } + (1..month.getActualMaximum(Calendar.DAY_OF_MONTH)).map { it }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth(), shape = FynxDesign.LargeCardShape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { offset-- }, shape = FynxDesign.ControlShape) { Text("‹") }
                    Text(SimpleDateFormat("MMMM yyyy", Locale.US).format(month.time), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { offset++ }, shape = FynxDesign.ControlShape) { Text("›") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("S", "M", "T", "W", "T", "F", "S").forEach { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge) }
                }
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        week.forEach { day ->
                            if (day == null) Spacer(Modifier.size(40.dp)) else {
                                val d = Calendar.getInstance().apply { set(month.get(Calendar.YEAR), month.get(Calendar.MONTH), day) }
                                val ds = calendarFormat.format(d.time)
                                OutlinedButton(onClick = { selected = ds }, modifier = Modifier.size(40.dp), contentPadding = PaddingValues(0.dp), shape = FynxDesign.ControlShape, border = BorderStroke(1.dp, if (selected == ds) MaterialTheme.colorScheme.primary else FynxDesign.Outline), colors = ButtonDefaults.outlinedButtonColors(containerColor = if (selected == ds) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, contentColor = if (selected == ds) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)) { Text(day.toString()) }
                            }
                        }
                    }
                }
            }
        }
        Text("Events for $selected", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(title, { title = it; validationError = null }, label = { Text("Event title") }, singleLine = true, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth())
        validationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(time, { time = it; validationError = null }, label = { Text("Time (24-hour, optional)") }, singleLine = true, shape = FynxDesign.ControlShape, modifier = Modifier.weight(1f))
            Button(onClick = {
                val t = title.trim()
                when {
                    t.isEmpty() -> validationError = "Enter an event title."
                    time.isNotBlank() && !isValidCalendarTime(time.trim()) -> validationError = "Use a valid 24-hour time, for example 09:30."
                    else -> {
                        val e = FynxCalendarEvent(nextId++, t, selected, time.trim(), notes.trim(), repeat)
                        events = events + e
                        save(c, events)
                        CalendarReminderScheduler.schedule(c, e)
                        title = ""; time = ""; notes = ""; repeat = "None"; validationError = null
                    }
                }
            }, shape = FynxDesign.ControlShape) { Text("Add") }
        }
        OutlinedTextField(notes, { notes = it }, label = { Text("Details / notes") }, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth(), minLines = 2)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Repeat: $repeat", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { repeat = when (repeat) { "None" -> "Daily"; "Daily" -> "Weekly"; "Weekly" -> "Monthly"; "Monthly" -> "Yearly"; else -> "None" } }, shape = FynxDesign.ControlShape) { Text("Change") }
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(events.filter { it.date == selected }, key = { it.id }) { e ->
                Card(modifier = Modifier.fillMaxWidth(), shape = FynxDesign.CardShape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(e.title, style = MaterialTheme.typography.titleMedium)
                        if (e.time.isNotBlank()) Text(e.time, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e.repeat != "None") Text("Repeats ${e.repeat.lowercase()}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        if (e.notes.isNotBlank()) Text(e.notes, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row {
                            TextButton(onClick = { editing = e }, shape = FynxDesign.ControlShape) { Text("Edit") }
                            TextButton(onClick = { CalendarReminderScheduler.cancel(c, e.id); events = events.filterNot { it.id == e.id }; save(c, events) }, shape = FynxDesign.ControlShape) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventEditor(e: FynxCalendarEvent, onCancel: () -> Unit, onSave: (FynxCalendarEvent) -> Unit) {
    var title by remember(e) { mutableStateOf(e.title) }
    var date by remember(e) { mutableStateOf(e.date) }
    var time by remember(e) { mutableStateOf(e.time) }
    var notes by remember(e) { mutableStateOf(e.notes) }
    var repeat by remember(e) { mutableStateOf(e.repeat) }
    var validationError by remember(e) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = onCancel, shape = FynxDesign.ControlShape) { Text("Cancel") }
            Text("Edit event", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = {
                val cleanDate = date.trim()
                val cleanTime = time.trim()
                when {
                    title.isBlank() -> validationError = "Enter an event title."
                    !isValidCalendarDate(cleanDate) -> validationError = "Use a valid date in YYYY-MM-DD format."
                    cleanTime.isNotBlank() && !isValidCalendarTime(cleanTime) -> validationError = "Use a valid 24-hour time, for example 09:30."
                    else -> { validationError = null; onSave(e.copy(title = title.trim(), date = cleanDate, time = cleanTime, notes = notes.trim(), repeat = repeat)) }
                }
            }, shape = FynxDesign.ControlShape) { Text("Save") }
        }
        HorizontalDivider(color = FynxDesign.Outline)
        validationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        OutlinedTextField(title, { title = it; validationError = null }, label = { Text("Event title") }, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(date, { date = it; validationError = null }, label = { Text("Date (YYYY-MM-DD)") }, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(time, { time = it; validationError = null }, label = { Text("Time (24-hour, optional)") }, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text("Details / notes") }, shape = FynxDesign.ControlShape, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Repeat: $repeat", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { repeat = when (repeat) { "None" -> "Daily"; "Daily" -> "Weekly"; "Weekly" -> "Monthly"; "Monthly" -> "Yearly"; else -> "None" } }, shape = FynxDesign.ControlShape) { Text("Change") }
        }
    }
}

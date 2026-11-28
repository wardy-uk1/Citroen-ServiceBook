package dev.vantara.servicebook.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.DocLink
import dev.vantara.servicebook.data.Due
import dev.vantara.servicebook.data.Reminders
import dev.vantara.servicebook.data.ServiceRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy")
fun fmtDate(d: LocalDate): String = d.format(DATE)
fun fmtMiles(m: Int): String = "%,d miles".format(m)

/** A manual page waiting to be attached to the next new job (set by "Log this job" on a document). */
object ServiceDraft {
    var doc: DocLink? = null
}

/** One line saying when the next service is due, and how urgent it is. */
fun dueLine(due: Due): String {
    val days = due.daysLeft()
    val parts = mutableListOf<String>()
    due.date?.let { d ->
        parts += when {
            days == null -> fmtDate(d)
            days < 0 -> "overdue since ${fmtDate(d)}"
            days == 0L -> "due today"
            days <= 60 -> "due ${fmtDate(d)} (in $days days)"
            else -> "due ${fmtDate(d)}"
        }
    }
    due.mileage?.let { parts += (if (due.date == null) "due at " else "or at ") + fmtMiles(it) }
    return "Service " + parts.joinToString(" ")
}

@Composable
fun dueColor(due: Due): Color {
    val days = due.daysLeft()
    return when {
        days != null && days < 0 -> MaterialTheme.colorScheme.error
        days != null && days <= Reminders.SOON_DAYS -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
fun ServiceHistoryScreen(nav: NavHostController, vin: String) {
    val cars by app.garage.cars.collectAsState()
    val all by app.services.records.collectAsState()
    val car = cars.firstOrNull { it.vin == vin }
    val list = app.services.forCar(vin, all)
    val due = app.services.due(vin, all)

    Scaffold(
        topBar = { Bar(car?.name ?: vin, "Service history", onBack = { nav.popBackStack() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { ServiceDraft.doc = null; nav.navigate(Routes.service(vin, "new")) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Add job") },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Next service", style = MaterialTheme.typography.titleMedium)
                            if (due != null) {
                                Text(dueLine(due).removePrefix("Service "), color = dueColor(due), fontWeight = FontWeight.SemiBold)
                                Text("Set by “${due.from.title}” on ${fmtDate(due.from.date)}", style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("Not set. When you log a job, add when the next service is due and you’ll get a reminder.", style = MaterialTheme.typography.bodySmall)
                            }
                            app.services.lastMileage(vin)?.let { Text("Last recorded mileage: ${fmtMiles(it)}", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                if (list.isEmpty()) {
                    item {
                        Text(
                            "No jobs yet. Tap Add job to record a service, MOT or repair. You can also tap Log this job on any repair procedure.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
                items(list, key = { it.id }) { r ->
                    ListItem(
                        headlineContent = { Text(r.title, fontWeight = FontWeight.Medium) },
                        supportingContent = {
                            Column {
                                Text(listOfNotNull(fmtDate(r.date), r.mileage?.let(::fmtMiles), r.cost.ifBlank { null }).joinToString(" · "))
                                if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                        },
                        modifier = Modifier.clickable { nav.navigate(Routes.service(vin, r.id)) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun LocalDate.toMillis() = toEpochDay() * 86_400_000L
private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
private fun digits(s: String) = s.filter(Char::isDigit).take(7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: String, value: LocalDate?, onChange: (LocalDate?) -> Unit, modifier: Modifier = Modifier, clearable: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Filled.Event, null)
        Spacer(Modifier.width(6.dp))
        Text(value?.let { "$label: ${fmtDate(it)}" } ?: "$label: not set")
    }
    if (open) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (value ?: LocalDate.now()).toMillis())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onChange(it.toLocalDate()) }; open = false }) { Text("OK") } },
            dismissButton = {
                Row {
                    if (clearable) TextButton(onClick = { onChange(null); open = false }) { Text("Clear") }
                    TextButton(onClick = { open = false }) { Text("Cancel") }
                }
            },
        ) { DatePicker(state) }
    }
}

private val COMMON_JOBS = listOf("Full service", "Interim service", "Oil & filter change", "MOT", "Brake pads", "Tyres", "Timing belt", "Battery")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ServiceEditScreen(nav: NavHostController, vin: String, id: String) {
    val existing = remember(id) { if (id == "new") null else app.services.get(id) }
    val doc = remember(id) { existing?.doc ?: if (id == "new") ServiceDraft.doc.also { ServiceDraft.doc = null } else null }
    val car = app.garage.cars.value.firstOrNull { it.vin == vin }

    var title by rememberSaveable { mutableStateOf(existing?.title ?: doc?.title ?: "") }
    var date by rememberSaveable { mutableStateOf(existing?.date ?: LocalDate.now()) }
    var mileage by rememberSaveable { mutableStateOf(existing?.mileage?.toString() ?: "") }
    var cost by rememberSaveable { mutableStateOf(existing?.cost ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var nextDate by rememberSaveable { mutableStateOf(existing?.nextDate) }
    var nextMileage by rememberSaveable { mutableStateOf(existing?.nextMileage?.toString() ?: "") }
    var deleting by remember { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save() {
        val r = ServiceRecord(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            vin = vin,
            date = date,
            mileage = mileage.toIntOrNull(),
            title = title.trim().ifEmpty { "Service" },
            notes = notes.trim(),
            cost = cost.trim(),
            nextDate = nextDate,
            nextMileage = nextMileage.toIntOrNull(),
            doc = doc,
        )
        app.services.put(r)
        if (r.nextDate != null && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        nav.popBackStack()
    }

    Scaffold(topBar = {
        Bar(if (existing == null) "Add job" else "Edit job", car?.name, onBack = { nav.popBackStack() }) {
            if (existing != null) IconButton(onClick = { deleting = true }) { Icon(Icons.Filled.Delete, "Delete job") }
            TextButton(onClick = { save() }) { Text("Save") }
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    title, { title = it }, label = { Text("What was done") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                if (existing == null && doc == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        COMMON_JOBS.forEach { j -> AssistChip(onClick = { title = j }, label = { Text(j) }) }
                    }
                }
                DateField("Date", date, { if (it != null) date = it }, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        mileage, { mileage = digits(it) }, label = { Text("Mileage") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = { app.services.lastMileage(vin)?.let { Text("Last: ${fmtMiles(it)}") } },
                    )
                    OutlinedTextField(cost, { cost = it }, label = { Text("Cost") }, placeholder = { Text("£") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    notes, { notes = it }, label = { Text("Notes") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    placeholder = { Text("Parts used, garage, oil grade…") },
                )

                doc?.let { d ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Procedure followed", style = MaterialTheme.typography.labelMedium)
                                Text(d.title, style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton(onClick = { nav.navigate(Routes.doc(d.ldp, d.variantKey, d.ref)) }) { Text("Open") }
                        }
                    }
                }

                HorizontalDivider()
                Text("Next service", style = MaterialTheme.typography.titleMedium)
                Text("Optional. You’ll get a reminder two weeks before the date.", style = MaterialTheme.typography.bodySmall)
                DateField("Due", nextDate, { nextDate = it }, Modifier.fillMaxWidth(), clearable = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { nextDate = date.plusMonths(6) }, label = { Text("In 6 months") })
                    AssistChip(onClick = { nextDate = date.plusYears(1) }, label = { Text("In 1 year") })
                    AssistChip(onClick = { nextDate = date.plusYears(2) }, label = { Text("In 2 years") })
                }
                OutlinedTextField(
                    nextMileage, { nextMileage = digits(it) }, label = { Text("Or at mileage") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                mileage.toIntOrNull()?.let { m ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(6_000, 10_000, 12_500, 20_000).forEach { add ->
                            AssistChip(onClick = { nextMileage = (m + add).toString() }, label = { Text("+%,d".format(add)) })
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { save() }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (deleting && existing != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this job?") },
            text = { Text("“${existing.title}” on ${fmtDate(existing.date)} will be removed from the service history.") },
            confirmButton = { TextButton(onClick = { app.services.delete(existing.id); deleting = false; nav.popBackStack() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

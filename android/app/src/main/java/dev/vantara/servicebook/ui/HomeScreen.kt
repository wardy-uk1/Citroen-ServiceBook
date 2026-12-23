package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.Car
import dev.vantara.servicebook.data.Updater
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    val cars by app.garage.cars.collectAsState()
    val installed by app.packs.installed.collectAsState()
    val services by app.services.records.collectAsState()
    val marks by app.bookmarks.all.collectAsState()
    var vin by rememberSaveable { mutableStateOf("") }
    val recent by app.recent.docs.collectAsState()
    var browseOpen by rememberSaveable { mutableStateOf(app.garage.cars.value.isEmpty()) }
    var modelFilter by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    var crash by remember { mutableStateOf(dev.vantara.servicebook.CrashLog.read(context)) }
    val update by app.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.updater.check(manual = false) }
    fun toast(msg: String) = android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
    val backupTo = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) scope.launch {
            try { app.backup.write(uri); toast("Backup saved.") } catch (e: Exception) { toast("Backup failed: ${friendly(e)}") }
        }
    }
    val restoreFrom = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) scope.launch {
            try {
                val r = app.backup.restore(uri)
                toast(
                    if (r.cars == 0 && r.jobs == 0 && r.bookmarks == 0) "That backup is empty."
                    else "Restored ${r.cars} car${if (r.cars == 1) "" else "s"} (${r.newCars} new), ${r.jobs} service job${if (r.jobs == 1) "" else "s"} (${r.newJobs} new)" +
                        (if (r.bookmarks > 0) " and ${r.bookmarks} bookmark${if (r.bookmarks == 1) "" else "s"} (${r.newBookmarks} new)." else "."),
                )
            } catch (e: Exception) { toast("Couldn’t restore: ${friendly(e)}") }
        }
    }

    Scaffold(topBar = {
        Bar("Citroën ServiceBook") {
            IconButton(onClick = { nav.navigate(Routes.DOWNLOADS) }) { Icon(Icons.Filled.Download, "Offline downloads") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Check for updates") },
                        onClick = { menu = false; scope.launch { app.updater.check(manual = true) } },
                    )
                    DropdownMenuItem(text = { Text("Back up…") }, onClick = { menu = false; backupTo.launch(app.backup.suggestedName()) })
                    DropdownMenuItem(text = { Text("Restore from backup…") }, onClick = { menu = false; restoreFrom.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) })
                    DropdownMenuItem(text = { Text("Version ${app.updater.currentVersion}") }, onClick = { menu = false }, enabled = false)
                }
            }
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 960.dp).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (update !is Updater.State.Idle) {
                    item(key = "update") {
                        UpdateCard(
                            update,
                            onDownload = { scope.launch { app.updater.download(it) } },
                            onInstall = { apk ->
                                try { app.updater.install(apk) } catch (e: Exception) {
                                    android.widget.Toast.makeText(context, "Couldn’t open the installer: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                            onDismiss = { app.updater.dismiss() },
                        )
                    }
                }
                crash?.let { report ->
                    item(key = "crash") {
                        CrashCard(report, onDismiss = { dev.vantara.servicebook.CrashLog.clear(context); crash = null })
                    }
                }
                item {
                    // Compact VIN search: one row. The longer explanation only shows until a car is saved.
                    val find = { if (vin.isNotEmpty()) nav.navigate(Routes.vin(vin)) }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = vin,
                                onValueChange = { vin = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(17) },
                                placeholder = { Text(if (cars.isEmpty()) "Enter your VIN" else "Find a car by VIN") },
                                leadingIcon = { Icon(Icons.Filled.Search, null) },
                                trailingIcon = { IconButton(onClick = { nav.navigate(Routes.SCAN) }) { Icon(Icons.Filled.CameraAlt, "Scan VIN with camera") } },
                                singleLine = true,
                                shape = MaterialTheme.shapes.extraLarge,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search, autoCorrectEnabled = false),
                                keyboardActions = KeyboardActions(onSearch = { find() }),
                                modifier = Modifier.weight(1f),
                            )
                            if (vin.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Button(onClick = find) { Text("Find") }
                            }
                        }
                        if (cars.isEmpty()) Text(
                            "Your VIN is on your V5C logbook, at the bottom of the windscreen and on the door pillar. Tap the camera to scan it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                }

                if (cars.isNotEmpty()) {
                    item { Text("My garage", style = MaterialTheme.typography.titleLarge) }
                    items(cars, key = { it.vin }) { car ->
                        val repo = app.catalog.byLdp(car.ldp)?.repo
                        CarCard(car, offline = repo != null && installed.containsKey(repo),
                            due = app.services.due(car.vin, services),
                            bookmarks = app.bookmarks.forVariant(car.ldp, car.variantKey, marks).size,
                            onOpen = { nav.navigate(Routes.variant(car.ldp, car.variantKey)) },
                            onHistory = { nav.navigate(Routes.history(car.vin)) },
                            onDownload = { nav.navigate(Routes.DOWNLOADS) })
                    }
                }

                if (recent.isNotEmpty()) {
                    item(key = "recent") {
                        RecentCard(recent.take(5),
                            onOpen = { d -> nav.navigate(if (d.ldp == dev.vantara.servicebook.data.Wm.LDP) Routes.wmRead(d.ref) else Routes.doc(d.ldp, d.variantKey, d.ref)) },
                            onClear = { app.recent.clear() })
                    }
                }

                // All models: folded away once you have a car, with a filter box.
                // Every other make, from workshop-manuals.com
                item(key = "wm") {
                    Card(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.WM) }) {
                        ListItem(
                            leadingContent = { Icon(Icons.Outlined.MenuBook, null, tint = MaterialTheme.colorScheme.primary) },
                            headlineContent = { Text("Workshop manuals – every make", style = MaterialTheme.typography.titleMedium) },
                            supportingContent = { Text("Ford, VW, BMW, Vauxhall and 58 more, from workshop-manuals.com", style = MaterialTheme.typography.bodySmall) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                }
                item(key = "browse") {
                    Row(
                        Modifier.fillMaxWidth().clickable { browseOpen = !browseOpen }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Browse all models", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        Text("${app.catalog.models.size}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (browseOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (browseOpen) "Hide models" else "Show models")
                    }
                }
                if (browseOpen) item(key = "filter") {
                    OutlinedTextField(
                        value = modelFilter, onValueChange = { modelFilter = it },
                        placeholder = { Text("Filter, e.g. C4, Berlingo, Xsara") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = { if (modelFilter.isNotEmpty()) IconButton(onClick = { modelFilter = "" }) { Icon(Icons.Filled.Clear, "Clear filter") } },
                        singleLine = true, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (browseOpen) app.catalog.groups.forEach { (group, all) ->
                    val f = modelFilter.trim()
                    val models = if (f.isEmpty()) all else all.filter { it.name.contains(f, ignoreCase = true) }
                    if (models.isEmpty()) return@forEach
                    item(key = "g-$group") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(group, style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                models.forEach { m ->
                                    OutlinedButton(onClick = { nav.navigate(Routes.model(m.ldp)) }) {
                                        if (installed.containsKey(m.repo)) {
                                            Icon(Icons.Filled.CloudDone, "Downloaded", Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                                        }
                                        Text(m.name)
                                    }
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun CarCard(car: Car, offline: Boolean, due: dev.vantara.servicebook.data.Due?, bookmarks: Int, onOpen: () -> Unit, onHistory: () -> Unit, onDownload: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var editingVin by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.DirectionsCar, null, Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(car.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(car.variantLabel + (car.year?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                Text(car.vin, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                if (offline) Text("Available offline", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (bookmarks > 0) Text("★ $bookmarks bookmark${if (bookmarks == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (due != null) Text(dueLine(due), style = MaterialTheme.typography.labelMedium, color = dueColor(due), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onHistory, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Service history") }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Service history") }, onClick = { menu = false; onHistory() })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("Edit VIN") }, onClick = { menu = false; editingVin = true })
                    if (!offline) DropdownMenuItem(text = { Text("Download for offline") }, onClick = { menu = false; onDownload() })
                    DropdownMenuItem(text = { Text("Remove from garage") }, onClick = { menu = false; removing = true })
                }
            }
        }
    }
    if (editingVin) EditVinDialog(car) { editingVin = false }
    if (renaming) {
        var name by remember { mutableStateOf(car.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename car") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { app.garage.rename(car.vin, name.trim().ifEmpty { car.name }); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${car.name}?") },
            text = { Text("It’s only removed from My garage. Its service history is kept (and comes back if you add the car again), and any offline download stays until you delete it in Downloads.") },
            confirmButton = { TextButton(onClick = { app.garage.remove(car.vin); removing = false }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CrashCard(report: String, onDismiss: () -> Unit) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ServiceBook closed unexpectedly last time", style = MaterialTheme.typography.titleMedium)
            Text("Copy the report and send it so the problem can be fixed. Nothing is sent automatically.", style = MaterialTheme.typography.bodySmall)
            Text(report.lines().drop(5).take(4).joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(report)); copied = true }) { Text(if (copied) "Copied" else "Copy report") }
                OutlinedButton(onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "ServiceBook crash report")
                        .putExtra(android.content.Intent.EXTRA_TEXT, report)
                    context.startActivity(android.content.Intent.createChooser(send, "Share crash report"))
                }) { Text("Share") }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun UpdateCard(
    state: Updater.State,
    onDownload: (Updater.Release) -> Unit,
    onInstall: (java.io.File) -> Unit,
    onDismiss: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is Updater.State.Idle -> {}
                is Updater.State.Checking -> {
                    Text("Checking for updates…", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is Updater.State.UpToDate -> {
                    Text("You’re up to date", style = MaterialTheme.typography.titleMedium)
                    Text("ServiceBook ${app.updater.currentVersion} is the latest version.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onDismiss) { Text("OK") }
                }
                is Updater.State.Available -> {
                    val r = state.release
                    Text("ServiceBook ${r.version} is available", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "You have ${app.updater.currentVersion}." + (if (r.size > 0) " Download size ${mb(r.size)}." else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val news = r.whatsNew
                    if (news.isNotEmpty()) {
                        Text("What’s new", style = MaterialTheme.typography.labelLarge)
                        news.take(6).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        if (news.size > 6) Text("…and ${news.size - 6} more", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDownload(r) }) { Text("Update") }
                        TextButton(onClick = onDismiss) { Text("Later") }
                    }
                }
                is Updater.State.Downloading -> {
                    Text("Downloading ServiceBook ${state.release.version}…", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                }
                is Updater.State.Ready -> {
                    Text("ServiceBook ${state.release.version} is ready to install", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tap Install, then Update on the next screen. If Android asks, allow ServiceBook to install apps.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onInstall(state.apk) }) { Text("Install") }
                        TextButton(onClick = onDismiss) { Text("Later") }
                    }
                }
                is Updater.State.Failed -> {
                    Text("Update problem", style = MaterialTheme.typography.titleMedium)
                    Text(state.message, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.release?.let { r -> Button(onClick = { onDownload(r) }) { Text("Try again") } }
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentCard(docs: List<dev.vantara.servicebook.data.RecentDoc>, onOpen: (dev.vantara.servicebook.data.RecentDoc) -> Unit, onClear: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recently viewed", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClear) { Text("Clear") }
        }
        Card(Modifier.fillMaxWidth()) {
            docs.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider()
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Description, null, tint = MaterialTheme.colorScheme.primary) },
                    headlineContent = { Text(d.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(if (d.ldp == dev.vantara.servicebook.data.Wm.LDP) "Workshop manual" else app.catalog.byLdp(d.ldp)?.name ?: d.ldp,
                            style = MaterialTheme.typography.bodySmall)
                    },
                    colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable { onOpen(d) },
                )
            }
        }
    }
}

/** Correct a saved car's VIN; its service history moves with it (bookmarks follow the version, not the VIN). */
@Composable
private fun EditVinDialog(car: Car, onDone: () -> Unit) {
    var text by remember { mutableStateOf(car.vin) }
    val clean = app.vin.clean(text)
    val result = remember(clean) { app.vin.decode(clean) }
    val clash = clean != car.vin && app.garage.cars.value.any { it.vin == clean }
    val problem = when {
        clean.length < 17 -> null
        result.error != null -> result.error
        clash -> "Another car in My garage already has this VIN."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Edit VIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Fix a typo or a misread scan. Service history stays with the car.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(17) },
                    singleLine = true, isError = problem != null,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    supportingText = { Text(problem ?: "${clean.length} of 17 characters") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = clean.length == 17 && problem == null,
                onClick = {
                    if (clean != car.vin) { app.services.changeVin(car.vin, clean); app.garage.changeVin(car.vin, clean) }
                    onDone()
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

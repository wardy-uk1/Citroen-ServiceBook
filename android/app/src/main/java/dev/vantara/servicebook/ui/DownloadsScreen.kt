package dev.vantara.servicebook.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.vantara.servicebook.data.Model

@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val installed by app.packs.installed.collectAsState()
    val wmPacks by app.wmStore.packs.collectAsState()
    val cars by app.garage.cars.collectAsState()
    val context = LocalContext.current
    val free = remember { context.filesDir.usableSpace }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val mine = cars.mapNotNull { app.catalog.byLdp(it.ldp) }.distinctBy { it.ldp }
    val rest = app.catalog.models.filter { m -> mine.none { it.ldp == m.ldp } }.sortedBy { it.name }

    fun start(m: Model) {
        if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        app.packs.download(m.repo, m.name)
    }

    Scaffold(topBar = { Bar("Offline downloads", "${mb(installed.values.sum())} used · ${mb(free)} free", onBack = onBack) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Text(
                            "Download a model to keep its documents, diagrams and labour times on this device. " +
                                "It then works with no signal, and keeps working even if the online backup ever disappears. " +
                                "Downloads come straight from GitHub; use Wi-Fi, as most models are 50–150 MB.",
                            Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                if (mine.isNotEmpty()) {
                    item { Text("Your cars", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp)) }
                    items(mine, key = { "m-" + it.ldp }) { PackRow(it, installed[it.repo], ::start) }
                    item { Spacer(Modifier.padding(8.dp)) }
                }
                wmDownloadsSection(wmPacks) { app.wmStore.delete(it) }
                item { Text("All models", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp)) }
                items(rest, key = { it.ldp }) { PackRow(it, installed[it.repo], ::start) }
            }
        }
    }
}

@Composable
private fun PackRow(m: Model, installedBytes: Long?, onStart: (Model) -> Unit) {
    val progress by remember(m.repo) { app.packs.progress(m.repo) }.collectAsState(initial = null)
    val error by remember(m.repo) { app.packs.lastError(m.repo) }.collectAsState(initial = null)
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.bodyLarge)
                val line = when {
                    installedBytes != null -> "Downloaded · ${mb(installedBytes)}"
                    progress != null -> if (progress == 0L) "Waiting…" else "Downloading · ${mb(progress!!)} of about ${mb(m.bytes)}"
                    error != null -> "Last try failed: $error"
                    else -> "About ${mb(m.bytes)} · ${m.documents} documents"
                }
                Text(line, style = MaterialTheme.typography.bodySmall, color = if (error != null && installedBytes == null && progress == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            when {
                installedBytes != null -> OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete") }
                progress != null -> OutlinedButton(onClick = { app.packs.cancel(m.repo) }) { Text("Cancel") }
                else -> Button(onClick = { onStart(m) }) { Text(if (error != null) "Retry" else "Download") }
            }
        }
        if (progress != null && installedBytes == null) {
            val p = progress!!
            if (p > 0 && m.bytes > 0) LinearProgressIndicator(progress = { (p.toFloat() / m.bytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
    HorizontalDivider()

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${m.name} download?") },
            text = { Text("You can download it again later, as long as the online backup is still available.") },
            confirmButton = { TextButton(onClick = { app.packs.delete(m.repo); confirmDelete = false }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
        )
    }
}

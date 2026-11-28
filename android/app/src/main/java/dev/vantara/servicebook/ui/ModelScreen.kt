package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController

@Composable
fun ModelScreen(nav: NavHostController, ldp: String) {
    val model = app.catalog.byLdp(ldp)
    val info = rememberLoad(ldp) { app.library.model(ldp) }
    val installed by app.packs.installed.collectAsState()
    val picks = remember(ldp) { mutableStateMapOf<String, String>() }

    Scaffold(topBar = {
        Bar(model?.name ?: ldp, "Choose your version", onBack = { nav.popBackStack() }) {
            if (model != null) {
                IconButton(onClick = { nav.navigate(Routes.DOWNLOADS) }) {
                    if (installed.containsKey(model.repo)) Icon(Icons.Filled.CloudDone, "Downloaded") else Icon(Icons.Filled.Download, "Download for offline")
                }
            }
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LoadBox(info) { m ->
                val shown = m.variants.filter { v -> picks.all { (sel, code) -> v.selections[sel] == code } }
                // A single selector choice that leaves one version: go straight there.
                Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
                    m.selectors.forEach { s ->
                        Text(s.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            s.values.forEach { v ->
                                FilterChip(
                                    selected = picks[s.id] == v.code,
                                    onClick = { if (picks[s.id] == v.code) picks.remove(s.id) else picks[s.id] = v.code },
                                    label = { Text(v.label) },
                                )
                            }
                        }
                    }
                    Text("${shown.size} version${if (shown.size == 1) "" else "s"}", style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                    LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shown, key = { it.key }) { v ->
                            Card(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.variant(ldp, v.key)) }) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(v.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "Open")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

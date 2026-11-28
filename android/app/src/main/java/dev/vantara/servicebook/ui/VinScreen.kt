package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.Car
import dev.vantara.servicebook.data.ModelInfo
import dev.vantara.servicebook.data.Variant
import dev.vantara.servicebook.vin.VinResult

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VinScreen(nav: NavHostController, raw: String) {
    val result = remember(raw) { app.vin.decode(raw) }
    var chosen by rememberSaveable { mutableStateOf(result.models.singleOrNull()) }
    var save by rememberSaveable { mutableStateOf(true) }

    Scaffold(topBar = { Bar("Your car", result.vin, onBack = { nav.popBackStack() }) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (result.error != null) {
                    Text(result.error, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = { nav.popBackStack() }) { Text("Try again") }
                    return@Column
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = {}, label = { Text("Citroën") })
                    result.year?.let { AssistChip(onClick = {}, label = { Text("Model year $it") }) }
                }
                val ldp = chosen
                if (ldp == null) {
                    ModelChooser(result) { chosen = it }
                } else {
                    val info = rememberLoad(ldp) { app.library.model(ldp) }
                    LoadBox(info) { model ->
                        VariantChooser(nav, result, model, save, onSaveChange = { save = it })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelChooser(result: VinResult, onPick: (String) -> Unit) {
    val choices = result.models.mapNotNull { app.catalog.byLdp(it) }
    if (choices.isNotEmpty()) {
        Text("Which one is it?", style = MaterialTheme.typography.titleMedium)
        choices.forEach { m -> OutlinedButton(onClick = { onPick(m.ldp) }) { Text(m.name) } }
    } else {
        Text("We couldn’t tell the model from this VIN (code “${result.modelCode}”). Pick it:", style = MaterialTheme.typography.bodyLarge)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(app.catalog.models, key = { it.ldp }) { m ->
                Text(m.name, Modifier.fillMaxWidth().clickable { onPick(m.ldp) }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VariantChooser(nav: NavHostController, result: VinResult, model: ModelInfo, save: Boolean, onSaveChange: (Boolean) -> Unit) {
    val eng = model.engineSelector
    val matched = if (eng != null) app.vin.matchEngines(result.engineTokens, eng.values.map { it.code to it.label }) else emptyList()
    val variants = model.variants.filter { v -> eng == null || matched.isEmpty() || v.selections[eng.id] in matched }
    val hints = app.vin.bodyHints[model.model.ldp].orEmpty()

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = {}, label = { Text(model.model.name) })
        if (matched.size == 1) AssistChip(onClick = {}, label = { Text(eng!!.values.first { it.code == matched[0] }.label) })
    }
    if (eng != null && matched.isEmpty()) {
        Text("Engine code “${result.engineCode}” isn’t in our list yet, so pick your version:", style = MaterialTheme.typography.bodyMedium)
    } else if (variants.size > 1) {
        Text("Nearly there – the VIN doesn’t say which of these it is:", style = MaterialTheme.typography.bodyMedium)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = save, onCheckedChange = onSaveChange)
        Text("Save to My garage")
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(variants, key = { it.key }) { v ->
            val label = v.selections.filterKeys { matched.isEmpty() || it != eng?.id }.values
                .joinToString(" · ") { code -> hints[code] ?: model.selectors.flatMap { s -> s.values }.firstOrNull { it.code == code }?.label ?: code }
                .ifBlank { v.label }
            Card(Modifier.fillMaxWidth().clickable { openVariant(nav, result, model, v, save) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        if (matched.isNotEmpty()) Text(v.label, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "Open")
                }
            }
        }
    }
    Text(result.vin, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
}

private fun openVariant(nav: NavHostController, r: VinResult, model: ModelInfo, v: Variant, save: Boolean) {
    if (save) {
        val existing = app.garage.cars.value.firstOrNull { it.vin == r.vin }
        app.garage.put(Car(r.vin, existing?.name ?: model.model.name, model.model.ldp, v.key, v.label, r.year))
    }
    nav.navigate(Routes.variant(model.model.ldp, v.key))
}

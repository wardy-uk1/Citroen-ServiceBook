package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class Section(val label: String, val hits: List<SearchHit>)

/** Search the documents that apply to this exact car (version). Works offline once downloaded. */
@Composable
fun SearchScreen(nav: NavHostController, ldp: String, key: String) {
    val model = app.catalog.byLdp(ldp)
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Section>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Documents for this version, and the type order used on the car's page.
    val scope = rememberLoad(ldp, key) {
        val v = app.library.variant(ldp, key)
        val order = LinkedHashSet<String>()
        val refs = HashSet<String>()
        v.leaves.values.forEach { types -> types.forEach { t -> order += t.typDoc; refs += t.refs } }
        Triple(v.label, refs as Set<String>, order.toList())
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, scope) {
        val s = (scope as? Load.Ok)?.value ?: return@LaunchedEffect
        if (query.isBlank()) { results = null; return@LaunchedEffect }
        delay(250)   // wait for typing to pause
        busy = true
        try {
            val index = app.library.searchIndex(ldp)
            val hits = withContext(Dispatchers.Default) { index.search(query, s.second, limit = 150) }
            // Section with the best match first (hits are already best-first).
            val order = hits.map { it.typDoc }.distinct()
            results = order.mapNotNull { typ ->
                val group = hits.filter { it.typDoc == typ }
                if (group.isEmpty()) null else Section(app.library.typeLabel(ldp, typ), group)
            }
            error = null
        } catch (e: Exception) {
            error = friendly(e)
        } finally { busy = false }
    }

    Scaffold(topBar = {
        Bar("Search", listOfNotNull(model?.name, (scope as? Load.Ok)?.value?.first).joinToString(" · "), onBack = { nav.popBackStack() })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("e.g. timing belt, glow plug, brake pads") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp).focusRequester(focus),
                )
                when {
                    scope is Load.Failed -> Message(scope.message)
                    error != null -> Message(error!!)
                    busy && results == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    results == null -> Message("Searches every document for this car – titles and the full text of procedures, parts lists and labour times.")
                    results!!.isEmpty() -> Message("Nothing found for “$query”.")
                    else -> ResultList(results!!) { ref -> keyboard?.hide(); nav.navigate(Routes.doc(ldp, key, ref)) }
                }
            }
        }
    }
}

@Composable
private fun ResultList(sections: List<Section>, onOpen: (String) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        sections.forEachIndexed { si, sec ->
            item(key = "h$si") {
                Text("${sec.label} (${sec.hits.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
            }
            itemsIndexed(sec.hits, key = { i, h -> "$si:$i:${h.ref}" }) { _, h ->
                ListItem(
                    headlineContent = { Text(h.title) },
                    supportingContent = {
                        // (the index stores the category in French, so show just the reference)
                        Text(h.ref,
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    },
                    modifier = Modifier.clickable { onOpen(h.ref) },
                )
                HorizontalDivider()
            }
        }
    }
}

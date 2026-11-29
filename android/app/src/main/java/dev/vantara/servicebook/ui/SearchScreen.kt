package dev.vantara.servicebook.ui

import android.widget.Toast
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.SearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Recent searches for one car (version): the last 10, newest first, kept on the device. */
private class SearchHistory(context: android.content.Context, ldp: String, key: String) {
    private val prefs = context.getSharedPreferences("search-history", android.content.Context.MODE_PRIVATE)
    private val name = "$ldp|$key"
    fun load(): List<String> = try {
        val a = JSONArray(prefs.getString(name, "[]")); (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) { emptyList() }
    fun save(list: List<String>) = prefs.edit().putString(name, JSONArray(list).toString()).apply()
    fun add(q: String): List<String> {
        val t = q.trim()
        if (t.length < 2) return load()
        return (listOf(t) + load().filterNot { it.equals(t, ignoreCase = true) }).take(10).also { save(it) }
    }
}

private data class Section(val label: String, val hits: List<SearchHit>)

private data class SearchScope(val label: String, val refs: Set<String>, val partRefs: List<String>)

/** One part found by the parts search: where it is (diagram + number) and its part numbers. */
private data class PartHit(
    val ref: String, val docTitle: String, val rep: String, val name: String, val qty: String,
    val details: String, val pns: List<String>, val replacements: List<String>,
)

private data class PartsAnswer(val query: String, val hits: List<PartHit>, val indexed: Int, val total: Int, val done: Boolean, val failed: Int)

private fun parseParts(m: JSONObject): PartsAnswer {
    val arr = m.optJSONArray("results")
    val hits = (0 until (arr?.length() ?: 0)).map { i ->
        val o = arr!!.getJSONObject(i)
        fun list(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        PartHit(o.optString("r"), o.optString("t"), o.optString("p"), o.optString("n"), o.optString("q"), o.optString("d"), list("pn"), list("rp"))
    }
    return PartsAnswer(m.optString("query"), hits, m.optInt("indexed"), m.optInt("total"), m.optBoolean("done"), m.optInt("failed"))
}

/**
 * Search this exact car (version): its documents, and – from its parts diagrams – part names and
 * part numbers (type a name to get numbers, or a number to find its diagram). Works offline once
 * the model is downloaded.
 */
@Composable
fun SearchScreen(nav: NavHostController, ldp: String, key: String) {
    val model = app.catalog.byLdp(ldp)
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Section>?>(null) }
    var parts by remember { mutableStateOf<PartsAnswer?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val web = LocalDocWeb.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val currentQuery by rememberUpdatedState(query)
    // Saved when Search is pressed or a result is opened, so half-typed words don't fill it.
    val history = remember(ldp, key) { SearchHistory(context, ldp, key) }
    var recent by remember(ldp, key) { mutableStateOf(history.load()) }
    val rememberQuery = { recent = history.add(query) }

    // Documents for this version, the parts diagrams among them, and the version's label.
    val scope = rememberLoad(ldp, key) {
        val v = app.library.variant(ldp, key)
        val refs = HashSet<String>()
        val partRefs = LinkedHashSet<String>()
        v.leaves.values.forEach { types -> types.forEach { t -> refs += t.refs; if (t.typDoc == "1") partRefs += t.refs } }
        SearchScope(v.label, refs, partRefs.toList())
    }

    // The parts search runs in the document page (shared with Windows) and answers by message.
    DisposableEffect(Unit) {
        val handler: (JSONObject) -> Unit = { m ->
            if (m.optString("type") == "partsResults") {
                val a = parseParts(m)
                if (a.query == currentQuery.trim()) parts = a
            }
        }
        web.onMessage = handler
        onDispose { if (web.onMessage === handler) web.onMessage = null }
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, scope) {
        val s = (scope as? Load.Ok)?.value ?: return@LaunchedEffect
        if (query.isBlank()) { results = null; parts = null; return@LaunchedEffect }
        delay(250)   // wait for typing to pause
        if (model != null && s.partRefs.isNotEmpty()) web.findParts(model.repo, ldp, key, s.partRefs, query.trim())
        busy = true
        try {
            val index = app.library.searchIndex(ldp)
            val hits = withContext(Dispatchers.Default) { index.search(query, s.refs, limit = 150) }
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

    val copy: (String) -> Unit = { pn ->
        clipboard.setText(AnnotatedString(pn))
        Toast.makeText(context, "Copied $pn", Toast.LENGTH_SHORT).show()
    }

    Scaffold(topBar = {
        Bar("Search", listOfNotNull(model?.name, (scope as? Load.Ok)?.value?.label).joinToString(" · "), onBack = { nav.popBackStack() })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("e.g. timing belt, oil filter, 9804746880") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { rememberQuery(); keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp).focusRequester(focus),
                )
                val p = parts?.takeIf { it.query == query.trim() }
                val partsShown = p != null && (p.hits.isNotEmpty() || !p.done || p.failed > 0)
                when {
                    scope is Load.Failed -> Message(scope.message)
                    query.isBlank() && recent.isNotEmpty() -> RecentSearches(
                        recent,
                        onPick = { q -> query = q; recent = history.add(q) },
                        onRemove = { q -> recent = recent.filterNot { it == q }.also { history.save(it) } },
                        onClear = { recent = emptyList<String>().also { history.save(it) } },
                    )
                    query.isBlank() -> Message("Searches everything for this car: procedures, labour times and parts – type a part name to get its part numbers, or a part number to find its diagram.")
                    error != null && !partsShown -> Message(error!!)
                    results == null && !partsShown -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    results.isNullOrEmpty() && !partsShown && (p == null || p.done) -> Message("Nothing found for “$query”.")
                    else -> ResultList(
                        sections = results.orEmpty(),
                        parts = if (partsShown) p else null,
                        onOpen = { ref -> rememberQuery(); keyboard?.hide(); nav.navigate(Routes.doc(ldp, key, ref)) },
                        onPart = { hit -> rememberQuery(); keyboard?.hide(); nav.navigate(Routes.doc(ldp, key, hit.ref, hit.rep)) },
                        onCopy = copy,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentSearches(list: List<String>, onPick: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "recent-head") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent searches", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
        itemsIndexed(list, key = { _, q -> "r:$q" }) { _, q ->
            ListItem(
                leadingContent = { Icon(Icons.Filled.History, null) },
                headlineContent = { Text(q) },
                trailingContent = { IconButton(onClick = { onRemove(q) }) { Icon(Icons.Filled.Close, "Remove “$q”") } },
                modifier = Modifier.clickable { onPick(q) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultList(
    sections: List<Section>,
    parts: PartsAnswer?,
    onOpen: (String) -> Unit,
    onPart: (PartHit) -> Unit,
    onCopy: (String) -> Unit,
) {
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        if (parts != null) {
            item(key = "parts-head") {
                val n = parts.hits.size
                Text("Part numbers" + (if (n > 0) " ($n${if (n >= 60) "+" else ""})" else ""), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            }
            if (!parts.done) {
                item(key = "parts-progress") {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Indexing the parts on this car’s diagrams… ${parts.indexed} of ${parts.total}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else if (parts.failed > 0) {
                item(key = "parts-failed") {
                    Text("${parts.failed} diagram${if (parts.failed == 1) "" else "s"} couldn’t be read (no internet?) – results may be incomplete.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }
            itemsIndexed(parts.hits, key = { i, h -> "p$i:${h.ref}:${h.rep}" }) { _, h ->
                ListItem(
                    headlineContent = {
                        Text(h.name.ifBlank { "Part" } + (if (h.qty.isNotBlank()) "  × ${h.qty}" else ""), fontWeight = FontWeight.SemiBold)
                    },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                h.pns.forEachIndexed { i, pn ->
                                    Text(
                                        (if (i > 0 && pn in h.replacements) "replaced by " else "") + pn,
                                        fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable { onCopy(pn) }.padding(vertical = 2.dp),
                                    )
                                }
                            }
                            if (h.details.isNotBlank()) Text(h.details, style = MaterialTheme.typography.bodySmall)
                            Text("No. ${h.rep} on ${h.docTitle} · tap a number to copy it", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    modifier = Modifier.clickable { onPart(h) },
                )
                HorizontalDivider()
            }
        }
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
                        Text(h.ref, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    },
                    modifier = Modifier.clickable { onOpen(h.ref) },
                )
                HorizontalDivider()
            }
        }
    }
}

package dev.vantara.servicebook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.navigation.NavHostController
import dev.vantara.servicebook.data.Bookmark
import dev.vantara.servicebook.data.Domain
import dev.vantara.servicebook.data.DocType
import dev.vantara.servicebook.data.VariantData

/** The car's function tree (Mechanical › Engine › Timing…). On tablets the documents show alongside. */
@Composable
fun VariantScreen(nav: NavHostController, ldp: String, key: String) {
    val model = app.catalog.byLdp(ldp)
    val state = rememberLoad(ldp, key) { app.library.variant(ldp, key) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val title = (state as? Load.Ok)?.value?.label
    val allMarks by app.bookmarks.all.collectAsState()
    val marks = app.bookmarks.forVariant(ldp, key, allMarks)
    var editing by remember { mutableStateOf<Bookmark?>(null) }

    Scaffold(topBar = {
        Bar(model?.name ?: ldp, title, onBack = { nav.popBackStack() }) {
            IconButton(onClick = { nav.navigate(Routes.search(ldp, key)) }) { Icon(Icons.Filled.Search, "Search this car") }
        }
    }) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val wide = maxWidth >= 840.dp
            LoadBox(state) { data ->
                val openMark: (Bookmark) -> Unit = { b ->
                    when {
                        b.kind == Bookmark.DOC -> nav.navigate(Routes.doc(ldp, key, b.ref))
                        wide -> selected = b.ref
                        else -> { selected = b.ref; nav.navigate(Routes.docs(ldp, key, b.ref)) }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(360.dp).fillMaxHeight()) {
                            FunctionTree(data, selected, marks, openMark, { editing = it }) { selected = it }
                        }
                        VerticalDivider()
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            val fct = selected
                            if (fct == null) Message("Pick a system on the left to see its documents.")
                            else Column(Modifier.fillMaxSize()) {
                                // System name with its bookmark star, above the documents
                                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text(findLabel(data.domains, fct) ?: "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    BookmarkButton(ldp, key, Bookmark.SYSTEM, fct, findLabel(data.domains, fct), systemPath(data.domains, fct))
                                }
                                DocListContent(ldp, data.leaves[fct].orEmpty()) { ref -> nav.navigate(Routes.doc(ldp, key, ref)) }
                            }
                        }
                    }
                } else {
                    FunctionTree(data, selected, marks, openMark, { editing = it }) { fct -> selected = fct; nav.navigate(Routes.docs(ldp, key, fct)) }
                }
            }
            editing?.let { b ->
                BookmarkDialog(
                    heading = "Bookmark", title = b.title, note = b.note, isNew = false,
                    onSave = { note -> app.bookmarks.put(b.copy(note = note.trim())); editing = null },
                    onRemove = { app.bookmarks.delete(b.id); editing = null },
                    onDismiss = { editing = null },
                )
            }
        }
    }
}

@Composable
private fun FunctionTree(
    data: VariantData, selected: String?,
    marks: List<Bookmark>, onOpenMark: (Bookmark) -> Unit, onEditMark: (Bookmark) -> Unit,
    onPick: (String) -> Unit,
) {
    val open = remember(data) { mutableStateMapOf<String, Boolean>() }
    fun hasDocs(d: Domain): Boolean = data.leaves[d.id]?.isNotEmpty() == true || d.children.any { hasDocs(it) }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        bookmarkSection(marks, onOpenMark, onEditMark)
        // The same system can appear under more than one heading (e.g. lighting), so every
        // list key is built from the item's full path in the tree, never its ID alone.
        data.domains.filter { hasDocs(it) }.forEachIndexed { ti, top ->
            val topKey = "$ti:${top.id}"
            item(key = topKey) {
                Text(top.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
            }
            top.children.filter { hasDocs(it) }.forEachIndexed { mi, mid ->
                val midKey = "$topKey/$mi:${mid.id}"
                val leafHere = data.leaves[mid.id]?.isNotEmpty() == true && mid.children.isEmpty()
                val expanded = open[midKey] == true
                item(key = midKey) {
                    ListItem(
                        headlineContent = { Text(mid.label, fontWeight = FontWeight.Medium) },
                        trailingContent = { if (!leafHere) Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
                        colors = ListItemDefaults.colors(containerColor = if (selected == mid.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                        modifier = Modifier.clickable { if (leafHere) onPick(mid.id) else open[midKey] = !expanded },
                    )
                }
                if (expanded) {
                    itemsIndexed(leavesUnder(mid, data), key = { li, leaf -> "$midKey/$li:${leaf.id}" }) { _, leaf ->
                        ListItem(
                            headlineContent = { Text(leaf.label) },
                            supportingContent = { Text(countLine(data.leaves[leaf.id].orEmpty()), style = MaterialTheme.typography.bodySmall) },
                            colors = ListItemDefaults.colors(containerColor = if (selected == leaf.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                            modifier = Modifier.clickable { onPick(leaf.id) }.padding(start = 16.dp),
                        )
                    }
                }
                item(key = "$midKey-div") { HorizontalDivider() }
            }
        }
    }
}

private fun leavesUnder(d: Domain, data: VariantData): List<Domain> =
    d.children.flatMap { c -> if (c.children.isEmpty()) listOf(c) else leavesUnder(c, data) }
        .filter { data.leaves[it.id]?.isNotEmpty() == true }

private fun countLine(types: List<DocType>) = types.joinToString(" · ") { "${it.label} ${it.refs.size}" }

@Composable
fun DocListScreen(nav: NavHostController, ldp: String, key: String, fct: String) {
    val state = rememberLoad(ldp, key) { app.library.variant(ldp, key) }
    val name = (state as? Load.Ok)?.value?.let { v -> findLabel(v.domains, fct) }
    val path = (state as? Load.Ok)?.value?.let { v -> systemPath(v.domains, fct) } ?: ""
    Scaffold(topBar = {
        Bar(name ?: "Documents", app.catalog.byLdp(ldp)?.name, onBack = { nav.popBackStack() }) {
            BookmarkButton(ldp, key, Bookmark.SYSTEM, fct, name, path)
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            LoadBox(state) { data -> DocListContent(ldp, data.leaves[fct].orEmpty()) { ref -> nav.navigate(Routes.doc(ldp, key, ref)) } }
        }
    }
}

/** "Mechanical › Engine" – where a system sits in the tree (without the system itself). */
private fun systemPath(ds: List<Domain>, id: String, trail: List<String> = emptyList()): String {
    for (d in ds) {
        if (d.id == id) return trail.joinToString(" › ")
        val sub = systemPath(d.children, id, trail + d.label)
        if (sub.isNotEmpty() || d.children.any { it.id == id }) return sub
    }
    return ""
}

private fun findLabel(ds: List<Domain>, id: String): String? {
    for (d in ds) { if (d.id == id) return d.label; findLabel(d.children, id)?.let { return it } }
    return null
}

/** Tabs for Parts / Repair procedures / Labour times, and the documents in each. */
@Composable
fun DocListContent(ldp: String, types: List<DocType>, onOpen: (String) -> Unit) {
    if (types.isEmpty()) { Message("No documents here."); return }
    var tab by remember(types) { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab.coerceAtMost(types.lastIndex), edgePadding = 8.dp) {
            types.forEachIndexed { i, t -> Tab(selected = i == tab, onClick = { tab = i }, text = { Text("${t.label} (${t.refs.size})") }) }
        }
        val type = types[tab.coerceAtMost(types.lastIndex)]
        val docs = rememberLoad(ldp, type.typDoc, type.refs) { app.library.summaries(ldp, type.refs) }
        LoadBox(docs) { list ->
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(list, key = { i, d -> "$i:${d.ref}" }) { _, d ->
                    ListItem(
                        headlineContent = { Text(d.title) },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (d.nature.isNotBlank()) Text(d.nature, style = MaterialTheme.typography.bodySmall)
                                Text(d.refDisplay, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        },
                        modifier = Modifier.clickable { onOpen(d.ref) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

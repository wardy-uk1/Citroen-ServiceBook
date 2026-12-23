package dev.vantara.servicebook.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.webkit.WebViewAssetLoader
import dev.vantara.servicebook.data.Bookmark
import dev.vantara.servicebook.data.Wm
import dev.vantara.servicebook.data.WmManual
import dev.vantara.servicebook.data.WmModel
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val WM_HOST = "appassets.androidplatform.net"

// --------------------------------------------------------------- reader view --

/** JavaScript → app messages from the workshop-manuals reader page. */
class WmBridge(private val onMessage: (JSONObject) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface
    fun post(json: String) {
        val msg = try { JSONObject(json) } catch (e: Exception) { return }
        main.post { onMessage(msg) }
    }
}

/**
 * One long-lived web view for workshop-manuals.com pages, drawn by the shared reader
 * (shared/wm). Site requests go through the app: a downloaded copy if there is one,
 * otherwise the internet.
 */
class WmWeb(context: Context) {
    var onMessage: ((JSONObject) -> Unit)? = null
    private var ready = false
    private var pending: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    val view: WebView = WebView(context).apply {
        val assets = WebViewAssetLoader.Builder()
            .setDomain(WM_HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        addJavascriptInterface(WmBridge { m -> if (m.optString("type") == "ready") markReady() else onMessage?.invoke(m) }, "SBNative")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                val path = url.encodedPath ?: return null
                if (url.host == WM_HOST && path.startsWith("/wmraw/")) {
                    val site = path.removePrefix("/wmraw") + (url.encodedQuery?.let { "?$it" } ?: "")
                    return serve(Uri.decode(site))
                }
                return assets.shouldInterceptRequest(url)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) { markReady() }
        }
        loadUrl("https://$WM_HOST/assets/wm/wm.html")
    }

    private fun markReady() {
        if (ready) return
        ready = true
        pending?.let { view.evaluateJavascript(it, null) }
        pending = null
    }

    private fun serve(path: String): WebResourceResponse = try {
        val (bytes, mime) = app.workshop.fetchBlocking(path)
        val text = mime.startsWith("text/") || mime.contains("json") || mime.contains("javascript")
        WebResourceResponse(mime, if (text) "utf-8" else null, ByteArrayInputStream(bytes))
    } catch (e: Exception) {
        WebResourceResponse("text/plain", "utf-8", 503, "Not available", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    fun show(path: String, dark: Boolean) {
        val args = JSONObject().put("base", "https://$WM_HOST/wmraw").put("path", path).put("theme", if (dark) "dark" else "light")
        val js = "WM.show($args)"
        if (ready) view.evaluateJavascript(js, null) else pending = js
    }

    fun print(context: Context, title: String) {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val job = "ServiceBook – $title"
        pm.print(job, view.createPrintDocumentAdapter(job), PrintAttributes.Builder().build())
    }
}

val LocalWmWeb = staticCompositionLocalOf<WmWeb> { error("WmWeb not provided") }

// -------------------------------------------------------------------- screens --

/** Every make on workshop-manuals.com, plus your downloaded manuals and saved pages. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WmHomeScreen(nav: NavHostController) {
    val makes = rememberLoad("wm-makes") { app.workshop.makes() }
    val packs by app.wmStore.packs.collectAsState()
    val marks by app.bookmarks.all.collectAsState()
    val saved = marks.filter { it.ldp == Wm.LDP }.sortedByDescending { it.created }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Bookmark?>(null) }

    Scaffold(topBar = { Bar("Workshop manuals", "Every make · workshop-manuals.com", onBack = { nav.popBackStack() }) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 960.dp).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "search") {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("Make or model, e.g. Focus, Golf, Astra") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                        singleLine = true, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) nav.navigate(Routes.wmRead("/search/?q=" + Uri.encode(query.trim()))) }),
                        supportingText = { Text("Filters the makes below. Press search to find models across every make.") },
                    )
                }
                if (packs.isNotEmpty()) {
                    item(key = "dl-h") { Text("Downloaded", style = MaterialTheme.typography.titleLarge) }
                    itemsIndexed(packs, key = { i, p -> "dl:$i:${p.root}" }) { _, p ->
                        ListItem(
                            leadingContent = { Icon(Icons.Filled.CloudDone, null, tint = MaterialTheme.colorScheme.primary) },
                            headlineContent = { Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${p.pages} pages · ${mb(p.bytes)} · works offline", style = MaterialTheme.typography.bodySmall) },
                            modifier = Modifier.clickable { nav.navigate(Routes.wmRead(p.root + "fullindex/")) },
                        )
                    }
                }
                if (saved.isNotEmpty()) {
                    item(key = "bm-h") { Text("Saved pages", style = MaterialTheme.typography.titleLarge) }
                    itemsIndexed(saved, key = { i, b -> "bm:$i:${b.id}" }) { _, b ->
                        ListItem(
                            leadingContent = { Icon(Icons.Outlined.Star, null, tint = MaterialTheme.colorScheme.primary) },
                            headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Column {
                                    if (b.detail.isNotBlank()) Text(b.detail, style = MaterialTheme.typography.bodySmall)
                                    if (b.note.isNotBlank()) Text(b.note, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            },
                            trailingContent = { IconButton(onClick = { editing = b }) { Icon(Icons.Filled.Edit, "Edit note or remove") } },
                            modifier = Modifier.clickable { nav.navigate(Routes.wmRead(b.ref)) },
                        )
                    }
                }
                item(key = "makes") {
                    LoadBox(makes) { list ->
                        val f = query.trim()
                        val shown = if (f.isEmpty()) list else list.filter { it.name.contains(f, ignoreCase = true) }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (shown.isEmpty()) Text("No make called “$f”. Press search to look for it as a model.", style = MaterialTheme.typography.bodyMedium)
                            shown.groupBy { it.origin }.forEach { (origin, group) ->
                                Text(origin.ifBlank { "Other" }, style = MaterialTheme.typography.titleMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    group.forEach { m -> OutlinedButton(onClick = { nav.navigate(Routes.wmMake(m.slug, m.name)) }) { Text(m.name) } }
                                }
                            }
                        }
                    }
                }
                item(key = "credit") {
                    Text("Manuals from workshop-manuals.com, read live. Download a manual to keep it on this device.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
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

/** A make's model lines; lines with their manuals listed open in place. */
@Composable
fun WmMakeScreen(nav: NavHostController, slug: String, name: String) {
    val models = rememberLoad(slug) { app.workshop.make(slug) }
    var query by rememberSaveable { mutableStateOf("") }
    val shownLines = remember(slug) { mutableStateMapOf<String, Boolean>() }
    Scaffold(topBar = { Bar(name, "Workshop manuals", onBack = { nav.popBackStack() }) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LoadBox(models) { list ->
                val f = query.trim()
                val shown = if (f.isEmpty()) list else list.filter { it.name.contains(f, ignoreCase = true) }
                LazyColumn(Modifier.widthIn(max = 960.dp).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "filter") {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text("Filter ${list.size} model lines") },
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                        )
                    }
                    itemsIndexed(shown, key = { i, m -> "m:$i:${m.path}" }) { _, m -> ModelRow(nav, m, shownLines) }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(nav: NavHostController, m: WmModel, shownLines: MutableMap<String, Boolean>) {
    val manuals = m.manuals
    val expanded = shownLines[m.path] == true
    val countText = if (m.count == 1) "1 manual" else "${m.count} manuals"
    ListItem(
        headlineContent = { Text(m.name) },
        supportingContent = {
            Text(listOf(m.facts, countText).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall)
        },
        trailingContent = { if (manuals != null && manuals.size > 1) Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
        modifier = Modifier.clickable {
            when {
                manuals == null -> nav.navigate(Routes.wmModel(m.path, m.name))
                manuals.size == 1 -> nav.navigate(Routes.wmRead(manuals[0].path))
                else -> { shownLines[m.path] = !expanded }
            }
        },
    )
    if (expanded && manuals != null) manuals.forEach { man -> ManualRow(nav, man, indent = true) }
    HorizontalDivider()
}

@Composable
private fun ManualRow(nav: NavHostController, man: WmManual, indent: Boolean = false) {
    val packs by app.wmStore.packs.collectAsState()
    val root = man.path.substringBefore("fullindex/")
    ListItem(
        leadingContent = { Icon(if (packs.any { it.root == root }) Icons.Filled.CloudDone else Icons.Outlined.MenuBook, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(man.title) },
        supportingContent = { if (man.year.isNotBlank()) Text(man.year, style = MaterialTheme.typography.bodySmall) },
        modifier = Modifier.clickable { nav.navigate(Routes.wmRead(man.path)) }.padding(start = if (indent) 16.dp else 0.dp),
    )
}

/** The manuals for one model line. */
@Composable
fun WmModelScreen(nav: NavHostController, path: String, name: String) {
    val manuals = rememberLoad(path) { app.workshop.manuals(path) }
    Scaffold(topBar = { Bar(name, "Choose your engine and year", onBack = { nav.popBackStack() }) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LoadBox(manuals) { list ->
                if (list.isEmpty()) Message("No manuals listed for this model.")
                else LazyColumn(Modifier.widthIn(max = 960.dp).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    itemsIndexed(list, key = { i, m -> "man:$i:${m.path}" }) { _, m -> ManualRow(nav, m); HorizontalDivider() }
                }
            }
        }
    }
}

/** A page of a manual (or the site's index, chapter or search pages), in the reader. */
@Composable
fun WmReaderScreen(nav: NavHostController, path: String) {
    val web = LocalWmWeb.current
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    var title by remember(path) { mutableStateOf<String?>(null) }
    var manualRoot by remember(path) { mutableStateOf<String?>(null) }
    var manualTitle by remember(path) { mutableStateOf("") }

    DisposableEffect(path) {
        val handler: (JSONObject) -> Unit = { m ->
            when (m.optString("type")) {
                "loaded" -> {
                    title = m.optString("title").ifBlank { null }
                    val man = m.optJSONObject("manual")
                    manualRoot = man?.optString("root")?.ifBlank { null }
                    manualTitle = man?.optString("title") ?: ""
                    if (m.optString("kind") == "page") title?.let { app.recent.add(Wm.LDP, manualRoot ?: "", path, it) }
                }
                "navigate" -> m.optString("path").takeIf { it.isNotBlank() }?.let { nav.navigate(Routes.wmRead(it)) }
                "external" -> m.optString("url").takeIf { it.startsWith("http") }?.let {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } catch (_: Exception) {}
                }
                "error" -> if (title == null) title = "Not available"
            }
        }
        web.onMessage = handler
        web.show(path, dark)
        onDispose { if (web.onMessage === handler) web.onMessage = null }
    }

    Scaffold(topBar = {
        Bar(title ?: "Loading…", manualTitle.ifBlank { null }, onBack = { nav.popBackStack() }) {
            manualRoot?.let { WmDownloadButton(it, manualTitle.ifBlank { title ?: it }) }
            BookmarkButton(Wm.LDP, manualRoot ?: "", Bookmark.DOC, path, title?.takeIf { it != "Not available" }, manualTitle)
            IconButton(onClick = { web.print(context, title ?: path) }) { Icon(Icons.Filled.Print, "Print or save as PDF") }
        }
    }) { pad ->
        AndroidView(
            factory = { ctx ->
                (web.view.parent as? ViewGroup)?.removeView(web.view)
                android.widget.FrameLayout(ctx).apply { addView(web.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
            },
            update = { frame ->
                if (web.view.parent !== frame) {
                    (web.view.parent as? ViewGroup)?.removeView(web.view)
                    frame.addView(web.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
            },
            modifier = Modifier.fillMaxSize().padding(pad),
        )
    }
}

/** Download / downloading / downloaded, for the manual a page belongs to. */
@Composable
fun WmDownloadButton(root: String, title: String) {
    val packs by app.wmStore.packs.collectAsState()
    val progress by remember(root) { app.wmDownloads.progress(root) }.collectAsState(initial = null)
    val error by remember(root) { app.wmDownloads.lastError(root) }.collectAsState(initial = null)
    val pack = packs.firstOrNull { it.root == root }
    var dialog by remember { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val p = progress
    IconButton(onClick = { dialog = true }) {
        when {
            pack != null -> Icon(Icons.Filled.CloudDone, "Downloaded – works offline", tint = MaterialTheme.colorScheme.primary)
            p != null -> {
                val m = Modifier.size(24.dp).semantics { contentDescription = "Downloading this manual" }
                if (p.total > 0) CircularProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = m)
                else CircularProgressIndicator(m)
            }
            error != null -> Icon(Icons.Filled.ErrorOutline, "Download failed – tap to retry", tint = MaterialTheme.colorScheme.error)
            else -> Icon(Icons.Filled.Download, "Download this manual")
        }
    }
    if (!dialog) return
    when {
        pack != null -> AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text("Downloaded") },
            text = { Text("$title\n\n${pack.pages} pages · ${mb(pack.bytes)}. It works without a connection.") },
            confirmButton = { TextButton(onClick = { dialog = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { app.wmStore.delete(root); dialog = false }) { Text("Delete download", color = MaterialTheme.colorScheme.error) } },
        )
        p != null -> AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text("Downloading") },
            text = { Text(if (p.total > 0) "${p.done} of ${p.total} pages and pictures so far." else "Finding the pages in this manual…") },
            confirmButton = { TextButton(onClick = { dialog = false }) { Text("Keep going") } },
            dismissButton = { TextButton(onClick = { app.wmDownloads.cancel(root); dialog = false }) { Text("Stop") } },
        )
        else -> AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text(if (error != null) "Try the download again?" else "Download this manual?") },
            text = {
                Text((error?.let { "Last try: $it\n\n" } ?: "") +
                    "$title\n\nEvery page and picture is saved on this device so it works with no signal. " +
                    "Large manuals have thousands of pages, so use Wi-Fi; it carries on in the background.")
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    app.wmDownloads.download(root, title); dialog = false
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text("Cancel") } },
        )
    }
}

/** Downloaded manuals, for the Downloads screen. */
fun androidx.compose.foundation.lazy.LazyListScope.wmDownloadsSection(packs: List<dev.vantara.servicebook.data.WmPack>, onDelete: (String) -> Unit) {
    if (packs.isEmpty()) return
    item(key = "wm-h") { Text("Workshop manuals", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp)) }
    itemsIndexed(packs, key = { i, p -> "wm:$i:${p.root}" }) { _, p ->
        ListItem(
            leadingContent = { Icon(Icons.Outlined.Description, null) },
            headlineContent = { Text(p.title) },
            supportingContent = { Text("${p.pages} pages · ${mb(p.bytes)}", style = MaterialTheme.typography.bodySmall) },
            trailingContent = { TextButton(onClick = { onDelete(p.root) }) { Text("Delete") } },
        )
        HorizontalDivider()
    }
}

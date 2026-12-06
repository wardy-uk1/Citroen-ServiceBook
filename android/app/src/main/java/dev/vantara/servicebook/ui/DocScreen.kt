package dev.vantara.servicebook.ui

import android.annotation.SuppressLint
import android.content.Context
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val HOST = "appassets.androidplatform.net"

/** JavaScript → app messages from the document page. */
class DocBridge(private val onMessage: (JSONObject) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface
    fun post(json: String) {
        val msg = try { JSONObject(json) } catch (e: Exception) { return }
        main.post { onMessage(msg) }
    }
}

/**
 * One long-lived web view that shows documents with the shared renderer
 * (shared/renderer, bundled in the app). Keeping it alive means the model's
 * dictionary is only read once, so moving between documents is quick.
 * Data requests are answered from the offline pack or the internet.
 */
class DocWeb(context: Context) {
    var onMessage: ((JSONObject) -> Unit)? = null
    private var ready = false
    private var pending: String? = null
    private var pendingParts: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    val view: WebView = WebView(context).apply {
        val assets = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        addJavascriptInterface(DocBridge { m -> if (m.optString("type") == "ready") markReady() else onMessage?.invoke(m) }, "SBNative")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                val path = url.path ?: return null
                if (url.host == HOST && path.startsWith("/sbdata/")) return serveData(path.removePrefix("/sbdata/"))
                return assets.shouldInterceptRequest(url)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) { markReady() }
        }
        loadUrl("https://$HOST/assets/renderer/doc.html")
    }

    private fun markReady() {
        if (ready) return
        ready = true
        pending?.let { view.evaluateJavascript(it, null) }
        pending = null
        pendingParts?.let { view.evaluateJavascript(it, null) }
        pendingParts = null
    }

    /** "/sbdata/<repo>/data/<path>" → bytes from the pack or the network. */
    private fun serveData(rest: String): WebResourceResponse {
        val repo = rest.substringBefore('/')
        val path = rest.substringAfter("/data/", "")
        return try {
            val bytes = app.data.bytesBlocking(repo, path)
            WebResourceResponse(mime(path), if (path.endsWith(".json") || path.endsWith(".css")) "utf-8" else null, ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            WebResourceResponse("text/plain", "utf-8", 404, "Not available", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun mime(p: String) = when (p.substringAfterLast('.').lowercase()) {
        "json" -> "application/json"; "css" -> "text/css"; "avif" -> "image/avif"; "png" -> "image/png"
        "gif" -> "image/gif"; "jpg", "jpeg" -> "image/jpeg"; "svg" -> "image/svg+xml"; else -> "application/octet-stream"
    }

    /** Shows a document; [highlight] is a diagram number to highlight (from the parts search). */
    fun show(repo: String, ldp: String, key: String, ref: String, dark: Boolean, highlight: String = "") {
        val args = JSONObject()
            .put("base", "https://$HOST/sbdata/$repo/data/")
            .put("ldp", ldp).put("variant", key).put("ref", ref)
            .put("lang", "en_GB").put("theme", if (dark) "dark" else "light")
        if (highlight.isNotBlank()) args.put("highlight", highlight)
        val js = "SB.show($args)"
        if (ready) view.evaluateJavascript(js, null) else pending = js
    }

    /**
     * Searches the parts on this car's diagrams (names → part numbers, part numbers → diagrams).
     * The answer arrives as a "partsResults" message, more than once while the index is first built.
     */
    fun findParts(repo: String, ldp: String, key: String, refs: List<String>, query: String) {
        val args = JSONObject()
            .put("base", "https://$HOST/sbdata/$repo/data/")
            .put("ldp", ldp).put("variant", key).put("lang", "en_GB")
            .put("refs", org.json.JSONArray(refs)).put("query", query).put("limit", 60)
        val js = "SB.findParts($args)"
        if (ready) view.evaluateJavascript(js, null) else pendingParts = js
    }

    fun print(context: Context, title: String) {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val job = "ServiceBook – $title"
        pm.print(job, view.createPrintDocumentAdapter(job), PrintAttributes.Builder().build())
    }
}

val LocalDocWeb = staticCompositionLocalOf<DocWeb> { error("DocWeb not provided") }

@Composable
fun DocScreen(nav: NavHostController, ldp: String, key: String, ref: String, highlight: String = "") {
    val web = LocalDocWeb.current
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val model = app.catalog.byLdp(ldp)
    var title by remember(ref) { mutableStateOf<String?>(null) }
    var subtitle by remember(ref) { mutableStateOf<String?>(null) }
    var nature by remember(ref) { mutableStateOf("") }
    val cars by app.garage.cars.collectAsState()
    // "Log this job" adds the procedure to the service history of a saved car of this version.
    val car = cars.firstOrNull { it.ldp == ldp && it.variantKey == key } ?: cars.firstOrNull { it.ldp == ldp }

    DisposableEffect(ref) {
        val handler: (JSONObject) -> Unit = { m ->
            when (m.optString("type")) {
                "loaded" -> {
                    title = m.optString("title").ifBlank { null }
                    nature = m.optString("nature")
                    title?.let { app.recent.add(ldp, key, ref, it) }
                    subtitle = listOf(m.optString("nature"), model?.name ?: "").filter { it.isNotBlank() }.joinToString(" · ")
                }
                "openDoc" -> m.optString("ref").takeIf { it.isNotBlank() }?.let { nav.navigate(Routes.doc(ldp, key, it)) }
                // a shop search for a part number, in the phone's browser
                "openUrl" -> m.optString("url").takeIf { it.startsWith("https://") }?.let { url ->
                    try {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(context, "No browser found to open the search.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                "error" -> title = "Not available"
            }
        }
        web.onMessage = handler
        if (model != null) web.show(model.repo, ldp, key, ref, dark, highlight)
        onDispose { if (web.onMessage === handler) web.onMessage = null }
    }

    Scaffold(topBar = {
        Bar(title ?: "Loading…", subtitle, onBack = { nav.popBackStack() }) {
            if (car != null) {
                IconButton(onClick = {
                    dev.vantara.servicebook.ui.ServiceDraft.doc = dev.vantara.servicebook.data.DocLink(ldp, key, ref, title ?: ref)
                    nav.navigate(Routes.service(car.vin, "new"))
                }) { Icon(Icons.Filled.Build, "Log this job in ${car.name}’s service history") }
            }
            BookmarkButton(ldp, key, dev.vantara.servicebook.data.Bookmark.DOC, ref, title, nature)
            IconButton(onClick = { web.print(context, title ?: ref) }) { Icon(Icons.Filled.Print, "Print or save as PDF") }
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

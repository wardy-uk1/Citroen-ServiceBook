package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * workshop-manuals.com: every make's factory manuals, read from the live site, with
 * whole manuals downloadable for offline use. The native lists (makes, models, manuals)
 * are read from the site's pages here; the pages themselves are shown by the shared
 * reader (shared/wm).
 */
object Wm {
    const val SITE = "https://workshop-manuals.com"
    /** Bookmarks and recently viewed use this in place of a Citroën model code. */
    const val LDP = "wm"
}

data class WmMake(val slug: String, val name: String, val origin: String)
data class WmManual(val title: String, val path: String, val year: String)
/** A model line on a make page. [manuals] is null when they're on the model's own page. */
data class WmModel(val name: String, val path: String, val facts: String, val count: Int, val manuals: List<WmManual>?)

/** A downloaded manual. */
data class WmPack(val root: String, val title: String, val pages: Int, val bytes: Long, val saved: Long)

private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/** Undo the HTML escaping in text taken from the site's markup. */
fun htmlText(s: String): String = s.replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
    .replace("&#39;", "'").replace("&#039;", "'").replace("&nbsp;", " ").replace("&rsaquo;", "›").replace("&ndash;", "–")
    .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toInt().toChar().toString() }
    .replace(Regex("\\s+"), " ").trim()

/**
 * Downloaded manuals: wm/<manual id>/ holds each page as a gzip file named by a hash of its
 * path, with index.json mapping path → file and mime type; wm/_shared/ holds the site's
 * stylesheet and fonts. A .complete file marks a finished download.
 */
class WmStore(context: Context) {
    val root = File(context.filesDir, "wm").apply { mkdirs() }
    private val indexes = HashMap<String, JSONObject>()
    private val _packs = MutableStateFlow(scan())
    val packs: StateFlow<List<WmPack>> = _packs

    fun id(manualRoot: String) = manualRoot.trim('/').replace(Regex("[^A-Za-z0-9._-]+"), "_").take(120)
    fun dir(manualRoot: String) = File(root, id(manualRoot))
    val shared get() = File(root, "_shared")

    private fun scan(): List<WmPack> = root.listFiles().orEmpty().mapNotNull { d ->
        val f = File(d, ".complete")
        if (!f.exists()) return@mapNotNull null
        try {
            val o = JSONObject(f.readText())
            WmPack(o.getString("root"), o.optString("title"), o.optInt("pages"), o.optLong("bytes"), o.optLong("saved"))
        } catch (e: Exception) { null }
    }.sortedBy { it.title }

    fun refresh() { indexes.clear(); _packs.value = scan() }
    fun isDownloaded(manualRoot: String) = _packs.value.any { it.root == manualRoot }

    private fun index(dir: File): JSONObject = synchronized(indexes) {
        indexes.getOrPut(dir.path) {
            val f = File(dir, "index.json")
            if (f.exists()) try { JSONObject(f.readText()) } catch (e: Exception) { JSONObject() } else JSONObject()
        }
    }

    /** The saved copy of a site path, if a downloaded manual (or the shared files) has it. */
    fun read(path: String): Pair<ByteArray, String>? {
        val p = path.substringBefore('#')
        val dirs = buildList {
            _packs.value.filter { p.startsWith(it.root) }.forEach { add(dir(it.root)) }
            if (p.startsWith("/assets/")) add(shared)
        }
        for (d in dirs) {
            val e = index(d).optJSONObject(p) ?: index(d).optJSONObject(p.substringBefore('?')) ?: continue
            val f = File(d, e.optString("file"))
            if (f.exists()) return GZIPInputStream(f.inputStream()).use { it.readBytes() } to e.optString("mime", "text/html")
        }
        return null
    }

    /** Writes one file into a manual (or shared) folder during a download. */
    fun write(dir: File, path: String, bytes: ByteArray, mime: String) {
        dir.mkdirs()
        val name = sha1(path)
        GZIPOutputStream(File(dir, name).outputStream()).use { it.write(bytes) }
        synchronized(indexes) { index(dir).put(path, JSONObject().put("file", name).put("mime", mime)) }
    }

    fun has(dir: File, path: String) = synchronized(indexes) { index(dir).has(path) }

    /** A file saved in [dir], finished or not (used to carry on an interrupted download). */
    fun readIn(dir: File, path: String): ByteArray? {
        val e = synchronized(indexes) { index(dir).optJSONObject(path) } ?: return null
        val f = File(dir, e.optString("file"))
        return if (f.exists()) GZIPInputStream(f.inputStream()).use { it.readBytes() } else null
    }

    fun saveIndex(dir: File) = synchronized(indexes) { File(dir, "index.json").writeText(index(dir).toString()) }

    fun finish(dir: File, manualRoot: String, title: String, pages: Int) {
        saveIndex(dir)
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        File(dir, ".complete").writeText(JSONObject().put("root", manualRoot).put("title", title).put("pages", pages)
            .put("bytes", bytes).put("saved", System.currentTimeMillis()).toString())
        saveIndex(shared)
        refresh()
    }

    fun delete(manualRoot: String) { dir(manualRoot).deleteRecursively(); refresh() }
}

class WorkshopSite(private val net: Net, val store: WmStore, private val userAgent: String) {
    private val client get() = net.client

    private fun request(path: String, cacheOnly: Boolean = false): Request = Request.Builder()
        .url(Wm.SITE + path).header("User-Agent", userAgent)
        .apply { if (cacheOnly) cacheControl(CacheControl.FORCE_CACHE) }.build()

    /** A site path's bytes and mime type: downloaded copy first, then the internet, then the HTTP cache. */
    fun fetchBlocking(path: String): Pair<ByteArray, String> {
        store.read(path)?.let { return it }
        try {
            client.newCall(request(path)).execute().use { r ->
                if (r.isSuccessful) return r.body!!.bytes() to (r.header("Content-Type")?.substringBefore(';') ?: "text/html")
                if (r.code == 404) throw NotFound(Wm.SITE + path)
                throw IOException("The site answered ${r.code}")
            }
        } catch (e: NotFound) { throw e } catch (e: IOException) {
            client.newCall(request(path, cacheOnly = true)).execute().use { r ->
                if (r.isSuccessful) return r.body!!.bytes() to (r.header("Content-Type")?.substringBefore(';') ?: "text/html")
            }
            throw e
        }
    }

    suspend fun html(path: String): String = withContext(Dispatchers.IO) { String(fetchBlocking(path).first, Charsets.UTF_8) }

    // ------------------------------------------------------------- reading lists --

    /** Every make, in the site's order, from the home page's grid. */
    suspend fun makes(): List<WmMake> {
        val h = html("/")
        val re = Regex("""<li[^>]*data-origin="([^"]*)"[^>]*>\s*<a href="/([a-z0-9_-]+)/"[^>]*>.*?<b>(.*?)</b>""", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(h).map { WmMake(it.groupValues[2], htmlText(it.groupValues[3]), htmlText(it.groupValues[1])) }
            .distinctBy { it.slug }.toList()
    }

    /** Model lines on a make page, in page order: lines listed in full, and cards that open a model page or a manual. */
    suspend fun make(slug: String): List<WmModel> {
        val h = html("/$slug/")
        val out = ArrayList<Pair<Int, WmModel>>()
        Regex("""<section class="mline"[^>]*>(.*?)</section>""", RegexOption.DOT_MATCHES_ALL).findAll(h).forEach { m ->
            val body = m.groupValues[1]
            val head = Regex("""<h2 class="mline__h">\s*<a href="([^"]+)">(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).find(body) ?: return@forEach
            val manuals = manualRows(body)
            out += m.range.first to WmModel(htmlText(head.groupValues[2]), head.groupValues[1], "", manuals.size, manuals)
        }
        Regex("""<a class="lcard"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(h).forEach { m ->
            val href = m.groupValues[1]; val body = m.groupValues[2]
            val name = Regex("""class="lcard__name">(.*?)</h[23]>""", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let(::htmlText) ?: return@forEach
            val facts = Regex("""class="lcard__facts">(.*?)</span>\s*<span class="lcard__go"""", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let(::htmlText) ?: ""
            val go = Regex("""class="lcard__go">(.*?)<span""", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.let(::htmlText) ?: ""
            val count = Regex("""(\d+) manuals?""").find(go)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val model = if (href.contains("/fullindex/"))
                WmModel(name, href, facts, 1, listOf(WmManual(go.ifBlank { name }, href, facts.substringBefore(' '))))
            else WmModel(name, href, facts, count, null)
            out += m.range.first to model
        }
        return out.sortedBy { it.first }.map { it.second }.distinctBy { it.path + it.name }
    }

    /** Manuals on a model page (or a site search). */
    suspend fun manuals(path: String): List<WmManual> = manualRows(html(path))

    private fun manualRows(h: String): List<WmManual> =
        Regex("""<tr>\s*<td><a href="([^"]*fullindex/)"[^>]*>(.*?)</a></td>(.*?)</tr>""", RegexOption.DOT_MATCHES_ALL).findAll(h).map { m ->
            val year = Regex("""class="mt__y">(.*?)</td>""", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[3])?.groupValues?.get(1)?.let(::htmlText) ?: ""
            val make = Regex("""class="mt__make">(.*?)</td>""", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[3])?.groupValues?.get(1)?.let(::htmlText)
            WmManual(listOfNotNull(make, htmlText(m.groupValues[2])).joinToString(" "), m.groupValues[1], year)
        }.distinctBy { it.path }.toList()

    // ------------------------------------------------------------- downloading --

    /** Chapter pages of a manual, from its index page. */
    fun chapterPaths(manualRoot: String, indexHtml: String): List<String> =
        Regex("""href="(?:${Regex.escape(Wm.SITE)})?(${Regex.escape(manualRoot)}fullindex/chapter-\d+/)""").findAll(indexHtml)
            .map { it.groupValues[1] }.distinct().toList()

    /** Page links of a manual on an index or chapter page. */
    fun pagePaths(manualRoot: String, html: String): List<String> =
        Regex("""href="(?:${Regex.escape(Wm.SITE)})?(${Regex.escape(manualRoot)}[^"#?]*)""").findAll(html)
            .map { it.groupValues[1] }.filter { !it.contains("/fullindex") && it != manualRoot && !it.contains("/assets/") }.distinct().toList()

    /** Pictures and the stylesheet a page uses (site paths). */
    fun assetPaths(html: String): List<String> =
        (Regex("""<img[^>]+src="(/[^"]+)"""").findAll(html).map { it.groupValues[1] } +
            Regex("""<link rel="stylesheet" href="(/[^"]+)"""").findAll(html).map { it.groupValues[1] })
            .distinct().toList()

    /** Plain download for the crawler (no offline lookup); returns body, mime and HTTP status. */
    fun downloadRaw(path: String): Triple<ByteArray?, String, Int> {
        client.newCall(Request.Builder().url(Wm.SITE + path).header("User-Agent", userAgent).build()).execute().use { r ->
            return Triple(if (r.isSuccessful) r.body!!.bytes() else null, r.header("Content-Type")?.substringBefore(';') ?: "text/html", r.code)
        }
    }
}

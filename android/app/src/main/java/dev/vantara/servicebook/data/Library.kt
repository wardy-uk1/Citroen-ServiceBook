package dev.vantara.servicebook.data

import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ------------------------------------------------------------------ models --

data class SelValue(val code: String, val label: String)
data class Selector(val id: String, val title: String, val isEngine: Boolean, val values: List<SelValue>)
data class Variant(val key: String, val selections: Map<String, String>, val label: String)
data class ModelInfo(val model: Model, val selectors: List<Selector>, val variants: List<Variant>) {
    val engineSelector get() = selectors.firstOrNull { it.isEngine }
}

data class Domain(val id: String, val label: String, val children: List<Domain>)
data class DocType(val typDoc: String, val label: String, val refs: List<String>)
data class VariantData(val label: String, val domains: List<Domain>, val leaves: Map<String, List<DocType>>)
data class DocSummary(val ref: String, val refDisplay: String, val title: String, val nature: String)

/** Variant keys look like "B0D=B0DAF&B0F=B0FBM"; files and routes use "B0D-B0DAF_B0F-B0FBM". */
object Keys {
    fun toFile(key: String) = if (key.isEmpty()) "default" else key.replace('=', '-').replace('&', '_')
    fun fromFile(file: String) = if (file == "default") "" else file.split('_').joinToString("&") { it.replaceFirst('-', '=') }
}

// -------------------------------------------------------------- dictionary --

/** Per-model translation dictionary (dict/en_GB.json). Sections are numbered. */
class Dict(private val json: JSONObject) {
    fun get(section: Int, code: String): String? {
        val s = json.optJSONObject(section.toString()) ?: return null
        return if (s.has(code)) s.optString(code) else null
    }
    fun lcdv(code: String) = get(114, code) ?: get(14, code) ?: code

    companion object {
        const val NATURE = 1; const val ORGAN = 2; const val PART_TITLE = 8; const val PHRASE = 9
        const val ORGAN2 = 12; const val SELECTOR = 16; const val FUNCTION = 37; const val UI = 38
    }
}

/** The bits of the document format needed natively (titles for lists). Rendering is shared JS. */
object DocText {
    private fun tag(n: Any?) = (n as? JSONArray)?.optString(0)
    private fun attrs(n: JSONArray) = n.optJSONObject(1) ?: JSONObject()
    private fun kids(n: JSONArray) = n.optJSONArray(2) ?: JSONArray()
    private fun child(n: JSONArray?, t: String): JSONArray? {
        if (n == null) return null
        val k = kids(n)
        for (i in 0 until k.length()) { val c = k.opt(i); if (tag(c) == t) return c as JSONArray }
        return null
    }
    private fun text(n: Any?): String = when (n) {
        is String -> n
        is JSONArray -> buildString { val k = kids(n); for (i in 0 until k.length()) append(text(k.opt(i))) }
        else -> ""
    }

    private fun phrase(n: JSONArray, dict: Dict): String {
        val code = attrs(n).optString("code")
        val tpl = dict.get(Dict.PHRASE, code) ?: return "[$code]"
        val params = ArrayList<String>()
        val k = kids(n)
        for (i in 0 until k.length()) { val c = k.opt(i); if (tag(c) == "param") params += text(c) }
        val out = Regex("""\*(\d+)""").replace(tpl.replace('\'', '’')) { m ->
            val p = params.getOrNull(m.groupValues[1].toInt() - 1)
            if (p == null || p == "/") "" else p
        }
        return out.replaceFirstChar { it.uppercase() }
    }

    private fun plain(n: JSONArray, dict: Dict): String = buildString {
        val k = kids(n)
        for (i in 0 until k.length()) {
            when (val c = k.opt(i)) {
                is String -> if (c.isNotBlank()) append(c)
                is JSONArray -> when (tag(c)) {
                    "phrase" -> append(phrase(c, dict))
                    "param" -> {}
                    else -> append(plain(c, dict))
                }
            }
        }
    }.replace(Regex("\\s+"), " ").trim()

    fun title(tree: JSONArray, dict: Dict): String {
        for (kind in listOf("gam", "inc")) child(tree, kind)?.let { k -> return child(k, "titre")?.let { plain(it, dict) } ?: "" }
        child(tree, "mpr")?.let { m ->
            val id = child(m, "sti")?.let { attrs(it).optString("ident") } ?: ""
            return dict.get(Dict.PART_TITLE, id) ?: id
        }
        child(tree, "bdt")?.let { b ->
            val p = attrs(b).optString("cod-page")
            return dict.get(Dict.ORGAN2, p) ?: dict.get(Dict.ORGAN, p) ?: p
        }
        return ""
    }
}

// ----------------------------------------------------------------- library --

class Library(private val data: DataSource, private val catalog: Catalog) {
    private val dicts = LruCache<String, Dict>(2)
    private val dictLock = Mutex()
    private val infos = HashMap<String, ModelInfo>()
    private val summaries = LruCache<String, DocSummary>(3000)
    private val indexes = LruCache<String, SearchIndex>(1)
    private val indexLock = Mutex()

    /** The model's search index (loaded once, ~2 MB). */
    suspend fun searchIndex(ldp: String): SearchIndex = indexLock.withLock {
        indexes.get(ldp) ?: withContext(Dispatchers.Default) {
            SearchIndex.parse(JSONObject(data.text(repoOf(ldp), "search/en_GB/$ldp.json")))
        }.also { indexes.put(ldp, it) }
    }

    /** Label for a document type ("Parts", "Repair procedures", "Labour times"…). */
    suspend fun typeLabel(ldp: String, typDoc: String): String =
        dict(ldp).get(Dict.UI, "LIBTYPDOC$typDoc") ?: when (typDoc) { "1" -> "Parts"; "2" -> "Repair procedures"; "6" -> "Labour times"; else -> "Documents" }

    private fun repoOf(ldp: String) = catalog.byLdp(ldp)?.repo ?: error("Unknown model $ldp")

    suspend fun dict(ldp: String): Dict = dictLock.withLock {
        dicts.get(ldp) ?: withContext(Dispatchers.Default) {
            Dict(JSONObject(data.text(repoOf(ldp), "dict/en_GB.json")))
        }.also { dicts.put(ldp, it) }
    }

    suspend fun model(ldp: String): ModelInfo {
        infos[ldp]?.let { return it }
        val model = catalog.byLdp(ldp) ?: error("Unknown model $ldp")
        val json = JSONObject(data.text(model.repo, "vehicles/$ldp.json"))
        val dict = dict(ldp)
        val selArr = json.optJSONArray("selectors") ?: JSONArray()
        val selectors = (0 until selArr.length()).map { i ->
            val s = selArr.getJSONObject(i)
            val id = s.getString("id")
            val raw = dict.get(Dict.SELECTOR, id) ?: s.optString("title")
            val upper = raw.uppercase()
            val isEngine = upper == "ENGINE" || upper == "MOTEUR"
            val title = when {
                isEngine -> "Engine"
                upper == "SILHOUETTE" -> "Body"
                upper.startsWith("BOITE") || upper == "GEARBOX" -> "Gearbox"
                else -> raw.lowercase().replaceFirstChar { it.uppercase() }
            }
            val vals = s.getJSONArray("values")
            Selector(id, title, isEngine, (0 until vals.length()).map { j ->
                val v = vals.getJSONObject(j)
                SelValue(v.getString("val"), dict.get(114, v.getString("val")) ?: dict.get(14, v.getString("val")) ?: v.optString("lib"))
            })
        }
        val varArr = json.optJSONArray("variants") ?: JSONArray()
        val variants = (0 until varArr.length()).map { i ->
            val v = varArr.getJSONObject(i)
            val sel = v.optJSONObject("selections") ?: JSONObject()
            val map = sel.keys().asSequence().associateWith { sel.getString(it) }
            Variant(v.getString("key"), map, variantLabel(map, dict, v.optString("label")))
        }
        return ModelInfo(model, selectors, variants).also { infos[ldp] = it }
    }

    fun variantLabel(sel: Map<String, String>, dict: Dict, fallback: String): String {
        if (sel.isEmpty()) return fallback.ifBlank { "All versions" }
        return sel.values.joinToString(" · ") { dict.lcdv(it) }
    }

    suspend fun variant(ldp: String, key: String): VariantData {
        val dict = dict(ldp)
        val json = JSONObject(data.text(repoOf(ldp), "variants/$ldp/${Keys.toFile(key)}.json"))
        fun domain(o: JSONObject): Domain {
            val kids = o.optJSONArray("children") ?: JSONArray()
            val phrase = o.optString("phrase")
            val label = (if (phrase.isNotEmpty()) dict.get(Dict.FUNCTION, phrase) else null)
                ?.replaceFirstChar { it.uppercase() } ?: o.optString("label")
            return Domain(o.getString("id"), label, (0 until kids.length()).map { domain(kids.getJSONObject(it)) })
        }
        val doms = json.getJSONArray("domains")
        val leavesJson = json.optJSONObject("leaves") ?: JSONObject()
        val leaves = leavesJson.keys().asSequence().associateWith { id ->
            val types = leavesJson.getJSONObject(id).optJSONArray("types") ?: JSONArray()
            (0 until types.length()).map { i ->
                val t = types.getJSONObject(i)
                val refs = t.optJSONArray("refs") ?: JSONArray()
                DocType(
                    t.getString("typDoc"),
                    dict.get(Dict.UI, "LIBTYPDOC" + t.getString("typDoc")) ?: t.optString("label"),
                    (0 until refs.length()).map { refs.getString(it) },
                )
            }
        }
        val v = json.getJSONObject("variant")
        val sel = v.optJSONObject("selections") ?: JSONObject()
        val label = variantLabel(sel.keys().asSequence().associateWith { sel.getString(it) }, dict, v.optString("label"))
        return VariantData(label, (0 until doms.length()).map { domain(doms.getJSONObject(it)) }, leaves)
    }

    /** Titles for a list of documents (fetched in parallel, cached). */
    suspend fun summaries(ldp: String, refs: List<String>): List<DocSummary> = coroutineScope {
        val dict = dict(ldp)
        val repo = repoOf(ldp)
        val gate = Semaphore(8)
        refs.map { ref ->
            async(Dispatchers.IO) {
                summaries.get("$ldp/$ref") ?: gate.withPermit {
                    try {
                        val j = JSONObject(data.text(repo, "docs/$ref.json"))
                        val tree = j.optJSONArray("tree")
                        val nat = j.optString("natureCode")
                        DocSummary(
                            ref, j.optString("refDisplay", ref),
                            (tree?.let { DocText.title(it, dict) }).takeUnless { it.isNullOrBlank() } ?: j.optString("title", ref),
                            (if (nat.isNotEmpty()) dict.get(Dict.PHRASE, nat)?.replaceFirstChar { it.uppercase() } else null) ?: j.optString("nature"),
                        ).also { summaries.put("$ldp/$ref", it) }
                    } catch (e: Exception) {
                        DocSummary(ref, ref, ref, "Not available offline")
                    }
                }
            }
        }.awaitAll()
    }
}

package dev.vantara.servicebook.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

data class SearchHit(val ref: String, val title: String, val typDoc: String, val nature: String, val score: Double)

/**
 * Full-text search over a model's ready-made index (data/search/en_GB/<ldp>.json,
 * a MiniSearch v2 export covering title, applicability, nature and body text).
 * Ranking is BM25 with exact, prefix and small-typo matches, like the website.
 */
class SearchIndex private constructor(
    private val terms: Array<String>,                 // sorted
    private val postings: Array<IntArray>,            // per term: [field, doc, tf, field, doc, tf, …]
    private val refs: Array<String?>,                 // short doc id → document ref
    private val titles: Array<String>,
    private val types: Array<String>,
    private val natures: Array<String>,
    private val fieldLen: Array<IntArray>,            // doc → length per field
    private val avgLen: DoubleArray,
    private val docCount: Int,
) {
    companion object {
        private const val K = 1.2
        private const val B = 0.7
        private const val PREFIX_WEIGHT = 0.375
        private const val FUZZY_WEIGHT = 0.45
        private val FIELD_BOOST = doubleArrayOf(2.0, 1.0, 1.0, 1.0)   // title counts double
        private val SPLIT = Regex("""[\n\r\p{Z}\p{P}]+""")

        fun tokens(text: String): List<String> = text.lowercase().split(SPLIT).filter { it.isNotEmpty() }

        fun parse(json: JSONObject): SearchIndex {
            val ids = json.getJSONObject("documentIds")
            val n = json.getInt("nextId")
            val refs = arrayOfNulls<String>(n)
            ids.keys().forEach { k -> refs[k.toInt()] = ids.getString(k) }

            val stored = json.optJSONObject("storedFields") ?: JSONObject()
            val titles = Array(n) { "" }; val types = Array(n) { "" }; val natures = Array(n) { "" }
            stored.keys().forEach { k ->
                val o = stored.getJSONObject(k); val i = k.toInt()
                titles[i] = o.optString("title"); types[i] = o.optString("typDoc"); natures[i] = o.optString("nature")
            }

            val fl = json.getJSONObject("fieldLength")
            val fieldLen = Array(n) { IntArray(4) }
            fl.keys().forEach { k ->
                val a = fl.getJSONArray(k); val row = fieldLen[k.toInt()]
                for (f in 0 until min(4, a.length())) row[f] = a.optInt(f)
            }
            val al = json.getJSONArray("averageFieldLength")
            val avg = DoubleArray(4) { if (it < al.length()) max(al.optDouble(it, 1.0), 1e-6) else 1.0 }

            val idx = json.getJSONArray("index")
            val pairs = ArrayList<Pair<String, IntArray>>(idx.length())
            for (i in 0 until idx.length()) {
                val e = idx.getJSONArray(i)
                val term = e.getString(0)
                val fields = e.getJSONObject(1)
                val list = ArrayList<Int>()
                fields.keys().forEach { f ->
                    val docs = fields.getJSONObject(f)
                    docs.keys().forEach { d -> list += f.toInt(); list += d.toInt(); list += docs.getInt(d) }
                }
                pairs += term to list.toIntArray()
            }
            pairs.sortBy { it.first }
            return SearchIndex(
                pairs.map { it.first }.toTypedArray(), pairs.map { it.second }.toTypedArray(),
                refs, titles, types, natures, fieldLen, avg, max(json.optInt("documentCount", n), 1),
            )
        }
    }

    /** Documents matching the query, best first. [allowed] limits results to those refs. */
    fun search(query: String, allowed: Set<String>? = null, limit: Int = 200): List<SearchHit> {
        val q = tokens(query)
        if (q.isEmpty()) return emptyList()
        val score = HashMap<Int, Double>()
        val matched = HashMap<Int, Int>()          // doc → how many query words it matched
        q.forEachIndexed { qi, word ->
            val perDoc = HashMap<Int, Double>()
            fun add(termIndex: Int, weight: Double) {
                val p = postings[termIndex]
                val docsWithTerm = HashSet<Int>()
                var i = 0
                while (i < p.size) { docsWithTerm += p[i + 1]; i += 3 }
                val idf = ln(1 + (docCount - docsWithTerm.size + 0.5) / (docsWithTerm.size + 0.5))
                i = 0
                while (i < p.size) {
                    val f = p[i]; val d = p[i + 1]; val tf = p[i + 2].toDouble()
                    if (f < 4) {
                        val len = fieldLen.getOrNull(d)?.get(f)?.toDouble() ?: avgLen[f]
                        val s = idf * (tf * (K + 1)) / (tf + K * (1 - B + B * len / avgLen[f])) * FIELD_BOOST[f] * weight
                        perDoc[d] = (perDoc[d] ?: 0.0) + s
                    }
                    i += 3
                }
            }
            // exact + prefix matches
            var lo = lowerBound(word)
            while (lo < terms.size && terms[lo].startsWith(word)) {
                add(lo, if (terms[lo].length == word.length) 1.0 else PREFIX_WEIGHT * word.length / terms[lo].length)
                lo++
            }
            // small typos for longer words (about one wrong letter in five); short words
            // are left exact, or "glow" would also find "flow" and "blow"
            if (word.length >= 5) {
                val maxEd = max(1, (word.length * 0.2).toInt())
                for (ti in terms.indices) {
                    val t = terms[ti]
                    if (abs(t.length - word.length) > maxEd || t.startsWith(word)) continue
                    val ed = editDistance(word, t, maxEd)
                    if (ed in 1..maxEd) add(ti, FUZZY_WEIGHT * (1.0 - ed.toDouble() / (word.length + 1)))
                }
            }
            perDoc.forEach { (d, s) ->
                score[d] = (score[d] ?: 0.0) + s
                matched[d] = (matched[d] ?: 0) + 1
            }
        }
        var candidates = score.keys.filter { d -> refs.getOrNull(d)?.let { allowed == null || it in allowed } == true }
        // If some documents contain every word typed, show only those.
        if (q.size > 1 && candidates.any { matched[it] == q.size }) candidates = candidates.filter { matched[it] == q.size }
        val hits = candidates.map { d ->
            val all = matched[d] ?: 0
            SearchHit(refs[d]!!, titles[d].ifBlank { refs[d]!! }, types[d], natures[d], score[d]!! * all * all / (q.size * q.size).toDouble())
        }.sortedByDescending { it.score }
        // Drop weak matches: anything scoring under a quarter of the best result.
        val top = hits.firstOrNull()?.score ?: return emptyList()
        return hits.filter { it.score >= top * 0.25 }.take(limit)
    }

    private fun lowerBound(word: String): Int {
        var lo = 0; var hi = terms.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (terms[mid] < word) lo = mid + 1 else hi = mid }
        return lo
    }

    /** Levenshtein distance, giving up (returning max+1) once it exceeds [max]. */
    private fun editDistance(a: String, b: String, max: Int): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > max) return max + 1
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}

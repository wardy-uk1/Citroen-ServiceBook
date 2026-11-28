package dev.vantara.servicebook.vin

import android.content.Context
import org.json.JSONObject
import java.util.Calendar

data class VinResult(
    val vin: String,
    val error: String? = null,
    val year: Int? = null,
    val models: List<String> = emptyList(),
    val modelCode: String = "",
    val engineCode: String = "",
    val engineTokens: List<String> = emptyList(),
)

/** Offline Citroën VIN decoding, using the shared rules in shared/vin/rules.json. */
class VinDecoder(context: Context) {
    private data class Rule(val re: Regex, val models: List<String>, val split: Int?)

    private val makes: List<String>
    private val rules: List<Rule>
    private val engines: Map<String, List<String>>
    val bodyHints: Map<String, Map<String, String>>

    init {
        val json = JSONObject(context.assets.open("vin/rules.json").bufferedReader().use { it.readText() })
        val m = json.getJSONArray("makes")
        makes = (0 until m.length()).map { m.getString(it) }
        val r = json.getJSONArray("models")
        rules = (0 until r.length()).map { i ->
            val o = r.getJSONObject(i)
            val ms = o.getJSONArray("models")
            Rule(Regex(o.getString("re")), (0 until ms.length()).map { ms.getString(it) }, if (o.has("split")) o.getInt("split") else null)
        }
        val e = json.getJSONObject("engines")
        engines = e.keys().asSequence().associateWith { k -> val a = e.getJSONArray(k); (0 until a.length()).map { a.getString(it) } }
        val b = json.optJSONObject("bodyHints") ?: JSONObject()
        bodyHints = b.keys().asSequence().associateWith { k ->
            val o = b.getJSONObject(k); o.keys().asSequence().associateWith { o.getString(it) }
        }
    }

    fun clean(raw: String) = raw.uppercase().filter { it.isLetterOrDigit() }

    fun decode(raw: String): VinResult {
        val vin = clean(raw)
        if (vin.length != 17) return VinResult(vin, "A VIN is 17 characters – this one has ${vin.length}.")
        if (vin.any { it == 'I' || it == 'O' || it == 'Q' }) return VinResult(vin, "VINs never contain I, O or Q – check for 1 and 0.")
        val wmi = vin.take(3)
        if (wmi !in makes) return VinResult(vin, "This doesn’t look like a Citroën VIN (they start with ${makes.joinToString(" or ")}; this starts with $wmi).")
        val vds = vin.substring(3, 9)
        val rule = rules.firstOrNull { it.re.containsMatchIn(vds) }
        val year = year(vin[9])
        var models = rule?.models ?: emptyList()
        if (rule?.split != null && year != null && models.size == 2) models = listOf(if (year <= rule.split) models[0] else models[1])
        val engineCode = vds.substring(2, 5)
        return VinResult(vin, null, year, models, vds.take(2), engineCode, engines[engineCode] ?: emptyList())
    }

    private fun year(c: Char): Int? {
        if (c in '1'..'9') return 2000 + (c - '0')
        val i = "ABCDEFGHJKLMNPRSTVWXY".indexOf(c)
        if (i < 0) return null
        val max = Calendar.getInstance().get(Calendar.YEAR) + 1
        return listOf(2010 + i, 1980 + i).firstOrNull { it <= max }
    }

    /** Which engine values in a model's list match this VIN's engine code. */
    fun matchEngines(tokens: List<String>, values: List<Pair<String, String>>): List<String> {
        fun norm(s: String) = s.uppercase().replace(Regex("\\s+"), " ")
        for (t in tokens) {
            val nt = norm(t)
            val hits = values.filter { (_, label) -> norm(label).contains(nt) }.map { it.first }
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }
}

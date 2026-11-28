package dev.vantara.servicebook.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Model(
    val ldp: String,
    val repo: String,
    val name: String,
    val group: String,       // "Private vehicles" / "Commercial vehicles"
    val bytes: Long,         // full dataset size (for download estimates)
    val documents: Int,
)

/** The list of models, bundled with the app so it works offline from the first launch. */
class Catalog(context: Context) {
    val models: List<Model>
    val groups: List<Pair<String, List<Model>>>

    init {
        val assets = context.assets
        fun read(name: String) = assets.open(name).bufferedReader().use { it.readText() }
        val dict = JSONObject(read("catalog/en_GB.json"))
        val names = dict.optJSONObject("15") ?: JSONObject()
        val ui = dict.optJSONObject("38") ?: JSONObject()
        val sets = JSONObject(read("catalog/manifest.json")).getJSONObject("report").getJSONObject("datasets")
        val arr = JSONArray(read("catalog/vehicles.json"))

        val all = ArrayList<Model>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ldp = o.getString("ldp")
            val set = sets.optJSONObject(ldp)
            all += Model(
                ldp = ldp,
                repo = o.getString("repo"),
                name = names.optString(ldp, o.getString("label")),
                group = ui.optString("accueil.lib" + o.optString("groupCode"), o.optString("group")),
                bytes = set?.optLong("bytes") ?: 0L,
                documents = set?.optInt("documents") ?: 0,
            )
        }
        groups = all.groupBy { it.group }.map { it.key to it.value }
        models = all.distinctBy { it.ldp }
    }

    fun byLdp(ldp: String): Model? = models.firstOrNull { it.ldp == ldp }
}

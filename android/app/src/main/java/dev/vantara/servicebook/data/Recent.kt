package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RecentDoc(val ldp: String, val variantKey: String, val ref: String, val title: String, val opened: Long)

/** The last few documents opened, newest first (on the device only). */
class Recent(context: Context) {
    private val prefs = context.getSharedPreferences("recent", Context.MODE_PRIVATE)
    private val _docs = MutableStateFlow(load())
    val docs: StateFlow<List<RecentDoc>> = _docs

    private fun load(): List<RecentDoc> = try {
        val arr = JSONArray(prefs.getString("docs", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            RecentDoc(o.optString("ldp"), o.optString("variantKey"), o.optString("ref"), o.optString("title"), o.optLong("opened"))
        }.filter { it.ldp.isNotBlank() && it.ref.isNotBlank() }
    } catch (e: Exception) { emptyList() }

    private fun save(list: List<RecentDoc>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(JSONObject().put("ldp", d.ldp).put("variantKey", d.variantKey).put("ref", d.ref).put("title", d.title).put("opened", d.opened))
        }
        prefs.edit().putString("docs", arr.toString()).apply()
        _docs.value = list
    }

    fun add(ldp: String, variantKey: String, ref: String, title: String) {
        if (title.isBlank()) return
        val item = RecentDoc(ldp, variantKey, ref, title, System.currentTimeMillis())
        save((listOf(item) + _docs.value.filterNot { it.ldp == ldp && it.variantKey == variantKey && it.ref == ref }).take(MAX))
    }

    fun clear() = save(emptyList())

    companion object { const val MAX = 8 }
}

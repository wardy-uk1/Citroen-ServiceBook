package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A starred document or system for one version of a model. Bookmarks belong to the
 * version (model + variant key), so they show on that car whether it was opened from
 * My garage or by browsing.
 */
data class Bookmark(
    val id: String = UUID.randomUUID().toString(),
    val ldp: String,
    val variantKey: String,
    /** "doc" for a document, "system" for a system's document list. */
    val kind: String,
    /** Document ref, or the system's function id. */
    val ref: String,
    val title: String,
    /** e.g. "Repair procedures" or "Mechanical › Engine". */
    val detail: String = "",
    val note: String = "",
    val created: Long = System.currentTimeMillis(),
) {
    companion object {
        const val DOC = "doc"
        const val SYSTEM = "system"
    }
}

/** Bookmarks, stored on the device only (and included in backups). */
class Bookmarks(context: Context) {
    private val prefs = context.getSharedPreferences("bookmarks", Context.MODE_PRIVATE)
    private val _all = MutableStateFlow(fromJson(JSONArray(prefs.getString("list", "[]"))))
    val all: StateFlow<List<Bookmark>> = _all

    private fun save(list: List<Bookmark>) {
        prefs.edit().putString("list", toJson(list).toString()).apply()
        _all.value = list
    }

    fun find(ldp: String, key: String, kind: String, ref: String, list: List<Bookmark> = _all.value) =
        list.firstOrNull { it.ldp == ldp && it.variantKey == key && it.kind == kind && it.ref == ref }

    /** Newest first. */
    fun forVariant(ldp: String, key: String, list: List<Bookmark> = _all.value) =
        list.filter { it.ldp == ldp && it.variantKey == key }.sortedByDescending { it.created }

    /** Adds or updates (one bookmark per document/system per version). */
    fun put(b: Bookmark) {
        val existing = find(b.ldp, b.variantKey, b.kind, b.ref)
        val item = if (existing != null) b.copy(id = existing.id, created = existing.created) else b
        save(_all.value.filterNot { it.id == item.id } + item)
    }

    fun delete(id: String) = save(_all.value.filterNot { it.id == id })

    /** Adds or updates every bookmark in [list] (matched by id, then by target); returns how many were new. */
    fun merge(list: List<Bookmark>): Int {
        var added = 0
        var current = _all.value
        list.forEach { b ->
            val same = current.firstOrNull { it.id == b.id } ?: find(b.ldp, b.variantKey, b.kind, b.ref, current)
            if (same == null) added++
            current = current.filterNot { it.id == same?.id } + (if (same != null) b.copy(id = same.id) else b)
        }
        save(current)
        return added
    }

    companion object {
        fun toJson(list: List<Bookmark>) = JSONArray().apply {
            list.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id); put("ldp", b.ldp); put("variantKey", b.variantKey); put("kind", b.kind)
                    put("ref", b.ref); put("title", b.title); put("created", b.created)
                    if (b.detail.isNotBlank()) put("detail", b.detail)
                    if (b.note.isNotBlank()) put("note", b.note)
                })
            }
        }

        fun fromJson(arr: JSONArray): List<Bookmark> = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val ldp = o.optString("ldp"); val ref = o.optString("ref")
            if (ldp.isBlank() || ref.isBlank()) return@mapNotNull null // skip a damaged entry rather than lose the rest
            Bookmark(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                ldp = ldp, variantKey = o.optString("variantKey"),
                kind = if (o.optString("kind") == Bookmark.SYSTEM) Bookmark.SYSTEM else Bookmark.DOC,
                ref = ref, title = o.optString("title").ifBlank { ref }, detail = o.optString("detail"),
                note = o.optString("note"), created = o.optLong("created", System.currentTimeMillis()),
            )
        }
    }
}

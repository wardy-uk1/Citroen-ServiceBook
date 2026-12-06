package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** A manual page a job was done from, so the record can open it again. */
data class DocLink(val ldp: String, val variantKey: String, val ref: String, val title: String)

/** One job in a car's service history. */
data class ServiceRecord(
    val id: String = UUID.randomUUID().toString(),
    val vin: String,
    val date: LocalDate,
    val mileage: Int? = null,
    val title: String,
    val notes: String = "",
    val cost: String = "",
    /** When the next service is due, if this job sets one. */
    val nextDate: LocalDate? = null,
    val nextMileage: Int? = null,
    val doc: DocLink? = null,
)

/** When a car's next service is due, from its most recent job that set one. */
data class Due(val date: LocalDate?, val mileage: Int?, val from: ServiceRecord) {
    fun daysLeft(today: LocalDate = LocalDate.now()): Long? = date?.let { java.time.temporal.ChronoUnit.DAYS.between(today, it) }
    fun overdue(today: LocalDate = LocalDate.now()) = (daysLeft(today) ?: 1) < 0
}

/** Service history for the cars in My garage, stored on the device only. */
class ServiceLog(context: Context) {
    private val prefs = context.getSharedPreferences("services", Context.MODE_PRIVATE)
    private val _records = MutableStateFlow(fromJson(JSONArray(prefs.getString("records", "[]"))))
    val records: StateFlow<List<ServiceRecord>> = _records

    private fun save(list: List<ServiceRecord>) {
        prefs.edit().putString("records", toJson(list).toString()).apply()
        _records.value = list
    }

    fun get(id: String) = _records.value.firstOrNull { it.id == id }

    /** Newest first. */
    fun forCar(vin: String, all: List<ServiceRecord> = _records.value) =
        all.filter { it.vin == vin }.sortedWith(compareByDescending<ServiceRecord> { it.date }.thenByDescending { it.mileage ?: 0 })

    fun put(r: ServiceRecord) = save(_records.value.filterNot { it.id == r.id } + r)
    fun delete(id: String) = save(_records.value.filterNot { it.id == id })
    /** Moves a car's jobs to its corrected VIN. */
    fun changeVin(old: String, new: String) = save(_records.value.map { if (it.vin == old) it.copy(vin = new) else it })

    /** Adds or updates (by id) every record in [list]; returns how many were new. */
    fun merge(list: List<ServiceRecord>): Int {
        val known = _records.value.map { it.id }.toSet()
        save(_records.value.filterNot { r -> list.any { it.id == r.id } } + list)
        return list.count { it.id !in known }
    }

    fun due(vin: String, all: List<ServiceRecord> = _records.value): Due? =
        forCar(vin, all).firstOrNull { it.nextDate != null || it.nextMileage != null }
            ?.let { Due(it.nextDate, it.nextMileage, it) }

    /** Highest mileage recorded for the car. */
    fun lastMileage(vin: String) = _records.value.filter { it.vin == vin }.mapNotNull { it.mileage }.maxOrNull()

    companion object {
        fun toJson(list: List<ServiceRecord>) = JSONArray().apply {
            list.forEach { r ->
                put(JSONObject().apply {
                    put("id", r.id); put("vin", r.vin); put("date", r.date.toString()); put("title", r.title)
                    r.mileage?.let { put("mileage", it) }
                    if (r.notes.isNotBlank()) put("notes", r.notes)
                    if (r.cost.isNotBlank()) put("cost", r.cost)
                    r.nextDate?.let { put("nextDate", it.toString()) }
                    r.nextMileage?.let { put("nextMileage", it) }
                    r.doc?.let { d ->
                        put("doc", JSONObject().put("ldp", d.ldp).put("variantKey", d.variantKey).put("ref", d.ref).put("title", d.title))
                    }
                })
            }
        }

        fun fromJson(arr: JSONArray): List<ServiceRecord> = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            try {
                ServiceRecord(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    vin = o.getString("vin"),
                    date = LocalDate.parse(o.getString("date")),
                    mileage = if (o.has("mileage")) o.optInt("mileage") else null,
                    title = o.optString("title"),
                    notes = o.optString("notes"),
                    cost = o.optString("cost"),
                    nextDate = o.optString("nextDate").takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) },
                    nextMileage = if (o.has("nextMileage")) o.optInt("nextMileage") else null,
                    doc = o.optJSONObject("doc")?.let { d ->
                        DocLink(d.optString("ldp"), d.optString("variantKey"), d.optString("ref"), d.optString("title"))
                    },
                )
            } catch (e: Exception) {
                null // skip a damaged entry rather than lose the rest
            }
        }
    }
}

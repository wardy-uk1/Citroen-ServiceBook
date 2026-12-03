package dev.vantara.servicebook.data

import android.content.Context
import android.net.Uri
import dev.vantara.servicebook.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate

/**
 * Backs up everything you've entered (My garage, service history and bookmarks) to a JSON file you choose,
 * and restores it. Restoring adds to what's there; cars with the same VIN and jobs already saved are updated.
 */
class Backup(private val context: Context, private val garage: Garage, private val services: ServiceLog, private val bookmarks: Bookmarks) {

    data class Restored(val cars: Int, val newCars: Int, val jobs: Int, val newJobs: Int, val bookmarks: Int = 0, val newBookmarks: Int = 0)

    fun suggestedName() = "ServiceBook-backup-${LocalDate.now()}.json"

    fun toJson(): JSONObject = JSONObject().apply {
        put("app", APP)
        put("format", FORMAT)
        put("appVersion", BuildConfig.VERSION_NAME)
        put("exported", java.time.Instant.now().toString())
        put("cars", Garage.toJson(garage.cars.value))
        put("services", ServiceLog.toJson(services.records.value))
        put("bookmarks", Bookmarks.toJson(bookmarks.all.value))
    }

    suspend fun write(uri: Uri) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Couldn’t open the file.")
        out.use { it.write(toJson().toString(2).toByteArray()) }
    }

    suspend fun restore(uri: Uri): Restored = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) }
            ?: throw IOException("Couldn’t open the file.")
        val json = try { JSONObject(text) } catch (e: Exception) { throw IOException("That isn’t a ServiceBook backup.") }
        if (json.optString("app") != APP) throw IOException("That isn’t a ServiceBook backup.")
        if (json.optInt("format") > FORMAT) throw IOException("This backup is from a newer ServiceBook. Update the app first.")
        val cars = Garage.fromJson(json.optJSONArray("cars") ?: org.json.JSONArray())
        val jobs = ServiceLog.fromJson(json.optJSONArray("services") ?: org.json.JSONArray())
        // Older backups have no bookmarks; that's fine.
        val marks = Bookmarks.fromJson(json.optJSONArray("bookmarks") ?: org.json.JSONArray())
        val added = garage.merge(cars)
        val addedJobs = services.merge(jobs)
        val addedMarks = bookmarks.merge(marks)
        Restored(cars.size, added, jobs.size, addedJobs, marks.size, addedMarks)
    }

    companion object {
        const val APP = "ServiceBook"
        const val FORMAT = 1
    }
}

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
 * Backs up everything you've entered (My garage) to a JSON file you choose,
 * and restores it. Restoring adds to what's there; cars with the same VIN are updated.
 */
class Backup(private val context: Context, private val garage: Garage) {

    data class Restored(val cars: Int, val newCars: Int)

    fun suggestedName() = "ServiceBook-backup-${LocalDate.now()}.json"

    fun toJson(): JSONObject = JSONObject().apply {
        put("app", APP)
        put("format", FORMAT)
        put("appVersion", BuildConfig.VERSION_NAME)
        put("exported", java.time.Instant.now().toString())
        put("cars", Garage.toJson(garage.cars.value))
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
        val added = withContext(Dispatchers.Main) { garage.merge(cars) }
        Restored(cars.size, added)
    }

    companion object {
        const val APP = "ServiceBook"
        const val FORMAT = 1
    }
}

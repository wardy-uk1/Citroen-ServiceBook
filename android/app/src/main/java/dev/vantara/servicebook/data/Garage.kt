package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class Car(
    val vin: String,
    val name: String,
    val ldp: String,
    val variantKey: String,
    val variantLabel: String,
    val year: Int?,
)

/** "My garage": the cars you've saved, stored on the device only. */
class Garage(context: Context) {
    private val prefs = context.getSharedPreferences("garage", Context.MODE_PRIVATE)
    private val _cars = MutableStateFlow(load())
    val cars: StateFlow<List<Car>> = _cars

    private fun load(): List<Car> = fromJson(JSONArray(prefs.getString("cars", "[]")))

    private fun save(list: List<Car>) {
        prefs.edit().putString("cars", toJson(list).toString()).apply()
        _cars.value = list
    }

    /** Adds or updates (by VIN) every car in [list]; returns how many were new. */
    fun merge(list: List<Car>): Int {
        val known = _cars.value.map { it.vin }.toSet()
        save(_cars.value.filterNot { c -> list.any { it.vin == c.vin } } + list)
        return list.count { it.vin !in known }
    }

    /** Adds the car, or updates it if that VIN is already saved. */
    fun put(car: Car) = save(_cars.value.filterNot { it.vin == car.vin } + car)
    fun rename(vin: String, name: String) = save(_cars.value.map { if (it.vin == vin) it.copy(name = name) else it })
    fun remove(vin: String) = save(_cars.value.filterNot { it.vin == vin })
    /** Corrects a car's VIN (e.g. a camera misread). The caller moves its service history too. */
    fun changeVin(old: String, new: String) = save(_cars.value.map { if (it.vin == old) it.copy(vin = new) else it })

    companion object {
        fun toJson(list: List<Car>) = JSONArray().apply {
            list.forEach { c ->
                put(JSONObject().apply {
                    put("vin", c.vin); put("name", c.name); put("ldp", c.ldp); put("variantKey", c.variantKey)
                    put("variantLabel", c.variantLabel); c.year?.let { put("year", it) }
                })
            }
        }

        fun fromJson(arr: JSONArray): List<Car> = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Car(
                o.optString("vin"), o.optString("name"), o.optString("ldp"), o.optString("variantKey"),
                o.optString("variantLabel"), if (o.has("year")) o.optInt("year") else null,
            )
        }.filter { it.vin.isNotBlank() }
    }
}

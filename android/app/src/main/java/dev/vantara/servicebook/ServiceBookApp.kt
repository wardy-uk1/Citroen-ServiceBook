package dev.vantara.servicebook

import android.app.Application
import dev.vantara.servicebook.data.Backup
import dev.vantara.servicebook.data.Bookmarks
import dev.vantara.servicebook.data.Catalog
import dev.vantara.servicebook.data.DataSource
import dev.vantara.servicebook.data.Garage
import dev.vantara.servicebook.data.Library
import dev.vantara.servicebook.data.Net
import dev.vantara.servicebook.data.Packs
import dev.vantara.servicebook.data.Reminders
import dev.vantara.servicebook.data.ServiceLog
import dev.vantara.servicebook.data.Updater
import dev.vantara.servicebook.vin.VinDecoder

/** App-wide singletons. Small app, so no DI framework. */
class ServiceBookApp : Application() {
    val net by lazy { Net(this) }
    val packs by lazy { Packs(this) }
    val catalog by lazy { Catalog(this) }
    val data by lazy { DataSource(net, packs) }
    val library by lazy { Library(data, catalog) }
    val garage by lazy { Garage(this) }
    val vin by lazy { VinDecoder(this) }
    val updater by lazy { Updater(this, net) }
    val services by lazy { ServiceLog(this) }
    val bookmarks by lazy { Bookmarks(this) }
    val backup by lazy { Backup(this, garage, services, bookmarks) }
    val recent by lazy { dev.vantara.servicebook.data.Recent(this) }
    val wmStore by lazy { dev.vantara.servicebook.data.WmStore(this) }
    val workshop by lazy {
        dev.vantara.servicebook.data.WorkshopSite(net, wmStore,
            "ServiceBook/${BuildConfig.VERSION_NAME} (Android; +https://github.com/wardy-uk1/Citroen-ServiceBook)")
    }
    val wmDownloads by lazy { dev.vantara.servicebook.data.WmDownloads(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        Reminders.schedule(this)
        fixScannedVins()
    }

    /**
     * Earlier versions could save a camera-misread VIN (e.g. a Z for a 2 in the serial
     * number, which is always digits). Correct those once, moving their service history too.
     */
    private fun fixScannedVins() {
        try {
            garage.cars.value.forEach { car ->
                if (!car.vin.startsWith("VF7") && !car.vin.startsWith("VR7")) return@forEach
                val fixed = dev.vantara.servicebook.vin.VinAnalyzer.serialDigits(car.vin)
                if (fixed == car.vin || garage.cars.value.any { it.vin == fixed } || vin.decode(fixed).error != null) return@forEach
                services.changeVin(car.vin, fixed)
                garage.changeVin(car.vin, fixed)
            }
        } catch (_: Exception) { /* never block start-up over this */ }
    }

    companion object {
        lateinit var instance: ServiceBookApp
            private set
    }
}

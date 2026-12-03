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

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        Reminders.schedule(this)
    }

    companion object {
        lateinit var instance: ServiceBookApp
            private set
    }
}

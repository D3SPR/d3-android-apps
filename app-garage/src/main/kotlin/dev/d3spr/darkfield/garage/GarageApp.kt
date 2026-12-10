package dev.d3spr.darkfield.garage

import android.app.Application
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.link.Live
import dev.d3spr.darkfield.garage.link.Pairing
import dev.d3spr.darkfield.garage.notify.DueWorker
import dev.d3spr.darkfield.garage.notify.Notices

class GarageApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Garage.init(this)
        Live.init(this)
        Notices.channels(this)
        DueWorker.schedule(this)
        // Cheap and idempotent: presence watching survives reboots, but not a cleared app or a restore.
        Pairing.observeAll(this, Garage.value.liveCars)
    }
}

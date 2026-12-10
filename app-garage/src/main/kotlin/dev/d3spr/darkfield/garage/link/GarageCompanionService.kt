package dev.d3spr.darkfield.garage.link

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import androidx.annotation.RequiresApi
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Garage
import dev.d3spr.darkfield.garage.notify.Notices

/**
 * The system binds this while an associated dongle (or the head unit
 * standing in for it) is near or connected, which keeps the process alive
 * for the drive. Each callback just tells [Live] which car is here.
 */
class GarageCompanionService : CompanionDeviceService() {
    override fun onCreate() {
        super.onCreate()
        Garage.init(this)
        Live.init(this)
        Notices.channels(this)
    }

    private fun byAssociation(id: Int): Car? =
        Garage.value.liveCars.firstOrNull { it.associationId == id || it.triggerAssociationId == id }

    private fun byAddress(address: String?): Car? = address?.let { Garage.carByDongle(it) }

    // The system calls each of these only on the API levels that have it.
    @RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val car = byAssociation(event.associationId) ?: return
        when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED, DevicePresenceEvent.EVENT_BT_CONNECTED -> Live.appeared(car)
            DevicePresenceEvent.EVENT_BLE_DISAPPEARED, DevicePresenceEvent.EVENT_BT_DISCONNECTED -> Live.disappeared(car)
        }
    }

    @RequiresApi(33)
    @Deprecated("API 33–35; 36+ uses onDevicePresenceEvent")
    override fun onDeviceAppeared(info: AssociationInfo) {
        (byAssociation(info.id) ?: byAddress(info.deviceMacAddress?.toString()))?.let(Live::appeared)
    }

    @RequiresApi(33)
    @Deprecated("API 33–35; 36+ uses onDevicePresenceEvent")
    override fun onDeviceDisappeared(info: AssociationInfo) {
        (byAssociation(info.id) ?: byAddress(info.deviceMacAddress?.toString()))?.let(Live::disappeared)
    }

    @Deprecated("API 31–32")
    override fun onDeviceAppeared(address: String) {
        byAddress(address)?.let(Live::appeared)
    }

    @Deprecated("API 31–32")
    override fun onDeviceDisappeared(address: String) {
        byAddress(address)?.let(Live::disappeared)
    }
}

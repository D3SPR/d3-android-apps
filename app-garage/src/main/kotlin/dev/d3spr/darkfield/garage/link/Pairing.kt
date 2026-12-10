package dev.d3spr.darkfield.garage.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.d3spr.darkfield.garage.data.Car
import dev.d3spr.darkfield.garage.data.Transport
import java.util.regex.Pattern

/** What came back from the system's pick-a-device sheet. */
data class Picked(val address: String, val name: String?, val associationId: Int?, val transport: Transport)

/**
 * Pairing goes through CompanionDeviceManager: one system sheet, no
 * location or scan permission, and the system then tells
 * [GarageCompanionService] when the device comes and goes, so the app
 * needs no background service of its own.
 */
@SuppressLint("MissingPermission")
object Pairing {
    /** What the clones call themselves. "Show every device" drops this. */
    private val OBD_NAMES = Pattern.compile(
        "(?i).*(obd|elm|v-?link|vgate|icar|veepeak|konnwei|viecar|kvaey|carista|obdlink|obdii|obd2).*"
    )

    private fun cdm(context: Context) = context.getSystemService(CompanionDeviceManager::class.java)

    /**
     * [trigger]: pick the car's head unit (or anything that connects when the
     * car starts) instead of the dongle; [everything] turns off the name filter.
     */
    fun request(trigger: Boolean, everything: Boolean): AssociationRequest {
        val pattern = if (trigger || everything) null else OBD_NAMES
        val le = BluetoothLeDeviceFilter.Builder().apply { pattern?.let { setNamePattern(it) } }.build()
        val classic = BluetoothDeviceFilter.Builder().apply { pattern?.let { setNamePattern(it) } }.build()
        return AssociationRequest.Builder()
            .apply { if (!trigger) addDeviceFilter(le) }
            .addDeviceFilter(classic)
            .setSingleDevice(false)
            .build()
    }

    /** Opens the system sheet. [launch] starts the IntentSender for a result; [failed] gets a plain reason. */
    fun start(context: Context, request: AssociationRequest, launch: (IntentSender) -> Unit, failed: (String) -> Unit) {
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(sender: IntentSender) = launch(sender)

            @Deprecated("API 31–32")
            override fun onDeviceFound(sender: IntentSender) = launch(sender)

            override fun onFailure(error: CharSequence?) = failed(error?.toString() ?: "pairing was cancelled")
        }
        if (Build.VERSION.SDK_INT >= 33) cdm(context).associate(request, context.mainExecutor, callback)
        else @Suppress("DEPRECATION") cdm(context).associate(request, callback, Handler(Looper.getMainLooper()))
    }

    /** Reads the sheet's result. */
    fun parse(data: Intent?): Picked? {
        data ?: return null
        if (Build.VERSION.SDK_INT >= 33) {
            val info = data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
            if (info != null) {
                val address = info.deviceMacAddress?.toString()?.uppercase() ?: return null
                val transport = if (Build.VERSION.SDK_INT >= 34) {
                    info.associatedDevice?.let { transportOf(it.bluetoothDevice ?: it.bleDevice?.device, isLe = it.bleDevice != null) } ?: Transport.AUTO
                } else Transport.AUTO
                return Picked(address, info.displayName?.toString(), info.id, transport)
            }
        }
        @Suppress("DEPRECATION")
        return when (val d = data.getParcelableExtra<android.os.Parcelable>(CompanionDeviceManager.EXTRA_DEVICE)) {
            is BluetoothDevice -> Picked(d.address, d.name, null, transportOf(d, false))
            is ScanResult -> Picked(d.device.address, d.scanRecord?.deviceName ?: d.device.name, null, Transport.BLE)
            else -> null
        }
    }

    private fun transportOf(device: BluetoothDevice?, isLe: Boolean): Transport = when {
        isLe -> Transport.BLE
        device == null -> Transport.AUTO
        device.type == BluetoothDevice.DEVICE_TYPE_LE -> Transport.BLE
        device.type == BluetoothDevice.DEVICE_TYPE_CLASSIC -> Transport.CLASSIC
        else -> Transport.AUTO
    }

    /** Ask the system to wake [GarageCompanionService] when this device is near (BLE) or connects (Classic). */
    fun observe(context: Context, address: String, associationId: Int?) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 36 && associationId != null) {
                cdm(context).startObservingDevicePresence(
                    ObservingDevicePresenceRequest.Builder().setAssociationId(associationId).build()
                )
            } else {
                @Suppress("DEPRECATION") cdm(context).startObservingDevicePresence(address)
            }
        }
    }

    fun forget(context: Context, address: String?, associationId: Int?) {
        val m = cdm(context)
        runCatching {
            if (Build.VERSION.SDK_INT >= 36 && associationId != null) {
                m.stopObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(associationId).build())
            } else if (address != null) {
                @Suppress("DEPRECATION") m.stopObservingDevicePresence(address)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33 && associationId != null) m.disassociate(associationId)
            else if (address != null) @Suppress("DEPRECATION") m.disassociate(address)
        }
    }

    /** Re-arm presence for every car; cheap, and covers app updates and restored data. */
    fun observeAll(context: Context, cars: List<Car>) {
        for (car in cars) {
            car.dongleAddress?.let { observe(context, it, car.associationId) }
            car.triggerAddress?.let { observe(context, it, car.triggerAssociationId) }
        }
    }

    /** Association ids this app still holds, to spot ones the user removed in system settings. */
    fun associations(context: Context): List<Int> =
        if (Build.VERSION.SDK_INT >= 33) cdm(context).myAssociations.map { it.id } else emptyList()
}

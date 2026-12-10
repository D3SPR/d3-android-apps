package dev.d3spr.darkfield.garage.link

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import dev.d3spr.darkfield.garage.data.Transport
import dev.d3spr.darkfield.garage.obd.ElmException
import dev.d3spr.darkfield.garage.obd.Port

/** A port to the dongle, and how it was reached. */
class Opened(val port: Port, val transport: Transport, val detail: String)

/**
 * Picks BLE or Classic for a dongle. The device type answers it when
 * Android knows; for "dual" or unknown dongles, the transport that worked
 * last time goes first, else Classic (most ELM327 clones), then BLE.
 */
object Connector {
    fun canConnect(context: Context) =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun open(context: Context, address: String, remembered: Transport, step: (String) -> Unit): Opened {
        if (!canConnect(context)) throw ElmException("needs the nearby devices permission")
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw ElmException("this phone has no Bluetooth")
        if (!adapter.isEnabled) throw ElmException("Bluetooth is off")
        val device = adapter.getRemoteDevice(address.uppercase())

        val order = when (device.type) {
            BluetoothDevice.DEVICE_TYPE_LE -> listOf(Transport.BLE)
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> listOf(Transport.CLASSIC)
            else -> when (remembered) {
                Transport.BLE -> listOf(Transport.BLE, Transport.CLASSIC)
                else -> listOf(Transport.CLASSIC, Transport.BLE)
            }
        }

        val failures = ArrayList<String>()
        for (t in order) {
            try {
                return when (t) {
                    Transport.BLE -> {
                        step("connecting over BLE")
                        val link = BleLink.connect(context, device)
                        Opened(link, Transport.BLE, link.profile?.name ?: "BLE")
                    }
                    else -> {
                        step("connecting over Bluetooth")
                        Opened(ClassicLink.connect(device), Transport.CLASSIC, "SPP")
                    }
                }
            } catch (e: ElmException) {
                failures += e.message.orEmpty()
            }
        }
        throw ElmException(failures.joinToString(" · ").ifEmpty { "couldn't reach the dongle" })
    }
}

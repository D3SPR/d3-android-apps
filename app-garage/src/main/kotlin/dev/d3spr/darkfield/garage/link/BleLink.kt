package dev.d3spr.darkfield.garage.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import dev.d3spr.darkfield.garage.obd.ElmException
import dev.d3spr.darkfield.garage.obd.Port
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * An ELM327 over Bluetooth LE. The cheap dongles expose a "serial" service
 * with a notify characteristic (replies) and a write one (commands); which
 * service depends on the clone, so try the known ones and then anything that
 * looks right.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT is checked before any link opens.
class BleLink private constructor(private val context: Context, private val device: BluetoothDevice) : Port {

    /** A notify + write pair inside one service. */
    data class Profile(val name: String, val service: UUID, val notify: UUID, val write: UUID)

    private var gatt: BluetoothGatt? = null
    private var notifyCh: BluetoothGattCharacteristic? = null
    private var writeCh: BluetoothGattCharacteristic? = null
    private var writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    private var mtu = 23
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private val writeLock = Mutex()

    private var connected = CompletableDeferred<Unit>()
    private var discovered = CompletableDeferred<Unit>()
    private var mtuDone = CompletableDeferred<Int>()
    private var descDone = CompletableDeferred<Int>()
    private var writeDone = CompletableDeferred<Int>()
    @Volatile private var closed = false

    var profile: Profile? = null
        private set

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val e = ElmException("dongle dropped the BLE link (status $status)")
                listOf(connected, discovered, mtuDone, descDone, writeDone).forEach { it.completeExceptionally(e) }
                incoming.close(e)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) discovered.complete(Unit)
            else discovered.completeExceptionally(ElmException("service discovery failed ($status)"))
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            mtuDone.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            descDone.complete(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeDone.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value.copyOf())
        }

        @Deprecated("Below API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") c.value?.let { incoming.trySend(it.copyOf()) }
        }
    }

    private suspend fun open() {
        @Suppress("DEPRECATION") // the replacement is API 37+; this one works everywhere we run
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw ElmException("couldn't start a BLE connection")
        withTimeout(15_000) { connected.await() }
        val g = gatt!!
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        if (!g.discoverServices()) throw ElmException("service discovery wouldn't start")
        withTimeout(10_000) { discovered.await() }

        val (p, n, w) = pick(g) ?: throw ElmException("no serial service on this dongle · is it a Classic one?")
        profile = p
        notifyCh = n
        writeCh = w
        writeType = if (w.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE

        if (g.requestMtu(185)) mtu = runCatching { withTimeout(3_000) { mtuDone.await() } }.getOrDefault(23)

        g.setCharacteristicNotification(n, true)
        val cccd = n.getDescriptor(CCCD)
        if (cccd != null) {
            val on = if (n.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            descDone = CompletableDeferred()
            val started = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, on) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") run { cccd.value = on; g.writeDescriptor(cccd) }
            if (started) withTimeout(3_000) { descDone.await() }
        }
    }

    private fun pick(g: BluetoothGatt): Triple<Profile, BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        for (p in KNOWN) {
            val s = g.getService(p.service) ?: continue
            val n = s.getCharacteristic(p.notify) ?: continue
            val w = s.getCharacteristic(p.write) ?: continue
            return Triple(p, n, w)
        }
        // Unknown clone: the first non-standard service with something to listen to and something to write.
        for (s in g.services) {
            if (s.uuid in STANDARD) continue
            val n = s.characteristics.firstOrNull { it.properties and (NOTIFY or INDICATE) != 0 } ?: continue
            val w = s.characteristics.firstOrNull { it.properties and (WRITE or WRITE_NR) != 0 } ?: continue
            return Triple(Profile("unknown ${short(s.uuid)}", s.uuid, n.uuid, w.uuid), n, w)
        }
        return null
    }

    override suspend fun write(data: ByteArray) = writeLock.withLock {
        val g = gatt ?: throw ElmException("not connected")
        val ch = writeCh ?: throw ElmException("not connected")
        val chunk = (mtu - 3).coerceAtLeast(20)
        var i = 0
        while (i < data.size) {
            val part = data.copyOfRange(i, minOf(data.size, i + chunk))
            writeDone = CompletableDeferred()
            val ok = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(ch, part, writeType) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") run { ch.writeType = writeType; ch.value = part; g.writeCharacteristic(ch) }
            if (!ok) throw ElmException("BLE write refused")
            withTimeout(3_000) { writeDone.await() }
            i += part.size
        }
    }

    override suspend fun read(): ByteArray = try {
        incoming.receive()
    } catch (e: Exception) {
        throw (e as? ElmException) ?: ElmException("BLE link closed")
    }

    override fun close() {
        if (closed) return
        closed = true
        incoming.close()
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
    }

    companion object {
        private val CCCD: UUID = uuid16(0x2902)
        private const val NOTIFY = BluetoothGattCharacteristic.PROPERTY_NOTIFY
        private const val INDICATE = BluetoothGattCharacteristic.PROPERTY_INDICATE
        private const val WRITE = BluetoothGattCharacteristic.PROPERTY_WRITE
        private const val WRITE_NR = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE

        fun uuid16(n: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(n))
        private fun short(u: UUID) = u.toString().substring(4, 8).uppercase()

        /** Generic access, generic attribute, device info, battery: never the serial pipe. */
        private val STANDARD = setOf(uuid16(0x1800), uuid16(0x1801), uuid16(0x180A), uuid16(0x180F))

        val KNOWN = listOf(
            Profile("FFF0 · OBDLink CX and clones", uuid16(0xFFF0), uuid16(0xFFF1), uuid16(0xFFF2)),
            Profile("FFE0 · HM-10 style", uuid16(0xFFE0), uuid16(0xFFE1), uuid16(0xFFE1)),
            Profile("18F0 · Vgate", uuid16(0x18F0), uuid16(0x2AF0), uuid16(0x2AF1)),
        )

        /** Connect, find the serial pipe, turn on notifications. Throws [ElmException] with a plain reason. */
        suspend fun connect(context: Context, device: BluetoothDevice): BleLink {
            val link = BleLink(context.applicationContext, device)
            try {
                link.open()
            } catch (e: Exception) {
                link.close()
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                throw (e as? ElmException) ?: ElmException(if (e is TimeoutCancellationException) "BLE dongle didn't answer" else "BLE: ${e.message ?: e::class.simpleName}")
            }
            return link
        }
    }
}

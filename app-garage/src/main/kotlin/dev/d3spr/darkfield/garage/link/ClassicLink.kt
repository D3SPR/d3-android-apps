package dev.d3spr.darkfield.garage.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import dev.d3spr.darkfield.garage.obd.ElmException
import dev.d3spr.darkfield.garage.obd.Port
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * An ELM327 over Bluetooth Classic (SPP/RFCOMM). The socket's input stream
 * blocks, so a reader coroutine pumps it into a channel and [read] stays
 * cancellable for the ELM's timeouts.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT is checked before any link opens.
class ClassicLink private constructor(private val socket: BluetoothSocket) : Port {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private val output = socket.outputStream

    init {
        scope.launch {
            val buf = ByteArray(512)
            val input = socket.inputStream
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) incoming.send(buf.copyOf(n))
                }
                incoming.close(ElmException("dongle closed the connection"))
            } catch (e: IOException) {
                incoming.close(ElmException("Bluetooth link lost"))
            }
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        try {
            output.write(data)
            output.flush()
        } catch (e: IOException) {
            throw ElmException("Bluetooth write failed")
        }
    }

    override suspend fun read(): ByteArray = try {
        incoming.receive()
    } catch (e: Exception) {
        throw (e as? ElmException) ?: ElmException("Bluetooth link closed")
    }

    override fun close() {
        runCatching { socket.close() }
        scope.cancel()
        incoming.close()
    }

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        /** Secure RFCOMM first; most clones pair with PIN 1234 and some only take an insecure socket. */
        suspend fun connect(device: BluetoothDevice): ClassicLink = withContext(Dispatchers.IO) {
            var last: Exception? = null
            for (secure in listOf(true, false)) {
                val socket = try {
                    if (secure) device.createRfcommSocketToServiceRecord(SPP) else device.createInsecureRfcommSocketToServiceRecord(SPP)
                } catch (e: IOException) {
                    last = e; continue
                }
                try {
                    runInterruptible { socket.connect() }
                    return@withContext ClassicLink(socket)
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    last = e
                }
            }
            throw ElmException("couldn't open the Bluetooth serial link (${last?.message ?: "refused"})")
        }
    }
}

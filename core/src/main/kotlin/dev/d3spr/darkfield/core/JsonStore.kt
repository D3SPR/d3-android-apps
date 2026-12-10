package dev.d3spr.darkfield.core

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * A small piece of app state kept as one JSON file, written atomically (a
 * crash mid-write leaves the old file) and exposed as a [StateFlow]. Meant
 * for settings and short lists, not libraries of user data.
 *
 * Keep one instance per file per process; updates are serialised on it.
 */
class JsonStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val default: () -> T,
) {
    private val atomic = AtomicFile(file)
    private val lock = Any()
    private val _state = MutableStateFlow(read())
    val state: StateFlow<T> = _state.asStateFlow()
    val value: T get() = _state.value

    /** Apply [transform] to the current value, save it, and return the result. Safe from any thread. */
    fun update(transform: (T) -> T): T = synchronized(lock) {
        val next = transform(_state.value)
        if (next != _state.value) {
            write(next)
            _state.value = next
        }
        next
    }

    private fun read(): T = try {
        if (!file.exists()) default() else StoreJson.decodeFromString(serializer, atomic.readFully().decodeToString())
    } catch (e: Exception) {
        Log.w(TAG, "unreadable ${file.name}, starting fresh", e)
        default()
    }

    private fun write(value: T) {
        file.parentFile?.mkdirs()
        val out = atomic.startWrite()
        try {
            out.write(StoreJson.encodeToString(serializer, value).encodeToByteArray())
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    private companion object {
        const val TAG = "JsonStore"
    }
}

/** Lenient enough that adding a field to a stored class never loses data. */
val StoreJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

/**
 * A file in device-protected storage, readable before the first unlock after
 * a reboot. Use it for state that has to work then, like alarms.
 */
fun Context.deviceProtectedFile(name: String): File =
    File(createDeviceProtectedStorageContext().filesDir, name)

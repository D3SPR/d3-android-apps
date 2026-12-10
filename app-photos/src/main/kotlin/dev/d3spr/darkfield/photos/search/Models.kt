package dev.d3spr.darkfield.photos.search

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/** The search assets that FetchSearchAssets bundles under assets/search/. */
object Models {
    val env: OrtEnvironment by lazy {
        // Belt and braces: the manifest already removes its network access and initializer.
        OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
    }

    /** Assets are stored uncompressed, so they map straight out of the APK without a copy. */
    fun map(context: Context, name: String): MappedByteBuffer =
        context.assets.openFd("search/$name").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
        }

    fun text(context: Context, name: String): String =
        context.assets.open("search/$name").bufferedReader().use { it.readText() }

    /**
     * A session for one model. [threads] stays low: indexing runs while
     * charging and shouldn't cook the phone, and a query is one small run.
     */
    fun session(context: Context, name: String, threads: Int): OrtSession {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return env.createSession(map(context, name), opts)
    }
}

/** Runs [session] on a single float input and returns the first output's raw floats. */
internal fun OrtSession.floats(input: String, data: FloatArray, shape: LongArray): Pair<FloatArray, LongArray> {
    val buf = ByteBuffer.allocateDirect(data.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer().put(data).rewind()
    OnnxTensor.createTensor(Models.env, buf as java.nio.FloatBuffer, shape).use { t ->
        run(mapOf(input to t)).use { r ->
            val out = r[0] as OnnxTensor
            val fb = out.floatBuffer
            return FloatArray(fb.remaining()).also { fb.get(it) } to out.info.shape
        }
    }
}

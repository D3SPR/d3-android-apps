package dev.d3spr.darkfield.files.remote

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.Names
import dev.d3spr.darkfield.files.data.Remote
import dev.d3spr.darkfield.files.data.Trasher
import dev.d3spr.darkfield.files.data.Vfs
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * caspian or mackenzie over SFTP, with Jack's password. Host keys are
 * trusted the first time and pinned after (`accept-new`), kept in the app's
 * own known_hosts.
 *
 * One channel serves listing and renames; each file stream gets its own
 * channel so a copy can read and write at once.
 */
class SftpFs(private val remote: Remote, private val password: String, knownHosts: File) : Vfs {
    override val id = remote.fsId
    override val rootLabel = remote.label

    private val jsch = JSch().apply {
        if (!knownHosts.exists()) { knownHosts.parentFile?.mkdirs(); knownHosts.createNewFile() }
        setKnownHosts(knownHosts.absolutePath)
    }
    private var session: Session? = null
    private var meta: ChannelSftp? = null
    private val lock = Any()

    override val root: String
    init {
        root = remote.path.ifEmpty { channel { it.home } }
    }

    private fun session(): Session = synchronized(lock) {
        session?.takeIf { it.isConnected }?.let { return it }
        val s = jsch.getSession(remote.user, remote.host, remote.port)
        s.setPassword(password)
        s.setConfig("StrictHostKeyChecking", "accept-new")
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.setServerAliveInterval(15_000)
        s.connect(10_000)
        session = s
        meta = null
        s
    }

    private fun <T> channel(block: (ChannelSftp) -> T): T = synchronized(lock) {
        val ch = meta?.takeIf { it.isConnected } ?: (session().openChannel("sftp") as ChannelSftp).also { it.connect(10_000); meta = it }
        block(ch)
    }

    private fun fresh(): ChannelSftp = (session().openChannel("sftp") as ChannelSftp).also { it.connect(10_000) }

    override fun list(path: String): List<Entry> = channel { ch ->
        @Suppress("UNCHECKED_CAST")
        (ch.ls(path) as java.util.Vector<ChannelSftp.LsEntry>)
            .filter { it.filename != "." && it.filename != ".." }
            .map { e ->
                val a = e.attrs
                Entry(Loc(id, join(path, e.filename)), a.isDir, a.size, a.mTime * 1000L)
            }
    }

    override fun stat(path: String): Entry? = channel { ch ->
        try {
            val a = ch.stat(path)
            Entry(Loc(id, path), a.isDir, a.size, a.mTime * 1000L)
        } catch (e: SftpException) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
        }
    }

    override fun openRead(path: String): InputStream {
        val ch = fresh()
        return object : FilterInputStream(ch.get(path)) {
            override fun close() { try { super.close() } finally { ch.disconnect() } }
        }
    }

    override fun openWrite(path: String): OutputStream {
        val ch = fresh()
        return object : FilterOutputStream(ch.put(path, ChannelSftp.OVERWRITE)) {
            override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len) }
            override fun close() { try { super.close() } finally { ch.disconnect() } }
        }
    }

    override fun mkdirs(path: String) = channel { ch ->
        var acc = ""
        for (seg in path.split('/').filter { it.isNotEmpty() }) {
            acc += "/$seg"
            try { ch.stat(acc) } catch (_: SftpException) { ch.mkdir(acc) }
        }
    }

    override fun rename(from: String, to: String): Boolean = channel { ch ->
        try { ch.rename(from, to); true } catch (_: SftpException) { false }
    }

    override fun setModified(path: String, millis: Long) = channel { ch ->
        runCatching { ch.setMtime(path, (millis / 1000).toInt()) }
        Unit
    }

    fun close() = synchronized(lock) {
        meta?.disconnect(); session?.disconnect()
        meta = null; session = null
    }

    /** caspian's own trash: the freedesktop spec, so Nautilus/`gio trash --list` see it too. */
    override val trasher = object : Trasher {
        private fun trashDir(): String = channel { it.home } + "/.local/share/Trash"

        override fun trash(path: String, isDir: Boolean): String {
            val t = trashDir()
            mkdirs("$t/files"); mkdirs("$t/info")
            val base = path.trimEnd('/').substringAfterLast('/')
            val name = Names.freeName(base) { stat("$t/files/$it") != null || stat("$t/info/$it.trashinfo") != null }
            val info = "[Trash Info]\nPath=${encode(path)}\nDeletionDate=${LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).substringBefore('.')}\n"
            openWrite("$t/info/$name.trashinfo").use { it.write(info.encodeToByteArray()) }
            check(rename(path, "$t/files/$name")) { "couldn't move $base to caspian's trash (another disk?)" }
            return name
        }

        override fun restore(token: String): String {
            val t = trashDir()
            val info = openRead("$t/info/$token.trashinfo").use { it.readBytes().decodeToString() }
            val original = URLDecoder.decode(info.lineSequence().first { it.startsWith("Path=") }.removePrefix("Path="), "UTF-8")
            val parent = original.substringBeforeLast('/')
            val dest = parent + "/" + Names.freeName(original.substringAfterLast('/')) { stat("$parent/$it") != null }
            mkdirs(parent)
            check(rename("$t/files/$token", dest)) { "couldn't restore $original" }
            channel { runCatching { it.rm("$t/info/$token.trashinfo") } }
            return dest
        }
    }

    private fun encode(path: String) = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun join(dir: String, name: String) = if (dir.endsWith('/')) dir + name else "$dir/$name"
}

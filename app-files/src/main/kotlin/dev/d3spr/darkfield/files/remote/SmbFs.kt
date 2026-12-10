package dev.d3spr.darkfield.files.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msdtyp.FileTime
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileBasicInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import dev.d3spr.darkfield.core.StoreJson
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.LocalTrasher
import dev.d3spr.darkfield.files.data.Names
import dev.d3spr.darkfield.files.data.Remote
import dev.d3spr.darkfield.files.data.Trasher
import dev.d3spr.darkfield.files.data.Vfs
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * A Samba share on caspian or mackenzie. Paths here are `/dir/file` inside
 * the share; smbj wants `dir\file`. Trash is a `.Trash-darkfield` folder at the
 * share root, since SMB has no trash of its own.
 */
class SmbFs(private val remote: Remote, password: String) : Vfs {
    override val id = remote.fsId
    override val rootLabel = remote.label
    override val root = "/"

    private val client = SMBClient(SmbConfig.builder().withTimeout(30, TimeUnit.SECONDS).build())
    private val connection: Connection = client.connect(remote.host, remote.port)
    private val session: Session = connection.authenticate(AuthenticationContext(remote.user, password.toCharArray(), ""))
    private val share = session.connectShare(remote.share) as DiskShare

    private fun smb(path: String) = path.trim('/').replace('/', '\\')

    override fun list(path: String): List<Entry> = share.list(smb(path))
        .filter { it.fileName != "." && it.fileName != ".." }
        .map { i ->
            val dir = i.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
            Entry(Loc(id, join(path, i.fileName)), dir, i.endOfFile, i.lastWriteTime.toEpochMillis())
        }

    override fun stat(path: String): Entry? {
        val p = smb(path)
        if (p.isEmpty()) return Entry(Loc(id, "/"), true, 0, 0)
        return runCatching {
            val info = share.getFileInformation(p)
            Entry(Loc(id, path), info.standardInformation.isDirectory, info.standardInformation.endOfFile, info.basicInformation.lastWriteTime.toEpochMillis())
        }.getOrNull()
    }

    override fun openRead(path: String): InputStream {
        val f = share.openFile(smb(path), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        return object : FilterInputStream(f.inputStream) {
            override fun close() { try { super.close() } finally { f.close() } }
        }
    }

    override fun openWrite(path: String): OutputStream {
        val f = share.openFile(smb(path), EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null)
        return object : FilterOutputStream(f.outputStream) {
            override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len) }
            override fun close() { try { super.close() } finally { f.close() } }
        }
    }

    override fun mkdirs(path: String) {
        var acc = ""
        for (seg in path.trim('/').split('/').filter { it.isNotEmpty() }) {
            acc = if (acc.isEmpty()) seg else "$acc\\$seg"
            if (!share.folderExists(acc)) share.mkdir(acc)
        }
    }

    override fun rename(from: String, to: String): Boolean = runCatching {
        val dir = stat(from)?.isDir == true
        val entry = if (dir) share.openDirectory(smb(from), EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        else share.openFile(smb(from), EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        entry.use { it.rename(smb(to), false) }
        true
    }.getOrDefault(false)

    override fun setModified(path: String, millis: Long) {
        runCatching {
            share.openFile(smb(path), EnumSet.of(AccessMask.FILE_WRITE_ATTRIBUTES), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, EnumSet.noneOf(SMB2CreateOptions::class.java)).use { f ->
                val b = f.getFileInformation(FileBasicInformation::class.java)
                f.setFileInformation(FileBasicInformation(b.creationTime, b.lastAccessTime, FileTime.ofEpochMillis(millis), b.changeTime, b.fileAttributes))
            }
        }
    }

    fun close() { runCatching { session.close() }; runCatching { connection.close() }; client.close() }

    override val trasher = object : Trasher {
        private val dir = "/${LocalTrasher.DIR}"

        override fun trash(path: String, isDir: Boolean): String {
            mkdirs("$dir/files"); mkdirs("$dir/info")
            val base = path.trimEnd('/').substringAfterLast('/')
            val key = Names.freeName(base) { stat("$dir/files/$it") != null }
            openWrite("$dir/info/$key.json").use {
                it.write(StoreJson.encodeToString(LocalTrasher.Info.serializer(), LocalTrasher.Info(path, System.currentTimeMillis())).encodeToByteArray())
            }
            check(rename(path, "$dir/files/$key")) { "couldn't move $base to the share's trash" }
            return key
        }

        override fun restore(token: String): String {
            val info = openRead("$dir/info/$token.json").use { StoreJson.decodeFromString(LocalTrasher.Info.serializer(), it.readBytes().decodeToString()) }
            val parent = info.original.substringBeforeLast('/').ifEmpty { "/" }
            val dest = join(parent, Names.freeName(info.original.substringAfterLast('/')) { stat(join(parent, it)) != null })
            check(rename("$dir/files/$token", dest)) { "couldn't restore ${info.original}" }
            runCatching { share.rm(smb("$dir/info/$token.json")) }
            return dest
        }
    }

    private fun join(dir: String, name: String) = if (dir.endsWith('/')) dir + name else "$dir/$name"
}

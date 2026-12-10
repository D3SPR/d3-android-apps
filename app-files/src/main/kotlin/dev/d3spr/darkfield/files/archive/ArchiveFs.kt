package dev.d3spr.darkfield.files.archive

import com.github.junrar.Archive as RarArchive
import dev.d3spr.darkfield.files.data.Entry
import dev.d3spr.darkfield.files.data.Loc
import dev.d3spr.darkfield.files.data.ReadOnlyException
import dev.d3spr.darkfield.files.data.Trasher
import dev.d3spr.darkfield.files.data.Vfs
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread

/** The archive formats Files understands, by how they're read. */
enum class Format(val writable: Boolean) {
    ZIP(true), SEVEN_Z(true), TAR(true), TAR_GZ(true), TAR_XZ(true), TAR_ZST(true), TAR_BZ2(false),
    GZ(false), XZ(false), ZST(false), BZ2(false),
    /** Extract only: the unRAR licence allows reading, not writing. */
    RAR(false);

    companion object {
        fun of(name: String): Format? {
            val n = name.lowercase()
            return when {
                n.endsWith(".zip") || n.endsWith(".jar") || n.endsWith(".apk") -> ZIP
                n.endsWith(".7z") -> SEVEN_Z
                n.endsWith(".tar") -> TAR
                n.endsWith(".tar.gz") || n.endsWith(".tgz") -> TAR_GZ
                n.endsWith(".tar.xz") || n.endsWith(".txz") -> TAR_XZ
                n.endsWith(".tar.zst") || n.endsWith(".tzst") -> TAR_ZST
                n.endsWith(".tar.bz2") || n.endsWith(".tbz2") -> TAR_BZ2
                n.endsWith(".gz") -> GZ
                n.endsWith(".xz") -> XZ
                n.endsWith(".zst") -> ZST
                n.endsWith(".bz2") -> BZ2
                n.endsWith(".rar") -> RAR
                else -> null
            }
        }

        /** "photos.tar.zst" → "photos". */
        fun stem(name: String): String {
            val n = name.lowercase()
            val cut = listOf(".tar.gz", ".tar.xz", ".tar.zst", ".tar.bz2", ".tgz", ".txz", ".tzst", ".tbz2", ".zip", ".7z", ".tar", ".gz", ".xz", ".zst", ".bz2", ".rar", ".jar")
                .firstOrNull { n.endsWith(it) } ?: return name.substringBeforeLast('.')
            return name.dropLast(cut.length)
        }
    }
}

/**
 * An archive opened like a folder. Read-only: copy things out of it with
 * the usual copy/paste, which is how single files get extracted.
 *
 * Zip and 7z read entries directly; tar flavours and RAR are streams, so
 * reading one file means scanning to it (fine for the sizes on a phone).
 * Every entry name goes through [safeName], so `../../evil` can't climb out
 * when extracting.
 */
class ArchiveFs(private val file: File, val format: Format) : Vfs {
    override val id = "archive:${file.absolutePath}"
    override val rootLabel = file.name
    override val root = "/"
    override val readOnly = true

    private class Node(val path: String, val isDir: Boolean, val size: Long, val modified: Long)

    private val nodes: Map<String, Node>
    private val children: Map<String, List<String>>

    init {
        val raw = mutableListOf<Node>()
        forEachHeader { name, dir, size, mtime -> raw += Node("/" + name, dir, size, mtime) }
        val all = LinkedHashMap<String, Node>()
        all["/"] = Node("/", true, 0, file.lastModified())
        for (n in raw) {
            // Make the folders an archive implies but doesn't list.
            var parent = n.path.substringBeforeLast('/', "")
            while (parent.isNotEmpty() && parent !in all) {
                all[parent] = Node(parent, true, 0, n.modified)
                parent = parent.substringBeforeLast('/', "")
            }
            all[n.path] = n
        }
        nodes = all
        children = all.keys.filter { it != "/" }.groupBy { it.substringBeforeLast('/', "").ifEmpty { "/" } }
    }

    override fun list(path: String): List<Entry> =
        children[norm(path)].orEmpty().mapNotNull { nodes[it] }.map { entry(it) }

    override fun stat(path: String): Entry? = nodes[norm(path)]?.let { entry(it) }

    private fun entry(n: Node) = Entry(
        Loc(id, n.path), n.isDir, n.size, n.modified,
        children = if (n.isDir) children[n.path]?.size ?: 0 else -1,
    )

    private fun norm(path: String) = if (path == "/" || path.isEmpty()) "/" else "/" + path.trim('/')

    override fun openRead(path: String): InputStream {
        val want = norm(path).removePrefix("/")
        return when (format) {
            Format.ZIP -> {
                val zip = ZipFile.builder().setFile(file).get()
                val e = zip.getEntry(want) ?: zip.entries.asSequence().firstOrNull { safeName(it.name) == want }
                    ?: run { zip.close(); error("$want isn't in ${file.name}") }
                object : java.io.FilterInputStream(zip.getInputStream(e)) {
                    override fun close() { try { super.close() } finally { zip.close() } }
                }
            }
            Format.SEVEN_Z -> {
                val sz = SevenZFile.builder().setFile(file).get()
                val e = sz.entries.firstOrNull { safeName(it.name) == want } ?: run { sz.close(); error("$want isn't in ${file.name}") }
                object : java.io.FilterInputStream(sz.getInputStream(e)) {
                    override fun close() { try { super.close() } finally { sz.close() } }
                }
            }
            Format.RAR -> pipe { out -> RarArchive(file).use { rar -> rar.fileHeaders.first { safeName(it.fileName.replace('\\', '/')) == want }.let { rar.extractFile(it, out) } } }
            Format.GZ, Format.XZ, Format.ZST, Format.BZ2 -> decompressed(BufferedInputStream(FileInputStream(file)))
            else -> {
                val tar = TarArchiveInputStream(decompressed(BufferedInputStream(FileInputStream(file))))
                while (true) {
                    val e = tar.nextEntry ?: run { tar.close(); error("$want isn't in ${file.name}") }
                    if (safeName(e.name) == want) return tar
                }
                @Suppress("UNREACHABLE_CODE") tar
            }
        }
    }

    /** Walk every entry's header, in archive order. */
    private fun forEachHeader(visit: (name: String, dir: Boolean, size: Long, mtime: Long) -> Unit) {
        when (format) {
            Format.ZIP -> ZipFile.builder().setFile(file).get().use { zip ->
                for (e in zip.entries) safeName(e.name).takeIf { it.isNotEmpty() }?.let { visit(it, e.isDirectory, e.size, e.time) }
            }
            Format.SEVEN_Z -> SevenZFile.builder().setFile(file).get().use { sz ->
                for (e in sz.entries) safeName(e.name).takeIf { it.isNotEmpty() }?.let {
                    visit(it, e.isDirectory, e.size, if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0)
                }
            }
            Format.RAR -> RarArchive(file).use { rar ->
                for (h in rar.fileHeaders) safeName(h.fileName.replace('\\', '/')).takeIf { it.isNotEmpty() }?.let {
                    visit(it, h.isDirectory, h.fullUnpackSize, h.mTime?.time ?: 0)
                }
            }
            Format.GZ, Format.XZ, Format.ZST, Format.BZ2 -> visit(file.name.substringBeforeLast('.'), false, -1, file.lastModified())
            else -> tarStream().use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    safeName(e.name).takeIf { it.isNotEmpty() }?.let { visit(it, e.isDirectory, e.size, e.modTime.time) }
                }
            }
        }
    }

    private fun tarStream(): TarArchiveInputStream = TarArchiveInputStream(decompressed(BufferedInputStream(FileInputStream(file))))

    private fun decompressed(raw: InputStream): InputStream = when (format) {
        Format.TAR_GZ, Format.GZ -> GzipCompressorInputStream(raw, true)
        Format.TAR_XZ, Format.XZ -> XZCompressorInputStream(raw)
        Format.TAR_ZST, Format.ZST -> ZstdCompressorInputStream(raw)
        Format.TAR_BZ2, Format.BZ2 -> BZip2CompressorInputStream(raw)
        else -> raw
    }

    /** Extract everything into [dest], reporting each entry. Sequential, so tar and RAR stream once. */
    fun extractAll(dest: File, onEntry: (String) -> Unit, copy: (InputStream, OutputStream) -> Unit) {
        val base = dest.canonicalFile
        fun target(name: String): File {
            val f = File(base, name).canonicalFile
            check(f.path.startsWith(base.path + File.separator) || f == base) { "unsafe path in archive: $name" }
            return f
        }
        when (format) {
            Format.RAR -> RarArchive(file).use { rar ->
                for (h in rar.fileHeaders) {
                    val name = safeName(h.fileName.replace('\\', '/')).ifEmpty { continue }
                    val f = target(name)
                    if (h.isDirectory) { f.mkdirs(); continue }
                    onEntry(name)
                    f.parentFile?.mkdirs()
                    f.outputStream().use { rar.extractFile(h, it) }
                }
            }
            Format.ZIP, Format.SEVEN_Z -> {
                for ((path, node) in nodes) {
                    if (path == "/") continue
                    val f = target(path.removePrefix("/"))
                    if (node.isDir) { f.mkdirs(); continue }
                    onEntry(path)
                    f.parentFile?.mkdirs()
                    copy(openRead(path), f.outputStream())
                    if (node.modified > 0) f.setLastModified(node.modified)
                }
            }
            Format.GZ, Format.XZ, Format.ZST, Format.BZ2 -> {
                val name = file.name.substringBeforeLast('.')
                onEntry(name)
                copy(decompressed(BufferedInputStream(FileInputStream(file))), target(name).outputStream())
            }
            else -> tarStream().use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    val name = safeName(e.name).ifEmpty { continue }
                    val f = target(name)
                    if (e.isDirectory) { f.mkdirs(); continue }
                    onEntry(name)
                    f.parentFile?.mkdirs()
                    copy(object : java.io.FilterInputStream(tar) { override fun close() {} }, f.outputStream())
                    f.setLastModified(e.modTime.time)
                }
            }
        }
    }

    override fun openWrite(path: String): OutputStream = throw ReadOnlyException(file.name)
    override fun mkdirs(path: String) = throw ReadOnlyException(file.name)
    override fun rename(from: String, to: String) = throw ReadOnlyException(file.name)
    override val trasher = object : Trasher {
        override fun trash(path: String, isDir: Boolean) = throw ReadOnlyException(file.name)
        override fun restore(token: String) = throw ReadOnlyException(file.name)
    }

    companion object {
        /** Archive names as plain relative paths: no leading slash, no `..`, no `.` segments. */
        fun safeName(name: String): String =
            name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")

        /** Run [write] on a thread and hand back what it writes, for libraries that only extract to a stream. */
        private fun pipe(write: (OutputStream) -> Unit): InputStream {
            val input = PipedInputStream(256 * 1024)
            val out = PipedOutputStream(input)
            thread(name = "archive-pipe", isDaemon = true) { out.use { runCatching { write(it) } } }
            return input
        }
    }
}

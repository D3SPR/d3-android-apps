package dev.d3spr.darkfield.files.data

import android.webkit.MimeTypeMap
import java.text.DecimalFormat

/** What a file is, as far as the UI cares: its type tag, and which actions make sense. */
enum class Kind { DIR, IMAGE, VIDEO, AUDIO, PDF, ARCHIVE, DOC, TEXT, APK, OTHER }

object Kinds {
    private val image = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng", "tif", "tiff", "svg", "ico", "jxl")
    private val video = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr")
    private val doc = setOf("doc", "docx", "odt", "rtf", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "epub", "csv")
    private val text = setOf("txt", "md", "sh", "kt", "kts", "java", "py", "js", "ts", "json", "toml", "yaml", "yml", "xml", "html", "css", "qml", "kdl", "conf", "ini", "log", "c", "h", "cpp", "rs", "go", "lua", "fish", "zsh", "gitignore")
    val archive = setOf("zip", "7z", "tar", "gz", "tgz", "xz", "txz", "zst", "tzst", "bz2", "tbz2", "rar", "jar")

    fun of(e: Entry): Kind = if (e.isDir) Kind.DIR else ofName(e.name)

    fun ofName(name: String): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in image -> Kind.IMAGE
            ext in video -> Kind.VIDEO
            ext in audio -> Kind.AUDIO
            ext == "pdf" -> Kind.PDF
            ext in archive -> Kind.ARCHIVE
            ext in doc -> Kind.DOC
            ext == "apk" -> Kind.APK
            ext in text || name.startsWith(".") -> Kind.TEXT
            else -> Kind.OTHER
        }
    }

    /** The short tag in a row: the extension, or `dir`. Capped at 4 so the column stays even. */
    fun tag(e: Entry): String = when {
        e.isDir -> "dir"
        e.name.startsWith(".") && !e.name.substring(1).contains('.') -> e.name.substring(1).take(4)
        e.ext.isEmpty() -> "—"
        else -> e.ext.take(4)
    }

    fun mime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (Kinds.ofName(name)) {
            Kind.TEXT -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}

object Fmt {
    private val one = DecimalFormat("0.0")
    fun size(bytes: Long): String = when {
        bytes < 0 -> ""
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024 -> one.format(bytes / 1024.0) + " KB"
        bytes < 1024L * 1024 * 1024 -> one.format(bytes / 1024.0 / 1024) + " MB"
        else -> one.format(bytes / 1024.0 / 1024 / 1024) + " GB"
    }

    fun gb(bytes: Long): String = one.format(bytes / 1_000_000_000.0)

    /** "2 min", "3 h", "yday", "18 oct", "18 oct 24": short, for a row's meta column. */
    fun age(millis: Long, now: Long = System.currentTimeMillis()): String {
        if (millis <= 0) return ""
        val d = now - millis
        val min = 60_000L
        return when {
            d < min -> "now"
            d < 60 * min -> "${d / min} min"
            d < 24 * 60 * min -> "${d / (60 * min)} h"
            d < 48 * 60 * min -> "yday"
            else -> {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = millis }
                val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                val m = arrayOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")[cal.get(java.util.Calendar.MONTH)]
                val base = "${cal.get(java.util.Calendar.DAY_OF_MONTH)} $m"
                if (cal.get(java.util.Calendar.YEAR) == year) base else "$base ${cal.get(java.util.Calendar.YEAR) % 100}"
            }
        }
    }

    fun items(n: Int) = if (n == 1) "1 item" else "$n items"
}

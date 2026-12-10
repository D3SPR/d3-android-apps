package dev.d3spr.darkfield.files.data

import kotlinx.serialization.Serializable

/**
 * Where something lives: which filesystem ([fs], e.g. `local`, `sftp:caspian`,
 * `smb:mackenzie`) and the path inside it. Remote paths are absolute on the
 * remote side; local ones are absolute on the phone.
 */
@Serializable
data class Loc(val fs: String, val path: String) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
    val parent: Loc? get() {
        val p = path.trimEnd('/')
        if (p.isEmpty() || !p.contains('/')) return null
        val up = p.substringBeforeLast('/').ifEmpty { "/" }
        return Loc(fs, up)
    }
    fun child(name: String) = Loc(fs, if (path.endsWith('/')) path + name else "$path/$name")
    val isLocal get() = fs == LOCAL
    override fun toString() = if (isLocal) path else "$fs:$path"

    companion object {
        const val LOCAL = "local"
        fun local(path: String) = Loc(LOCAL, path)
    }
}

/** One row in a folder. [children] is -1 when not counted (remote, or not a folder). */
data class Entry(
    val loc: Loc,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val children: Int = -1,
    /** Shown instead of the path's last segment (trash and recents rows). */
    val display: String? = null,
    /** Extra meta for virtual rows, e.g. where a trashed file came from. */
    val note: String? = null,
) {
    val name get() = display ?: loc.name
    val hidden get() = name.startsWith(".")
    val ext get() = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
}

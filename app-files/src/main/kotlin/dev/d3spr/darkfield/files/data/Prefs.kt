package dev.d3spr.darkfield.files.data

import android.content.Context
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.d3spr.darkfield.core.JsonStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class Bookmark(val loc: Loc, val label: String)

@Serializable
data class Recent(val loc: Loc, val at: Long)

/**
 * A remote place over Tailscale. [protocol] is `sftp` or `smb`; for SMB,
 * [share] names the share and [path] is inside it. The password lives in
 * [Secrets], never in this file.
 */
@Serializable
data class Remote(
    val id: String,
    val label: String,
    val host: String,
    val protocol: String = "sftp",
    val user: String = "d3spr",
    val port: Int = if (protocol == "smb") 445 else 22,
    val share: String = "",
    val path: String = "",
) {
    val fsId get() = "$protocol:$id"
}

@Serializable
data class Settings(
    val showHidden: Boolean = false,
    val sort: String = "name",
    val foldersFirst: Boolean = true,
    /** Where office/heavy conversions go. Empty until Jack sets one up. */
    val converterUrl: String = "",
)

class Prefs(context: Context) {
    private val dir = File(context.filesDir, "prefs")
    private val home = Environment.getExternalStorageDirectory().absolutePath

    val bookmarks = JsonStore(File(dir, "bookmarks.json"), ListSerializer(Bookmark.serializer())) {
        listOf(
            Bookmark(Loc.local("$home/Download"), "Download"),
            Bookmark(Loc.local("$home/DCIM"), "DCIM"),
            Bookmark(Loc.local("$home/Documents"), "Documents"),
        )
    }

    val recents = JsonStore(File(dir, "recents.json"), ListSerializer(Recent.serializer())) { emptyList() }

    val remotes = JsonStore(File(dir, "remotes.json"), ListSerializer(Remote.serializer())) {
        listOf(
            Remote("caspian", "caspian", "caspian.$TAILNET"),
            Remote("mackenzie", "mackenzie", "mackenzie.$TAILNET"),
        )
    }

    val settings = JsonStore(File(dir, "settings.json"), Settings.serializer()) { Settings() }

    /** The folder Files reopens into. */
    val last = JsonStore(File(dir, "last.json"), Loc.serializer()) { Loc.local(home) }

    fun touch(loc: Loc) = recents.update { list ->
        (listOf(Recent(loc, System.currentTimeMillis())) + list.filter { it.loc != loc }).take(40)
    }

    fun toggleBookmark(loc: Loc) = bookmarks.update { list ->
        if (list.any { it.loc == loc }) list.filter { it.loc != loc } else list + Bookmark(loc, loc.name)
    }

    companion object {
        const val TAILNET = "your-tailnet.ts.net"
    }
}

/**
 * Remote passwords, sealed with an AES key that never leaves the Android
 * Keystore. Jack logs in with passwords; this only keeps them off disk in
 * the clear.
 */
class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun put(id: String, password: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = c.iv + c.doFinal(password.encodeToByteArray())
        prefs.edit().putString(id, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    fun get(id: String): String? {
        val raw = prefs.getString(id, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            c.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        }.getOrNull()
    }

    fun forget(id: String) = prefs.edit().remove(id).apply()

    private companion object { const val ALIAS = "darkfield-files-remotes" }
}

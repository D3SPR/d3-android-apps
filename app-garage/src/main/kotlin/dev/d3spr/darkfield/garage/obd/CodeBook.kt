package dev.d3spr.darkfield.garage.obd

import android.content.Context

/** One code's meaning, plus a car-specific hint when there is one. */
data class CodeEntry(val code: String, val text: String, val hint: String? = null)

/**
 * The offline code database: `assets/dtc.tsv` (generic SAE codes, in our own
 * plain words) and `assets/dtc-hints.tsv` (what the code tends to mean on a
 * 1.4T Cruze; hints, not diagnoses). A few thousand rows, so it lives in
 * memory and search is a linear scan, which is instant at this size.
 */
class CodeBook(private val entries: List<CodeEntry>) {
    private val byCode = entries.associateBy { it.code }

    val size: Int get() = entries.size

    /** The book's entry, or a shape-based guess so a code is never just letters. */
    fun lookup(code: String): CodeEntry {
        val c = code.uppercase()
        return byCode[c] ?: CodeEntry(c, "not in the book · ${Dtc.area(c)}", null)
    }

    fun known(code: String) = code.uppercase() in byCode

    /**
     * Code-shaped queries ("p03", "U0100") match by prefix; anything else
     * matches every word against the description and hint.
     */
    fun search(query: String, limit: Int = 200): List<CodeEntry> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        if (CODE_PREFIX.matches(q)) {
            val p = q.uppercase()
            return entries.asSequence().filter { it.code.startsWith(p) }.take(limit).toList()
        }
        val words = q.lowercase().split(Regex("\\s+"))
        return entries.asSequence().filter { e ->
            val hay = (e.text + " " + (e.hint ?: "")).lowercase()
            words.all { it in hay }
        }.take(limit).toList()
    }

    companion object {
        private val CODE_PREFIX = Regex("^[PpCcBbUu]([0-9][0-9A-Fa-f]{0,3})?$")

        fun parse(table: String, hints: String = ""): CodeBook {
            val hintMap = rows(hints).toMap()
            val list = rows(table).map { (code, text) -> CodeEntry(code, text, hintMap[code]) }.toMutableList()
            // A hint for a code the generic table lacks still deserves a row.
            val have = list.mapTo(HashSet()) { it.code }
            for ((code, hint) in hintMap) if (code !in have) list += CodeEntry(code, Dtc.area(code), hint)
            list.sortBy { it.code }
            return CodeBook(list)
        }

        private fun rows(text: String): List<Pair<String, String>> = text.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(0, tab).trim().uppercase() to line.substring(tab + 1).trim()
            }.toList()

        @Volatile private var loaded: CodeBook? = null

        fun get(context: Context): CodeBook = loaded ?: synchronized(this) {
            loaded ?: run {
                val assets = context.applicationContext.assets
                fun read(name: String) = runCatching { assets.open(name).bufferedReader().use { it.readText() } }.getOrDefault("")
                parse(read("dtc.tsv"), read("dtc-hints.tsv")).also { loaded = it }
            }
        }
    }
}

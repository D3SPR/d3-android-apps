package dev.d3spr.darkfield.photos.search

import org.json.JSONObject

/**
 * CLIP's byte-level BPE. Unlike TiDY's, it keeps non-ASCII letters, so
 * "café" or "Zürich" tokenise the way the model was trained on them.
 */
class ClipTokenizer(vocabJson: String, mergesTxt: String) {
    private val vocab: Map<String, Int> = JSONObject(vocabJson).let { o ->
        HashMap<String, Int>(o.length() * 2).apply { o.keys().forEach { put(it, o.getInt(it)) } }
    }
    private val ranks: Map<String, Int> = HashMap<String, Int>(50_000).apply {
        mergesTxt.lineSequence().drop(1).filter { it.isNotBlank() }.forEachIndexed { i, l -> put(l, i) }
    }
    private val byteChar: CharArray = bytesToUnicode()
    private val cache = HashMap<String, List<String>>()

    fun encode(text: String): LongArray {
        val clean = WHITESPACE.replace(text, " ").trim().lowercase()
        val ids = ArrayList<Long>()
        ids += BOS
        for (m in PATTERN.findAll(clean)) {
            val word = buildString { m.value.encodeToByteArray().forEach { append(byteChar[it.toInt() and 0xff]) } }
            for (piece in bpe(word)) ids += (vocab[piece] ?: continue).toLong()
        }
        if (ids.size > CONTEXT - 1) ids.subList(CONTEXT - 1, ids.size).clear()
        ids += EOS
        return ids.toLongArray()
    }

    private fun bpe(word: String): List<String> = cache.getOrPut(word) {
        var w = word.dropLast(1).map(Char::toString) + (word.last() + "</w>")
        while (w.size > 1) {
            var best = -1; var bestRank = Int.MAX_VALUE
            for (i in 0 until w.size - 1) {
                val r = ranks["${w[i]} ${w[i + 1]}"] ?: continue
                if (r < bestRank) { bestRank = r; best = i }
            }
            if (best < 0) break
            val a = w[best]; val b = w[best + 1]
            val out = ArrayList<String>(w.size)
            var i = 0
            while (i < w.size) {
                if (i < w.size - 1 && w[i] == a && w[i + 1] == b) { out += a + b; i += 2 } else { out += w[i]; i++ }
            }
            w = out
        }
        w
    }

    private companion object {
        const val BOS = 49406L
        const val EOS = 49407L
        const val CONTEXT = 77
        val WHITESPACE = Regex("\\s+")
        val PATTERN = Regex("""<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|\p{L}+|\p{N}|[^\s\p{L}\p{N}]+""")

        /** GPT-2's reversible map from bytes to printable characters. */
        fun bytesToUnicode(): CharArray {
            val printable = (33..126) + (161..172) + (174..255)
            val out = CharArray(256)
            var n = 0
            for (b in 0..255) out[b] = if (b in printable) b.toChar() else (256 + n++).toChar()
            return out
        }
    }
}

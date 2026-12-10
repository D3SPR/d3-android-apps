package dev.d3spr.darkfield.music.lyrics

sealed interface Lyrics {
    /** Timed lines, sorted. An empty [Line.text] is an instrumental gap. */
    data class Synced(val lines: List<Line>) : Lyrics {
        /** The line playing at [positionMs], or -1 before the first. */
        fun indexAt(positionMs: Long): Int {
            var lo = 0
            var hi = lines.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (lines[mid].timeMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
            }
            return found
        }
    }

    data class Plain(val text: String) : Lyrics

    data class Line(val timeMs: Long, val text: String)
}

/**
 * LRC, as found in sidecar files and embedded tags: `[mm:ss.xx]` stamps (one
 * or more per line), an optional `[offset:±ms]`, and enhanced word stamps
 * `<mm:ss.xx>`, which are dropped. Text with no stamps at all is plain lyrics.
 */
object Lrc {
    private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val WORD_STAMP = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val OFFSET = Regex("""^\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val ID_TAG = Regex("""^\[[a-z#]+:.*]$""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Lyrics? {
        if (text.isBlank()) return null
        var offset = 0L
        val lines = ArrayList<Lyrics.Line>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("﻿")
            OFFSET.find(line)?.let { offset = it.groupValues[1].toLong(); continue }
            var rest = line
            val times = ArrayList<Long>()
            while (true) {
                val m = STAMP.matchAt(rest, 0) ?: break
                times += stampMs(m)
                rest = rest.substring(m.range.last + 1)
            }
            if (times.isEmpty()) continue
            val words = rest.replace(WORD_STAMP, "").replace(Regex("""\s+"""), " ").trim()
            for (t in times) lines += Lyrics.Line(t, words)
        }
        if (lines.isEmpty()) {
            val plain = text.lineSequence().filterNot { ID_TAG.matches(it.trim()) }.joinToString("\n").trim()
            return plain.ifEmpty { null }?.let { Lyrics.Plain(it) }
        }
        // A positive offset means the lyrics come sooner.
        val shifted = lines.map { it.copy(timeMs = (it.timeMs - offset).coerceAtLeast(0)) }.sortedBy { it.timeMs }
        return Lyrics.Synced(shifted)
    }

    /** Back to text for editing: `[mm:ss.xx]line` per synced line, plain lyrics as they are. */
    fun format(l: Lyrics): String = when (l) {
        is Lyrics.Plain -> l.text
        is Lyrics.Synced -> l.lines.joinToString("\n") { "[%02d:%02d.%02d]%s".format(it.timeMs / 60_000, it.timeMs / 1000 % 60, it.timeMs % 1000 / 10, it.text) }
    }

    private fun stampMs(m: MatchResult): Long {
        val (min, sec, frac) = m.destructured
        val fracMs = when (frac.length) {
            0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return min.toLong() * 60_000 + sec.toLong() * 1000 + fracMs
    }
}

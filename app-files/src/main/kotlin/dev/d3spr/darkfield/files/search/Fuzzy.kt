package dev.d3spr.darkfield.files.search

/**
 * fzf's matcher, ported: the v2 (optimal alignment) scorer with fzf's bonus
 * scheme, so `dotins` lands on `dotfiles/install.sh` the way it does in a
 * terminal on caspian. Paths use fzf's `--scheme=path` boundaries, where a
 * `/` starts a new word.
 *
 * Extended syntax, as fzf: space-separated terms all have to match;
 * `'exact`, `^prefix`, `suffix$` and `!negated` terms. Smart case: a term with
 * an uppercase letter matches case-sensitively.
 */
object Fuzzy {
    const val SCORE_MATCH = 16
    const val GAP_START = -3
    const val GAP_EXTENSION = -1
    const val BONUS_BOUNDARY = SCORE_MATCH / 2
    const val BONUS_NON_WORD = SCORE_MATCH / 2
    const val BONUS_CAMEL = BONUS_BOUNDARY + GAP_EXTENSION
    const val BONUS_CONSECUTIVE = -(GAP_START + GAP_EXTENSION)
    const val BONUS_FIRST_CHAR_MULTIPLIER = 2
    const val BONUS_BOUNDARY_WHITE = BONUS_BOUNDARY + 2
    const val BONUS_BOUNDARY_DELIMITER = BONUS_BOUNDARY + 1

    private const val NEG = Int.MIN_VALUE / 4

    private const val C_WHITE = 0
    private const val C_NON_WORD = 1
    private const val C_DELIMITER = 2
    private const val C_LOWER = 3
    private const val C_UPPER = 4
    private const val C_LETTER = 5
    private const val C_NUMBER = 6

    private fun charClass(c: Char): Int = when {
        c in 'a'..'z' -> C_LOWER
        c in 'A'..'Z' -> C_UPPER
        c in '0'..'9' -> C_NUMBER
        c == ' ' || c == '\t' || c == '\n' -> C_WHITE
        c == '/' || c == ',' || c == ':' || c == ';' || c == '|' -> C_DELIMITER
        c.code < 128 -> C_NON_WORD
        Character.isLowerCase(c) -> C_LOWER
        Character.isUpperCase(c) -> C_UPPER
        Character.isDigit(c) -> C_NUMBER
        Character.isLetter(c) -> C_LETTER
        Character.isWhitespace(c) -> C_WHITE
        else -> C_NON_WORD
    }

    private fun bonusFor(prev: Int, cur: Int): Int {
        if (cur > C_DELIMITER) {
            when (prev) {
                C_WHITE -> return BONUS_BOUNDARY_WHITE
                C_DELIMITER -> return BONUS_BOUNDARY_DELIMITER
                C_NON_WORD -> return BONUS_BOUNDARY
            }
        }
        if (prev == C_LOWER && cur == C_UPPER || prev != C_NUMBER && cur == C_NUMBER) return BONUS_CAMEL
        return when (cur) {
            C_NON_WORD, C_DELIMITER -> BONUS_NON_WORD
            C_WHITE -> BONUS_BOUNDARY_WHITE
            else -> 0
        }
    }

    private fun lower(c: Char): Char = if (c in 'A'..'Z') c + 32 else if (c.code < 128) c else c.lowercaseChar()

    /** A parsed query, built once per keystroke and reused for every candidate. */
    class Query private constructor(val terms: List<Term>) {
        val isEmpty get() = terms.isEmpty()

        /** True when every candidate this query matches would also be matched by [previous]: safe to search only its results. */
        fun narrows(previous: Query?): Boolean {
            if (previous == null) return false
            if (previous.terms.size > terms.size) return false
            return previous.terms.indices.all { i ->
                val a = previous.terms[i]
                val b = terms[i]
                a.kind == b.kind && a.negate == b.negate && !a.negate && a.caseSensitive == b.caseSensitive &&
                    when (a.kind) {
                        Kind.FUZZY -> isSubsequence(a.text, b.text)
                        Kind.EXACT -> b.text.contains(a.text)
                        Kind.PREFIX -> b.text.startsWith(a.text)
                        Kind.SUFFIX -> b.text.endsWith(a.text)
                    }
            }
        }

        companion object {
            fun parse(raw: String): Query = Query(
                raw.trim().split(' ', '\t').filter { it.isNotEmpty() }.mapNotNull { Term.parse(it) }
            )

            private fun isSubsequence(small: String, big: String): Boolean {
                var i = 0
                for (c in big) if (i < small.length && small[i] == c) i++
                return i == small.length
            }
        }
    }

    enum class Kind { FUZZY, EXACT, PREFIX, SUFFIX }

    class Term(val text: String, val kind: Kind, val negate: Boolean, val caseSensitive: Boolean) {
        val pattern: CharArray = (if (caseSensitive) text else text.lowercase()).toCharArray()

        companion object {
            fun parse(token: String): Term? {
                var t = token
                var negate = false
                var kind = Kind.FUZZY
                if (t.startsWith("!")) { negate = true; t = t.substring(1); kind = Kind.EXACT }
                when {
                    t.startsWith("'") -> { kind = Kind.EXACT; t = t.substring(1) }
                    t.startsWith("^") -> { kind = Kind.PREFIX; t = t.substring(1) }
                    t.endsWith("$") && t.length > 1 -> { kind = Kind.SUFFIX; t = t.dropLast(1) }
                }
                if (t.isEmpty()) return null
                return Term(t, kind, negate, t.any { it.isUpperCase() })
            }
        }
    }

    /** A scored match. [positions] are the matched character indices, ascending, for highlighting. */
    class Match(val score: Int, val positions: IntArray)

    /**
     * Scratch buffers for one thread's worth of matching. Not thread-safe:
     * give each worker its own.
     */
    class Scratch {
        var score = IntArray(0); var cons = IntArray(0); var chunk = IntArray(0); var from = IntArray(0)
        var bonus = IntArray(0)

        fun ensure(cells: Int, n: Int) {
            if (score.size < cells) {
                val size = maxOf(cells, score.size * 2, 256)
                score = IntArray(size); cons = IntArray(size); chunk = IntArray(size); from = IntArray(size)
            }
            if (bonus.size < n) bonus = IntArray(maxOf(n, bonus.size * 2, 128))
        }
    }

    /** Scores [text] against every term; null when any term rejects it. */
    fun match(query: Query, text: String, scratch: Scratch, wantPositions: Boolean = true): Match? {
        var total = 0
        var all: IntArray? = null
        for (term in query.terms) {
            val m = matchTerm(term, text, scratch, wantPositions)
            if (term.negate) {
                if (m != null) return null
                continue
            }
            if (m == null) return null
            total += m.score
            if (wantPositions) all = if (all == null) m.positions else (all + m.positions)
        }
        val pos = all?.let { if (query.terms.size > 1) it.distinct().sorted().toIntArray() else it } ?: IntArray(0)
        return Match(total, pos)
    }

    private fun matchTerm(term: Term, text: String, s: Scratch, wantPositions: Boolean): Match? = when (term.kind) {
        Kind.FUZZY -> fuzzyV2(term, text, s, wantPositions)
        Kind.EXACT -> exact(term, text)
        Kind.PREFIX -> if (regionEquals(term, text, 0)) bonusRange(term, text, 0) else null
        Kind.SUFFIX -> {
            val at = text.length - term.pattern.size
            if (at >= 0 && regionEquals(term, text, at)) bonusRange(term, text, at) else null
        }
    }

    private fun regionEquals(term: Term, text: String, at: Int): Boolean {
        if (at < 0 || at + term.pattern.size > text.length) return false
        for (i in term.pattern.indices) {
            val c = text[at + i]
            if (term.pattern[i] != (if (term.caseSensitive) c else lower(c))) return false
        }
        return true
    }

    private fun exact(term: Term, text: String): Match? {
        var best: Match? = null
        var at = 0
        while (at + term.pattern.size <= text.length) {
            if (regionEquals(term, text, at)) {
                val m = bonusRange(term, text, at)
                if (best == null || m.score > best.score) best = m
            }
            at++
        }
        return best
    }

    /** Score of a contiguous match at [at], computed as fzf does for exact matches. */
    private fun bonusRange(term: Term, text: String, at: Int): Match {
        var score = 0
        var firstBonus = 0
        var prevClass = if (at > 0) charClass(text[at - 1]) else C_WHITE
        for (i in term.pattern.indices) {
            val cls = charClass(text[at + i])
            var b = bonusFor(prevClass, cls)
            if (i == 0) {
                firstBonus = b
                b *= BONUS_FIRST_CHAR_MULTIPLIER
            } else {
                if (b >= BONUS_BOUNDARY && b > firstBonus) firstBonus = b
                b = maxOf(b, firstBonus, BONUS_CONSECUTIVE)
            }
            score += SCORE_MATCH + b
            prevClass = cls
        }
        return Match(score, IntArray(term.pattern.size) { at + it })
    }

    /**
     * fzf's v2: the best-scoring alignment of the pattern as a subsequence of
     * the text, with gap penalties and consecutive/boundary bonuses. O(n·m)
     * over a quick subsequence pre-check that rejects most candidates.
     */
    private fun fuzzyV2(term: Term, text: String, s: Scratch, wantPositions: Boolean): Match? {
        val p = term.pattern
        val m = p.size
        val n = text.length
        if (m > n) return null
        val cs = term.caseSensitive

        // Quick reject, and the window the alignment can live in.
        var pi = 0
        var first = -1
        for (j in 0 until n) {
            val c = if (cs) text[j] else lower(text[j])
            if (c == p[pi]) {
                if (pi == 0) first = j
                pi++
                if (pi == m) break
            }
        }
        if (pi < m) return null
        var last = n - 1
        pi = m - 1
        for (j in n - 1 downTo first) {
            val c = if (cs) text[j] else lower(text[j])
            if (c == p[pi]) {
                if (pi == m - 1) last = j
                pi--
                if (pi < 0) break
            }
        }

        val w = last - first + 1
        s.ensure(m * w, w)
        val bonus = s.bonus
        var prevClass = if (first > 0) charClass(text[first - 1]) else C_WHITE
        for (k in 0 until w) {
            val cls = charClass(text[first + k])
            bonus[k] = bonusFor(prevClass, cls)
            prevClass = cls
        }
        val score = s.score; val cons = s.cons; val chunk = s.chunk; val from = s.from

        for (i in 0 until m) {
            var runMax = NEG
            var runArg = -1
            val row = i * w
            val prev = (i - 1) * w
            for (k in 0 until w) {
                val cell = row + k
                // A gapped arrival at k comes from the previous row at k' <= k-2.
                if (i > 0 && k >= 2) {
                    runMax = if (runMax == NEG) NEG else runMax + GAP_EXTENSION
                    val cand = score[prev + k - 2]
                    if (cand != NEG && cand + GAP_START > runMax) { runMax = cand + GAP_START; runArg = k - 2 }
                }
                val c = if (cs) text[first + k] else lower(text[first + k])
                if (c != p[i]) { score[cell] = NEG; continue }
                val b = bonus[k]
                if (i == 0) {
                    score[cell] = SCORE_MATCH + b * BONUS_FIRST_CHAR_MULTIPLIER
                    cons[cell] = 1; chunk[cell] = b; from[cell] = -1
                    continue
                }
                var best = NEG
                // Consecutive with the previous character.
                if (k >= 1 && score[prev + k - 1] != NEG) {
                    var fb = chunk[prev + k - 1]
                    if (b >= BONUS_BOUNDARY && b > fb) fb = b
                    val add = maxOf(b, fb, BONUS_CONSECUTIVE)
                    best = score[prev + k - 1] + SCORE_MATCH + add
                    cons[cell] = cons[prev + k - 1] + 1; chunk[cell] = fb; from[cell] = k - 1
                }
                if (runMax != NEG) {
                    val g = runMax + SCORE_MATCH + b
                    if (g > best) {
                        best = g
                        cons[cell] = 1; chunk[cell] = b; from[cell] = runArg
                    }
                }
                score[cell] = best
            }
        }

        var bestK = -1
        var bestScore = NEG
        val lastRow = (m - 1) * w
        for (k in 0 until w) if (score[lastRow + k] > bestScore) { bestScore = score[lastRow + k]; bestK = k }
        if (bestK < 0 || bestScore == NEG) return null

        if (!wantPositions) return Match(bestScore, EMPTY)
        val pos = IntArray(m)
        var k = bestK
        for (i in m - 1 downTo 0) {
            pos[i] = first + k
            k = from[i * w + k]
        }
        return Match(bestScore, pos)
    }

    private val EMPTY = IntArray(0)
}

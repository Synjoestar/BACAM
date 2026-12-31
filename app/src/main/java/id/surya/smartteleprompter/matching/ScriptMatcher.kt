package id.surya.smartteleprompter.matching

internal class ScriptMatcher(
    private val script: String, skipDirections: Boolean = false, private val indonesian: Boolean = false
) {
    // Phoneme errors in earlier words should not block a new run of clear words.
    private val window = if (indonesian) 6 else 12
    private val lookAhead = 28
    private val tokens = if (indonesian) tokenizeIndonesian(script) else tokenize(script, skipDirections)
    private val forms = tokens.map { token -> token.forms.map { it.split(' ') } }
    private val endings = mutableMapOf<String, MutableList<Int>>().apply {
        forms.forEachIndexed { i, alternatives ->
            for (word in alternatives.map { it.last() }.distinct()) {
                getOrPut(word) { mutableListOf() }.add(i)
            }
        }
    }
    private val articles = if (indonesian) emptySet() else setOf("a", "an", "the")
    private val fillers = if (indonesian) setOf("um", "uh", "eh", "eee", "emm", "hmm") else setOf("um", "uh")
    private val weak = if (indonesian) setOf("di", "ke", "dan", "yang", "dari", "atau", "ini", "itu", "dengan")
        else articles + setOf("we", "i", "you", "are", "is", "am", "it", "of", "to", "in")
    private val common = weak + setOf("and", "or", "but", "for", "on", "at", "as", "that", "this",
        "was", "were", "be", "by", "from", "with", "our", "your", "their", "they", "he", "she")
    private var next = 0
    private data class Match(val end: Int, val words: List<String>, val needsContinuation: Boolean = false)
    private var tentative: Match? = null
    private var recovery: IntRange? = null
    private var confirmedLength = 0
    private var lastPartial = emptyList<String>()

    fun discardPartial() {
        lastPartial = emptyList()
        tentative = null
        recovery = null
        confirmedLength = 0
    }

    fun seek(offset: Int) {
        next = tokens.indexOfFirst { it.range.last >= offset }.let { if (it < 0) tokens.size else it }
        discardPartial()
    }

    fun follow(text: String, final: Boolean): IntRange? {
        val words = tokenize(text).map { it.forms.first() }.filterNot { it in fillers }
        val heard = words.takeLast(window)
        val added = words.size - confirmedLength
        val result = if (!final && extendsReading(heard, added)) {
            tentative = null
            recovery = null
            commit(next + added - 1)
        } else match(heard, final, added)
        lastPartial = heard
        if (final) discardPartial()
        else if (result != null) confirmedLength = maxOf(confirmedLength, words.size)
        return result
    }

    // Only advance along the current line of speech. A revision or a jump
    // still needs the normal alignment and confirmation rules.
    private fun extendsReading(heard: List<String>, added: Int): Boolean {
        if (added !in 1..2 || heard.size < 2 || lastPartial.isEmpty()) return false
        val extended = heard.size > lastPartial.size && heard.take(lastPartial.size) == lastPartial
        val shifted = heard.size == window && lastPartial.size == window &&
            lastPartial.drop(added) == heard.dropLast(added)
        if (!extended && !shifted) return false
        val start = next + added - heard.size
        if (start < 0 || next + added > tokens.size || heard.all { it in common }) return false
        return heard.indices.all { heard[it] in tokens[start + it].forms }
    }

    private fun match(heard: List<String>, final: Boolean, added: Int): IntRange? {
        val previous = tentative
        val anchor = recovery
        tentative = null
        recovery = null
        if (heard.isEmpty()) return null
        val candidate = localTarget(heard, final) ?: nearbyPhrase(heard, final)?.let { Match(it, heard) }
        if (candidate == null) {
            // A noisy next word can confirm the preceding local phrase, never the noisy word itself.
            if (indonesian && previous != null && !previous.needsContinuation && previous.end in next..next + 8 &&
                heard.size >= 4 && previous.words.takeLast(window - 1) == heard.dropLast(1)) {
                return commit(previous.end)
            }
            return recover(heard, final, anchor, added)
        }
        val target = candidate.end
        if (!final) {
            tentative = candidate
            if (previous == null || previous.words == heard) return null
            if (previous.end != target) {
                val (prior, words) = previous
                if (prior !in next until target) return null
                val extended = heard.take(words.size) == words
                // At capacity the recognizer drops the oldest words as new ones arrive.
                val shifted = heard.size == window && (2 until words.size).any { overlap ->
                    words.takeLast(overlap) == heard.take(overlap) &&
                        target - prior <= window - overlap + 1
                }
                if (!extended && !shifted) return null
                return commit(prior)
            }
            tentative = null
        }
        return commit(target)
    }

    private fun commit(target: Int): IntRange {
        next = target + 1
        return tokens[target].range
    }

    private fun matchedLength(index: Int, heard: List<String>, cursor: Int): Int =
        forms[index].maxOf { phrase ->
            val start = cursor - phrase.size
            if (start >= 0 && phrase.indices.all { phrase[it] == heard[start + it] }) phrase.size else 0
        }

    private fun localTarget(heard: List<String>, final: Boolean): Match? {
        if (next == tokens.size) return null
        val start = maxOf(0, next - 8)
        val end = minOf(tokens.size, next + lookAhead + 1)
        var best = 0
        var bestStart = -1
        var target = -1
        var tied = false
        for (i in start until end) {
            var cursor = heard.size
            var firstMatch = i
            var skippedArticle = false
            var mismatch = 0
            for (j in i downTo start) {
                val length = matchedLength(j, heard, cursor)
                if (length == 0) {
                    if (j == i) break
                    if (!skippedArticle && tokens[j].forms.first() in articles) {
                        skippedArticle = true
                        continue
                    }
                    if (mismatch != 0 || cursor < 2) break
                    mismatch = 1
                    cursor--
                    continue
                }
                firstMatch = j
                cursor -= length
                if (cursor == 0) break
            }
            val exact = heard.size - cursor - mismatch
            val count = if (mismatch == 1 && exact >= 3) exact else if (mismatch == 0) exact else 0
            if (count > best) {
                best = count
                bestStart = firstMatch
                target = i
                tied = false
            } else if (count == best) tied = true
        }
        if (tied || target < next || heard.takeLast(best).all { it in weak }) return null
        if (2 * best < heard.size) return null
        if (best == 1 && (!final || target != next || heard.size != 1)) return null
        if (skipsParagraph(bestStart)) return null
        // With an unrelated lead-in, a short shared phrase needs a matching continuation.
        val unanchored = indonesian && bestStart > next && best < heard.size
        if (unanchored && best < 3) return null
        return Match(target, heard, needsContinuation = unanchored && best == 3)
    }

    private fun skipsParagraph(start: Int): Boolean {
        if (!indonesian || start <= next) return false
        return (tokens[next].range.first until tokens[start].range.first).any { script[it] == '\n' }
    }

    // The phone model can split one written word or join two. Compare complete
    // suffixes without separators, keeping the original script offsets.
    private fun nearbyPhrase(heard: List<String>, final: Boolean): Int? {
        if (!indonesian || heard.size < 2 || next == tokens.size) return null
        val suffixes = (2..heard.size).map { heard.takeLast(it).joinToString("") }
        val longest = suffixes.last()
        if (longest.length < 12) return null
        var target: Int? = null
        for (i in maxOf(0, next - 8)..minOf(tokens.lastIndex, next + lookAhead)) {
            if (!longest.endsWith(tokens[i].forms.first())) continue
            var phrase = ""
            val content = mutableSetOf<String>()
            var similar = !final && heard.last() == tokens[i].forms.first()
            var changes = 0
            for (j in i downTo maxOf(0, i - window + 1)) {
                val word = tokens[j].forms.first()
                phrase = word + phrase
                if (word.length >= 3 && word !in weak) content.add(word)
                val sound = heard.getOrNull(heard.lastIndex - (i - j))
                if (similar && word != sound) {
                    similar = sound != null && oneEdit(word, sound)
                    changes++
                }
                if (content.size < 2 || phrase.length < 12) continue
                // Only a growing partial with an exact final word may tolerate sound errors.
                val close = similar && i - j >= 2 && changes * 7 <= phrase.length
                if (!close && (phrase !in suffixes || i - j < 2 && (final || j > next && phrase != longest))) continue
                if (target != null || i !in next..next + 8 || skipsParagraph(j)) return null
                target = i
                break
            }
        }
        return target
    }

    private fun oneEdit(word: String, sound: String): Boolean {
        if (minOf(word.length, sound.length) < 4 || kotlin.math.abs(word.length - sound.length) > 1) return false
        val same = word.commonPrefixWith(sound).length + word.commonSuffixWith(sound).length
        return same >= maxOf(word.length, sound.length) - 1
    }

    // Only an exact suffix can move outside the local search or restart a line.
    private fun recover(heard: List<String>, final: Boolean, previous: IntRange?, added: Int): IntRange? {
        // Revisions can retract an already confirmed prefix without the speaker restarting.
        if (added < 3) return null
        var best = 0
        var runnerUp = 0
        var span = IntRange.EMPTY
        for (i in endings[heard.last()] ?: return null) {
            var cursor = heard.size
            var j = i
            while (j >= 0 && cursor > 0) {
                val length = matchedLength(j, heard, cursor)
                if (length == 0) break
                cursor -= length
                j--
            }
            val count = heard.size - cursor
            if (count > best) {
                runnerUp = best
                best = count
                span = (j + 1)..i
            } else {
                runnerUp = maxOf(runnerUp, count)
                if (runnerUp == heard.size) return null
            }
        }
        if (best < 3 || best * 2 < minOf(added, heard.size)) return null
        if (span.last in (next - 1)..(next + lookAhead) && !skipsParagraph(span.first)) return null
        if (runnerUp >= 3 && best - runnerUp < 2) return null
        val distinct = span.map { tokens[it].forms.first() }.filterNot { it in common }.toSet()
        if (distinct.size < 3) return null
        if (previous == null || span.last <= previous.last || previous.last - span.first < 2) {
            if (!final) recovery = span
            return null
        }
        if (!final) tentative = Match(span.last, heard)
        return commit(if (final) span.last else previous.last)
    }
}

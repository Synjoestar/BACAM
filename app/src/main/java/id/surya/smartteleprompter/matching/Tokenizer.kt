package id.surya.smartteleprompter.matching

import java.text.Normalizer

internal data class ScriptWord(val range: IntRange, val forms: Set<String>)

private val words = Regex("""[\p{L}\p{N}][\p{L}\p{M}\p{N}]*(?:['\u2018\u2019][\p{L}\p{M}]+)*""")
private val parts = Regex("""\[[^\]]*]|${words.pattern}""")
private val indonesianWords = Regex("""[1-9]\d{0,2}(?:\.\d{3}){1,2}(?![\p{L}\p{N}]|\.\d)|${words.pattern}""")
private val indonesianUnits = "nol satu dua tiga empat lima enam tujuh delapan sembilan sepuluh sebelas".split(" ")

private fun indonesianNumber(n: Int): String {
    fun rest(value: Int) = if (value == 0) "" else " " + indonesianNumber(value)
    return when {
        n < 12 -> indonesianUnits[n]
        n < 20 -> indonesianUnits[n - 10] + " belas"
        n < 100 -> indonesianUnits[n / 10] + " puluh" + rest(n % 10)
        n < 200 -> "seratus" + rest(n % 100)
        n < 1000 -> indonesianUnits[n / 100] + " ratus" + rest(n % 100)
        n < 2000 -> "seribu" + rest(n % 1000)
        n < 1000000 -> indonesianNumber(n / 1000) + " ribu" + rest(n % 1000)
        else -> indonesianNumber(n / 1000000) + " juta" + rest(n % 1000000)
    }
}

internal fun tokenizeIndonesian(text: String): List<ScriptWord> =
    indonesianWords.findAll(text).map { match ->
        val word = Normalizer.normalize(match.value, Normalizer.Form.NFKC).lowercase()
        val digits = word.replace(".", "")
        val number = digits.toIntOrNull()
        val forms = if (number != null && number in 0..999999999 && number.toString() == digits)
            linkedSetOf(word, indonesianNumber(number)) else setOf(word)
        ScriptWord(match.range, forms)
    }.toList()
private val expansions = mapOf(
    "dr" to "doctor", "mr" to "mister", "prof" to "professor", "vs" to "versus",
    "i'm" to "i am", "can't" to "cannot", "won't" to "will not", "don't" to "do not",
    "it's" to "it is", "that's" to "that is", "let's" to "let us"
)
private val units = ("zero one two three four five six seven eight nine ten eleven twelve " +
    "thirteen fourteen fifteen sixteen seventeen eighteen nineteen").split(" ")
private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

private fun spoken(n: Int): String {
    fun rest(value: Int) = if (value == 0) "" else " " + spoken(value)
    return when {
        n < 20 -> units[n]
        n < 100 -> tens[n / 10] + rest(n % 10)
        n < 1000 -> units[n / 100] + " hundred" + rest(n % 100)
        else -> units[n / 1000] + " thousand" + rest(n % 1000)
    }
}

private fun forms(raw: String): Set<String> {
    val word = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
        .replace('\u2019', '\'').replace('\u2018', '\'')
    val result = linkedSetOf(word)
    expansions[word]?.let { result.add(it) }
    val base = word.substringBefore('\'')
    when (word.substringAfter('\'', "")) {
        "ll" -> result.add("$base will")
        "re" -> result.add("$base are")
        "ve" -> result.add("$base have")
    }
    val n = word.toIntOrNull()
    if (n != null && n in 0..9999 && word == n.toString()) {
        result.add(spoken(n))
        if (n in 1000..9999) {
            val year = n % 100
            val last = when (year) {
                0 -> "hundred"
                in 1..9 -> "oh " + spoken(year)
                else -> spoken(year)
            }
            result.add(spoken(n / 100) + " " + last)
        }
    }
    return result
}

internal fun tokenize(text: String, skipDirections: Boolean = false): List<ScriptWord> =
    (if (skipDirections) parts else words).findAll(text)
        .filterNot { it.value.startsWith('[') }
        .map { ScriptWord(it.range, forms(it.value)) }.toList()

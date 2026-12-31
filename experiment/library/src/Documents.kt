package id.surya.smartteleprompter.data

import java.io.InputStream
import java.util.Locale
import kotlin.math.roundToInt

internal class ImportProblem(message: String) : IllegalArgumentException(message)
internal val bodyLimitMessage = "Maksimal %,d karakter. Pisahkan naskah menjadi beberapa bagian."
    .format(Locale.forLanguageTag("id-ID"), MAX_BODY)

internal fun importMessage(problem: Throwable): String = when (problem) {
    is ImportProblem -> problem.message.orEmpty()
    is SecurityException -> "Izin baca tidak tersedia. Pilih ulang berkas dari penyimpanan lokal."
    is java.io.FileNotFoundException -> "Berkas tidak ditemukan. Pilih ulang dari perangkat."
    else -> "Berkas tidak bisa dibaca. Periksa apakah berkas rusak atau dilindungi kata sandi."
}

internal enum class Order(val title: String) {
    NEWEST("Terakhir diubah"), CREATED("Terakhir dibuat"), OLDEST("Terlama dulu"),
    AZ("Judul A–Z"), ZA("Judul Z–A")
}

internal fun Manuscript.labels() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

internal fun Manuscript.withoutTag(name: String): Manuscript =
    copy(tags = tags.split(',').filterNot { it.trim().equals(name, true) }.joinToString(","))

internal val tagColorNames = listOf("indigo", "green", "yellow", "red")

// Private drafts and tag preferences must round-trip through XML, including supplementary characters.
internal fun String.isDraftText(): Boolean {
    var index = 0
    while (index < length) {
        val point = codePointAt(index)
        if (point != 9 && point != 10 && point != 13 && point !in 0x20..0xD7FF &&
            point !in 0xE000..0xFFFD && point < 0x10000) return false
        index += Character.charCount(point)
    }
    return true
}

internal fun Manuscript.validForBackup() = title.isDraftText() && body.isDraftText() && tags.isDraftText()

internal fun validBackup(format: String?, rows: List<Manuscript>, colors: Map<String, String>?): Boolean {
    if (rows.size !in 1..MAX_BACKUP_SCRIPTS || rows.any { !it.validForBackup() }) return false
    if (format == "BACAM-1") return colors == null
    if (format != "BACAM-2" || colors == null) return false
    val labels = rows.flatMap { it.labels() }.mapTo(mutableSetOf()) { it.lowercase() }
    return colors.all { (key, color) -> key in labels && color in tagColorNames }
}

internal fun addTag(tags: String, value: String): String? {
    val label = value.trim()
    if (label.isBlank() || ',' in label) return null
    val current = Manuscript(tags = tags).labels()
    if (current.any { it.equals(label, true) }) return null
    return (current + label).joinToString(", ").takeIf { it.length <= MAX_TAGS }
}

// Avoid repeated Android line breaking on a huge token without editing its contents.
internal fun wideEditor(text: CharSequence): Boolean {
    val threshold = 32_000
    var start = 0
    while (start + threshold <= text.length) {
        var i = start + threshold - 1
        while (i >= start && !text[i].isWhitespace()) i--
        if (i < start) return true
        start = i + 1
    }
    return false
}

internal class BodySearch(private val key: String) {
    val asciiKey = key.takeIf { value -> value.all { it.code in 1..127 } }
    @Volatile var cancelled = false

    fun find(next: () -> Pair<String, String>?): Set<String> = buildSet {
        while (!cancelled) {
            val (id, body) = next() ?: break
            if (body.contains(key, ignoreCase = true)) add(id)
        }
    }
}

internal fun visibleScripts(
    items: List<ScriptPreview>, query: String, order: Order, tag: String? = null,
    bodyMatches: Set<String> = emptySet()
): List<ScriptPreview> {
    val key = query.trim()
    val found = items.filter {
        (tag == null || it.text.labels().any { name -> name.equals(tag, true) }) &&
            (key.isEmpty() || it.id in bodyMatches || it.text.title.contains(key, true) ||
                it.text.tags.contains(key, true) || it.text.body.contains(key, true))
    }
    return when (order) {
        Order.NEWEST -> found.sortedWith(compareByDescending<ScriptPreview> { it.updated }.thenBy { it.id })
        Order.CREATED -> found.sortedWith(compareByDescending<ScriptPreview> { it.created }.thenBy { it.id })
        Order.OLDEST -> found.sortedWith(compareBy<ScriptPreview> { it.updated }.thenBy { it.id })
        Order.AZ -> found.sortedWith(compareBy<ScriptPreview> { it.text.name.lowercase() }.thenBy { it.id })
        Order.ZA -> found.sortedWith(compareByDescending<ScriptPreview> { it.text.name.lowercase() }.thenBy { it.id })
    }
}

internal fun durationSeconds(words: Int, rate: Int) = (words * 60 + rate - 1) / rate
internal fun targetRate(words: Int, seconds: Int) = (words * 6.0 / seconds).roundToInt() * 10

internal fun InputStream.limited(limit: Int, cancelled: () -> Boolean = { Thread.currentThread().isInterrupted }): ByteArray {
    val out = java.io.ByteArrayOutputStream(minOf(limit, 8192))
    val bytes = ByteArray(8192)
    while (out.size() <= limit) {
        if (cancelled()) throw java.io.InterruptedIOException()
        val count = read(bytes, 0, minOf(bytes.size, limit + 1 - out.size()))
        if (count < 0) return out.toByteArray()
        require(count > 0)
        out.write(bytes, 0, count)
    }
    throw ImportProblem("Dokumen terlalu besar. Gunakan berkas hingga 8 MB. $bodyLimitMessage")
}

internal fun readTextDocument(input: InputStream): String {
    val bytes = input.limited(MAX_BODY * 4 + 3)
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (e: java.nio.charset.CharacterCodingException) {
        throw ImportProblem("Simpan ulang TXT sebagai UTF-8 lalu pilih berkasnya lagi.")
    }
    return checkedText(text.replace("\r\n", "\n").replace('\r', '\n'))
}

internal class DocxText {
    private val body = StringBuilder()
    private var firstParagraph = true

    fun token(name: String, value: String = "") {
        val part = when (name) {
            "t" -> value
            "tab" -> "\t"
            "br", "cr" -> "\n"
            "p" -> if (firstParagraph) {
                firstParagraph = false
                return
            } else "\n"
            else -> return
        }
        if (part.length > MAX_BODY - body.length) throw ImportProblem(bodyLimitMessage)
        body.append(part)
    }

    fun finish() = checkedText(body.toString())
}

internal fun inputProblem(text: CharSequence, available: Int, limit: Int): String? = when {
    text.length > available -> if (limit == MAX_BODY) bodyLimitMessage else "Maksimal $limit karakter."
    !text.toString().isDraftText() -> "Teks mengandung karakter yang tidak didukung."
    else -> null
}

internal fun checkedText(text: String): String {
    inputProblem(text, MAX_BODY, MAX_BODY)?.let { throw ImportProblem(it) }
    if (text.isBlank()) throw ImportProblem("Tidak ada teks yang bisa dibaca.")
    return text
}

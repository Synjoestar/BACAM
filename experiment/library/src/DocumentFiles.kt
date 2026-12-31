package id.surya.smartteleprompter.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Xml
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import id.surya.smartteleprompter.Indigo
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal const val MAX_DOCUMENT_BYTES = 8 * 1024 * 1024
private const val FORMAT = "BACAM-2"
// BACAM-2 stores the original signed ARGB value for its first tag slot.
internal val tagPalette = listOf(-8286984, Indigo.success, Indigo.warning, Indigo.error)
internal val Context.tagColors get() = getSharedPreferences("tag_colors", Context.MODE_PRIVATE)
internal data class ScriptBackup(val texts: List<Manuscript>, val colors: Map<String, String>)

internal fun Context.documentTitle(uri: Uri): String = runCatching {
    val name = android.provider.OpenableColumns.DISPLAY_NAME
    contentResolver.query(uri, arrayOf(name), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.')?.trim()?.clipped(MAX_TITLE)
            ?.takeIf { title -> title.isDraftText() } else null
    }
}.getOrNull().orEmpty()
internal const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

internal fun Context.importBody(uri: Uri): String {
    require(uri.scheme == "content")
    val type = contentResolver.getType(uri)
    return checkNotNull(contentResolver.openInputStream(uri)).use { stream ->
        when (type) {
            DOCX -> readDocx(stream.limited(MAX_DOCUMENT_BYTES).inputStream())
            "application/pdf" -> readPdf(stream)
            "text/plain" -> readTextDocument(stream)
            else -> throw ImportProblem("Pilih dokumen TXT, DOCX atau PDF teks yang didukung perangkat.")
        }
    }
}

private fun readDocx(input: InputStream): String {
    ZipInputStream(input).use { zip ->
        var budget = MAX_DOCUMENT_BYTES
        repeat(256) {
            val name = zip.nextEntry?.name ?: error("Missing document")
            val bytes = zip.limited(budget)
            budget -= bytes.size
            if (name != "word/document.xml") return@repeat
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            parser.setInput(bytes.inputStream(), null)
            val body = DocxText()
            while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                require(parser.eventType != XmlPullParser.DOCDECL)
                if (parser.eventType != XmlPullParser.START_TAG) continue
                val tag = parser.name
                body.token(tag, if (tag == "t") parser.nextText() else "")
            }
            return body.finish()
        }
    }
    error("Missing document")
}

private fun Context.readPdf(input: InputStream): String {
    if (Build.VERSION.SDK_INT < 35) throw ImportProblem("Impor PDF memerlukan Android 15. Gunakan TXT atau DOCX.")
    val temp = File.createTempFile("import", ".pdf", cacheDir)
    try {
        temp.writeBytes(input.limited(MAX_DOCUMENT_BYTES))
        return ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            check(temp.delete())
            applicationContext.isolatedPdf(fd)
        }
    } finally {
        temp.delete()
    }
}

// Validate the complete UTF-8 document before opening the destination in truncate mode.
internal class BackupBuffer : ByteArrayOutputStream(8192) {
    private fun checkSpace(length: Int) {
        if (length > MAX_DOCUMENT_BYTES - size()) throw BackupLimit("Cadangan gagal. Ukuran berkas melebihi 8 MiB.")
    }

    override fun write(b: Int) {
        checkSpace(1)
        super.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        checkSpace(len)
        super.write(b, off, len)
    }
}

internal fun Context.backup(uri: Uri, items: Sequence<Manuscript>) {
    require(uri.scheme == "content")
    val bytes = BackupBuffer()
    val saved = tagColors
    JsonWriter(bytes.writer(Charsets.UTF_8)).use { json ->
        json.beginObject().name("format").value(FORMAT).name("scripts").beginArray()
        val colors = linkedMapOf<String, String>()
        for (text in items) {
            require(text.validForBackup())
            json.beginObject().name("title").value(text.title).name("body").value(text.body)
                .name("tags").value(text.tags).endObject()
            for (label in text.labels()) {
                val key = label.lowercase()
                val index = tagPalette.indexOf(saved.getInt(key, 0))
                if (index >= 0) colors[key] = tagColorNames[index]
            }
        }
        json.endArray().name("colors").beginObject()
        for ((key, color) in colors) json.name(key).value(color)
        json.endObject().endObject()
    }
    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { bytes.writeTo(it) }
}

internal fun Context.readBackup(uri: Uri): ScriptBackup {
    require(uri.scheme == "content")
    val bytes = checkNotNull(contentResolver.openInputStream(uri)).use { it.limited(MAX_DOCUMENT_BYTES) }
    val rows = mutableListOf<Manuscript>()
    var colors: MutableMap<String, String>? = null
    // Reject deep, duplicate or mistyped fields before Room.
    JsonReader(bytes.decodeToString(throwOnInvalidSequence = true).reader()).use { json ->
        var format: String? = null
        var seenRows = false
        json.beginObject()
        while (json.hasNext()) when (json.nextName()) {
            "format" -> {
                require(format == null && json.peek() == JsonToken.STRING)
                format = json.nextString()
            }
            "colors" -> {
                require(colors == null)
                val entries = mutableMapOf<String, String>()
                json.beginObject()
                while (json.hasNext()) {
                    val key = json.nextName()
                    require(entries.size < MAX_BACKUP_SCRIPTS * (MAX_TAGS / 2) && key !in entries && json.peek() == JsonToken.STRING)
                    entries[key] = json.nextString()
                }
                json.endObject()
                colors = entries
            }
            "scripts" -> {
                require(!seenRows)
                seenRows = true
                json.beginArray()
                while (json.hasNext()) {
                    require(rows.size < MAX_BACKUP_SCRIPTS)
                    json.beginObject()
                    val fields = mutableMapOf<String, String>()
                    while (json.hasNext()) {
                        val key = json.nextName()
                        require(key in listOf("title", "body", "tags") && key !in fields)
                        require(json.peek() == JsonToken.STRING)
                        fields[key] = json.nextString()
                    }
                    json.endObject()
                    rows.add(Manuscript(fields.getValue("title"), fields.getValue("body"), fields.getValue("tags")))
                }
                json.endArray()
            }
            else -> throw IllegalArgumentException()
        }
        json.endObject()
        require(json.peek() == JsonToken.END_DOCUMENT && validBackup(format, rows, colors))
    }
    return ScriptBackup(rows, colors.orEmpty())
}

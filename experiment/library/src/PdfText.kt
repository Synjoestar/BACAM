package id.surya.smartteleprompter.data

import java.io.InterruptedIOException

internal data class PdfReply(val status: Int, val text: String? = null) {
    companion object {
        const val TEXT = 1
        const val LOCKED = 2
        const val PAGES = 3
        const val LONG = 4
        const val SCAN = 5
        const val FAILED = 6
    }

    // Treat the isolated process as untrusted. Only the app supplies error messages.
    fun checked(): String = when (status) {
        TEXT -> checkedText(text.orEmpty())
        LOCKED -> throw ImportProblem("PDF terkunci atau tidak bisa diakses. Pilih PDF tanpa kata sandi.")
        PAGES -> throw ImportProblem("Pilih PDF dengan maksimal 100 halaman.")
        LONG -> throw ImportProblem(bodyLimitMessage)
        SCAN -> throw ImportProblem("PDF tidak memiliki lapisan teks. Jalankan OCR pada hasil pindai atau pilih TXT atau DOCX.")
        else -> throw ImportProblem("PDF tidak bisa dibaca. Periksa berkas atau pilih TXT atau DOCX.")
    }
}

internal fun pdfContents(pageCount: Int, cancelled: () -> Boolean, page: (Int) -> List<String>): PdfReply {
    if (pageCount > 100) return PdfReply(PdfReply.PAGES)
    val text = StringBuilder()
    repeat(pageCount) { index ->
        if (cancelled()) throw InterruptedIOException()
        for (part in page(index)) {
            if (cancelled()) throw InterruptedIOException()
            if (part.length >= MAX_BODY - text.length) return PdfReply(PdfReply.LONG)
            text.appendLine(part)
        }
    }
    return if (text.isBlank()) PdfReply(PdfReply.SCAN) else PdfReply(PdfReply.TEXT, text.toString())
}

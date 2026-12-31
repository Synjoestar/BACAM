package id.surya.smartteleprompter.data

import java.io.InterruptedIOException
import org.junit.Assert.*
import org.junit.Test

class PdfTextTest {
    @Test fun extractsReadingOrderAndKeepsWhitespaceAcrossPages() {
        val result = pdfContents(2, { false }) { page ->
            if (page == 0) listOf("  Pagi 🌊", "Indonesia.") else listOf("Sore")
        }
        assertEquals("  Pagi 🌊\nIndonesia.\nSore\n", result.checked())
        assertEquals(MAX_BODY, pdfContents(1, { false }) { listOf("a".repeat(MAX_BODY - 1)) }.checked().length)
    }

    @Test fun limitsBeforeOpeningOrAccumulatingAndHonorsCancellation() {
        val pages = pdfContents(101, { false }) { error("No pages may be opened") }
        assertEquals(PdfReply.PAGES, pages.status)
        val excessive = pdfContents(2, { false }) { index ->
            check(index == 0)
            listOf("a".repeat(MAX_BODY))
        }
        assertEquals(PdfReply.LONG, excessive.status)
        assertNull(excessive.text)
        var opened = 0
        assertThrows(InterruptedIOException::class.java) {
            pdfContents(100, { opened > 0 }) { opened++; listOf("A") }
        }
        assertEquals(1, opened)
    }

    @Test fun errorsAreLocalAndRepliesAreValidatedAgain() {
        val blank = pdfContents(1, { false }) { listOf(" ") }
        assertTrue(assertThrows(ImportProblem::class.java) { blank.checked() }.message!!.contains("OCR"))
        val locked = PdfReply(PdfReply.LOCKED, "private")
        val message = assertThrows(ImportProblem::class.java) { locked.checked() }.message.orEmpty()
        assertTrue(message.contains("kata sandi"))
        assertFalse(message.contains("private"))
        for (value in listOf(null, " ", "\u0000", "\uD800", "x".repeat(MAX_BODY + 1))) {
            assertThrows(ImportProblem::class.java) { PdfReply(PdfReply.TEXT, value).checked() }
        }
        assertThrows(ImportProblem::class.java) { PdfReply(-1, "secret").checked() }
    }
}

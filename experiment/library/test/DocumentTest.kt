package id.surya.smartteleprompter.data

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class DocumentTest {
    @Test fun asciiFilterMustKeepUnicodeAndLiteralSearchSemantics() {
        assertNull(BodySearch("éDISI").asciiKey)
        assertNull(BodySearch("ſ").asciiKey)
        assertEquals("A_%", BodySearch("A_%").asciiKey)
        val rows = listOf("a" to "Kopi", "b" to "KOpi", "c" to "Kopi").iterator()
        assertEquals(setOf("a", "b", "c"), BodySearch("kopi").find {
            if (rows.hasNext()) rows.next() else null
        })
    }

    @Test fun editorKeepsNormalScriptsWrappedAndPreservesTheOriginalLongToken() {
        assertFalse(wideEditor("Baca dengan tenang. ".repeat(5000)))
        assertFalse(wideEditor("A".repeat(5000)))
        val body = "A".repeat(99998) + "🌊"
        assertTrue(wideEditor(body))
        assertFalse(wideEditor(""))
        assertFalse(wideEditor("kata\n".repeat(20000)))
    }

    @Test fun backupLimitsEncodedBytesIncludingTheFinalJsonDelimiter() {
        val buffer = BackupBuffer()
        val wave = "🌊".toByteArray()
        buffer.write(ByteArray(MAX_DOCUMENT_BYTES - wave.size - 1))
        buffer.write(wave)
        assertThrows(BackupLimit::class.java) { buffer.write(wave, 0, 2) }
        buffer.write('}'.code)
        assertEquals(8 * 1024 * 1024, buffer.size())
        assertThrows(BackupLimit::class.java) { buffer.write(' '.code) }
        assertEquals(MAX_DOCUMENT_BYTES, buffer.size())
    }
    @Test fun pastedTextMustFitTheRemainingSpaceAndPermitDeletionAtTheLimit() {
        assertNull(inputProblem("", 0, MAX_BODY))
        assertNull(inputProblem("🌊", 2, MAX_BODY))
        assertEquals(bodyLimitMessage, inputProblem("🌊", 1, MAX_BODY))
        assertNotNull(inputProblem("Judul", 4, MAX_TITLE))
        assertNotNull(inputProblem("a\u0000", 2, MAX_TAGS))
    }

    @Test fun docxPreservesBlankParagraphsHardBreaksAndTableOrder() {
        val content = DocxText()
        content.token("p")
        content.token("p")
        content.token("t", "Pagi ")
        content.token("br")
        content.token("t", "Indonesia")
        content.token("cr")
        content.token("tab")
        content.token("t", "Halo!")
        for (cell in listOf("A", "B")) {
            content.token("tc")
            content.token("p")
            content.token("t", cell)
        }
        assertEquals("\nPagi \nIndonesia\n\tHalo!\nA\nB", content.finish())
    }

    @Test fun docxEnforcesLimitBeforeFinishingAndRejectsEmptyContent() {
        val content = DocxText()
        content.token("p")
        assertThrows(ImportProblem::class.java) { content.finish() }
        content.token("t", "a".repeat(MAX_BODY))
        assertEquals(MAX_BODY, content.finish().length)
        assertThrows(ImportProblem::class.java) { content.token("br") }
    }

    @Test fun tenThousandWordsSurviveImportAndBackupValidationWithSpacingIntact() {
        val body = "  Selamat pagi Indonesia, mari belajar bersama hari ini dengan gembira.🌊\n\n".repeat(1000)
        val document = "\uFEFF" + body.replace("\n", "\r\n")
        val script = Manuscript("Latihan", readTextDocument(document.byteInputStream()))
        assertEquals(body, script.body)
        assertTrue(validBackup("BACAM-2", listOf(script), emptyMap()))
        assertEquals("a".repeat(MAX_BODY), checkedText("a".repeat(MAX_BODY)))
        val tooLong = assertThrows(ImportProblem::class.java) { checkedText("a".repeat(MAX_BODY + 1)) }
        assertTrue(tooLong.message.orEmpty().replace(".", "").contains(MAX_BODY.toString()))
    }

    @Test fun invalidTextCannotEnterDraftStorageFromImportOrRestore() {
        val valid = Manuscript("Laut 🌊", "\tPagi\nSore", "Tag 🌊")
        assertTrue(validBackup("BACAM-2", listOf(valid), emptyMap()))
        for (bad in listOf("a\u0000b", "a\uD800b", "a\uDC00", "a\uFFFF")) {
            assertThrows(ImportProblem::class.java) { checkedText(bad) }
            for (row in listOf(valid.copy(title = bad), valid.copy(body = bad), valid.copy(tags = bad))) {
                assertFalse(validBackup("BACAM-1", listOf(row), null))
                assertFalse(validBackup("BACAM-2", listOf(row), emptyMap()))
            }
        }
    }

    @Test fun removeOnlyWholeTagsAcrossScriptsWithoutExpandingPackedLists() {
        val packed = "Pagi," + "x,".repeat(76) + "z"
        val input = listOf(" Pagi , Siang , PAGI", "pagian,pagi", packed, "Pagi", "Siang")
        val result = input.map { Manuscript(tags = it).withoutTag("pagi").tags }
        assertEquals(listOf(" Siang ", "pagian", packed.substringAfter(','), "", "Siang"), result)
    }

    @Test fun restoreAcceptsLegacyAndOnlyKnownTagColors() {
        val rows = listOf(Manuscript("Demo", "Isi", "Pagi, sore"))
        val colors = mapOf("pagi" to "green")
        assertTrue(validBackup("BACAM-1", rows, null))
        assertTrue(validBackup("BACAM-2", rows, colors))
        assertFalse(validBackup("BACAM-1", rows, colors))
        assertFalse(validBackup("BACAM-2", rows, null))
        assertFalse(validBackup("BACAM-2", rows, mapOf("pagi" to "invalid")))
        assertFalse(validBackup("BACAM-2", rows, mapOf("other" to "green")))
        assertFalse(validBackup("BACAM-3", rows, colors))
        assertFalse(validBackup("BACAM-1", emptyList(), null))
        assertFalse(validBackup("BACAM-1", listOf(Manuscript(body = "a\u0000b")), null))
    }

    @Test fun importsShowSpecificReasonsWithoutLeakingProviderDetails() {
        assertTrue(importMessage(SecurityException("private")).contains("izin", true))
        assertTrue(importMessage(ImportProblem("PDF hanya gambar.")).contains("gambar"))
        assertFalse(importMessage(IOException("private")).contains("private"))
        assertThrows(ImportProblem::class.java) { readTextDocument(byteArrayOf(-1).inputStream()) }
        assertThrows(ImportProblem::class.java) { checkedText("x".repeat(MAX_BODY + 1)) }
    }
    @Test fun importRejectsTooManyExpandedBytesAndInterruptedReads() {
        val bytes = ByteArray(64000) { 65 }
        assertArrayEquals(bytes, bytes.inputStream().limited(bytes.size))
        assertThrows(IllegalArgumentException::class.java) { bytes.inputStream().limited(1000) }
        assertThrows(InterruptedIOException::class.java) {
            bytes.inputStream().limited(bytes.size) { true }
        }
        assertEquals("Pagi\nSore\nMalam", readTextDocument("Pagi\r\nSore\rMalam".byteInputStream()))
    }
    @Test fun tagsAreTrimmedUniqueAndBounded() {
        assertEquals(listOf("Riset", "Pagi"), Manuscript(tags = " Riset, riset, , Pagi").labels())
        assertEquals("Riset, Pagi", addTag(" Riset ", " Pagi "))
        assertNull(addTag("Riset", "riset"))
        assertNull(addTag("", "dua,nama"))
        assertNull(addTag("", "   "))
        assertNull(addTag("x".repeat(MAX_TAGS), "y"))
    }
    @Test fun preservesLongUnicode() {
        val text = "Selamat pagi 🌊\n".repeat(800)
        assertEquals(text, Manuscript(body = text).body)
    }
    @Test fun validatesText() {
        assertEquals("pagi", readTextDocument("\uFEFFpagi".byteInputStream()))
        for (bad in listOf(byteArrayOf(-1), byteArrayOf(0), " ".toByteArray(), "x".repeat(MAX_BODY+1).toByteArray())) {
            assertThrows(IllegalArgumentException::class.java) { readTextDocument(bad.inputStream()) }
        }
    }
    @Test fun searchAndOrder() {
        val a = Script("a", Manuscript("Hari", "isi", "pagi"), 1, 4, 5).preview()
        val b = Script("b", Manuscript("Air", "lain"), 1, 2, 6).preview()
        val items = listOf(a,b)
        assertEquals(listOf(a), visibleScripts(items,"PAGI",Order.NEWEST))
        assertEquals(listOf(b,a), visibleScripts(items,"",Order.AZ))
        assertEquals(items, visibleScripts(items,"",Order.CREATED))
        val tie = b.copy(updated = 5)
        assertEquals(listOf(a,tie), visibleScripts(listOf(tie,a),"",Order.NEWEST))
        val identical = a.copy(id = "b")
        for (order in Order.entries) {
            assertEquals(listOf(a, identical), visibleScripts(listOf(identical, a), "", order))
        }
        assertEquals(listOf(a,b), visibleScripts(listOf(b,a),"",Order.OLDEST))
        assertEquals(listOf(a), visibleScripts(items, "ISI", Order.NEWEST, "Pagi"))
        assertEquals(emptyList<ScriptPreview>(), visibleScripts(items, "", Order.NEWEST, "pag"))
        assertEquals(listOf(a), visibleScripts(items, "akhir", Order.NEWEST, "pagi", setOf("a", "b")))
    }
    @Test fun searchMustReachPastAPreviewEndingWithWhitespace() {
        val full = "Teks" + " ".repeat(99000) + "Édisi Terakhir"
        val card = Script("a", Manuscript("Hari", full.take(250), "Pagi"), 1, 4, 5).preview()
        assertEquals(full.take(250), card.text.body)
        assertTrue(card.mayBeClipped)
        val rows = listOf("a" to full, "b" to "Baca lagi").iterator()
        val key = "éDISI TERAKHIR"
        val hits = BodySearch(key).find { if (rows.hasNext()) rows.next() else null }
        assertEquals(setOf("a"), hits)
        assertEquals(listOf(card), visibleScripts(listOf(card), key, Order.NEWEST, "pagi", hits))
    }
    @Test fun supersededSearchStopsBeforeReadingTheNextBody() {
        val search = BodySearch("test")
        var reads = 0
        search.find {
            check(++reads == 1)
            search.cancelled = true
            "a" to "test"
        }
        assertEquals(1, reads)
    }
    @Test fun coldStartBufferPreservesFiveSecondsAndRejectsOverflow() {
        val tap = id.surya.smartteleprompter.audio.AudioTap(16000, 1, 500)
        val block = java.nio.ByteBuffer.allocate(320)
        repeat(500) { tap.offer(block) }
        assertEquals(0L, tap.queue.generation)
        tap.offer(block)
        assertEquals(1L, tap.queue.generation)
    }

    @Test fun durationRoundsUp() {
        assertEquals(61, durationSeconds(121,120))
        assertEquals(120, targetRate(119,60))
    }
}

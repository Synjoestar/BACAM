package id.surya.smartteleprompter.speech

import org.junit.Assert.*
import org.junit.Test

class FollowingTest {
    @Test fun preparingTimedReadingDoesNotIndexTheScriptUntilSpeechIsUsed() {
        val follow = Following("pagi di pasar", "first")
        val field = Following::class.java.getDeclaredField("matcher").apply { isAccessible = true }
        fun indexed() = (field.get(follow) as? Lazy<*>)?.isInitialized() ?: true
        assertFalse(indexed())
        follow.seek(0)
        assertFalse(indexed())
        assertNotNull(follow.update("pagi di pasar", true, 0))
        assertTrue(indexed())
    }

    @Test fun indonesianFollowingRecoversAfterSeveralWrongWords() {
        val script = "Hari itu cuaca buruk sekali namun besok langit cerah kembali"
        val match = Following(script, "id", indonesian = true)
        val first = "hari itu sua erah sini namun besok langit"
        assertNull(match.update(first, false, 0))
        assertEquals("langit", match.update("$first cerah", false, 0)?.let(script::substring))
        assertNull(Following("Yang di dan ke", "id", true).update("yang di dan", true, 0))
    }

    @Test fun indonesianSpokenNumbersKeepTheirOriginalRange() {
        val examples = mapOf("0" to "nol", "11" to "sebelas", "12" to "dua belas",
            "137" to "seratus tiga puluh tujuh", "1.001" to "seribu satu",
            "10.000" to "sepuluh ribu", "2026" to "dua ribu dua puluh enam",
            "1.400.000" to "satu juta empat ratus ribu")
        for ((digits, spoken) in examples) {
            val script = "Jumlah peserta $digits orang"
            val match = Following(script, "id", indonesian = true)
            assertEquals(digits, match.update("jumlah peserta $spoken", true, 0)?.let(script::substring))
            assertNull(Following(script, "en").update("jumlah peserta $spoken", true, 0))
        }
        assertNull(Following("Kode 012", "id", true).update("kode dua belas", true, 0))
    }

    @Test fun partialSoundIsNotAWordUntilTheNextBoundary() {
        assertEquals("", indonesianWords("pagi", final = false))
        assertEquals("pagi", indonesianWords("paɡi|tʃə", final = false))
        assertEquals("pagi cerah", indonesianWords("paɡi|tʃərah|", final = false))
        assertEquals("pagi cerah", indonesianWords("paɡi|tʃərah", final = true))
    }

    @Test fun indonesianFilesAreSeparateFromEnglishWhenStaged() {
        val root = java.io.File("../build/bookbot-assets/id")
        org.junit.Assume.assumeTrue(root.isDirectory)
        val model = ModelManager(indonesianZipformer)
        assertEquals(ModelCheck.Verified, model.verify { root.resolve(it).inputStream() })
        assertNotEquals(ModelCheck.Verified, ModelManager().verify { root.resolve(it).inputStream() })
        assertEquals(indonesianZipformer.map { it.name }.toSet() + "LICENSE.txt", root.list()!!.toSet())
    }

    @Test fun indonesianSoundsMatchOriginalScriptOffsets() {
        val text = "Pagi cerah di Bandung. Jalan yang panjang."
        val local = Following(text, "id")
        val sounds = "paɡi|tʃərah|di|banduŋ|dʒalan|jaŋ|pandʒaŋ"
        val match = local.update(indonesianWords(sounds), true, 0)
        assertEquals("panjang", match?.let(text::substring))
    }

    @Test fun indonesianBoundariesAndCompoundPhonesRemainDistinct() {
        assertEquals("cahaya jatuh di bawah pohon yang rindang", indonesianWords(
            "|tʃahaja|dʒatuh|di|bawah|pohon|jaŋ|rindaŋ|"))
        assertEquals("banyak syarat", indonesianWords("baɲak|ʃarat"))
        val local = Following("Pagi cerah di Bandung", "id")
        assertNull(local.update(indonesianWords("paɡi|tʃərah"), false, 1))
        assertNull(local.update(indonesianWords("paɡi|tʃərah|di"), true, 0))
        assertNull(local.update(indonesianWords("ɲaɲian|buruŋ"), true, 1))
    }

    private val script = "Clean water keeps our community healthy."
    private val reader = Following(script, "7")

    @Test fun exactProgressContinuesAcrossTheWindowAndStopsOnRevision() {
        val text = "bright colors light the morning sky while children play along the river near our town"
        val words = text.split(" ")
        val local = Following(text, "8")
        assertNull(local.update(words.first(), false, 0))
        for (n in 2..words.size) {
            val range = local.update(words.take(n).joinToString(" "), false, 0)
            assertEquals("word $n", words[n - 1], range?.let(text::substring))
        }
        assertNull(local.update("bright colors", false, 0))
    }

    @Test fun extendingPartialsConfirmPreviousWordAndFinalCatchesUp() {
        assertNull(reader.update("clean water", false, 0))
        assertEquals("water", script.substring(reader.update("clean water keeps", false, 0)!!))
        assertEquals("keeps", script.substring(reader.update("clean water keeps our", false, 0)!!))
        assertEquals("healthy", script.substring(reader.update("clean water keeps our community healthy", true, 0)!!))
    }

    @Test fun discontinuityDropsTentativeEvidenceButPreservesPosition() {
        assertNull(reader.update("clean water", false, 0))
        assertNull(reader.update("clean water keeps", false, 1))
        assertNull(reader.update("clean water keeps our", true, 0))
        assertEquals("keeps", script.substring(reader.update("clean water keeps", true, 1)!!))
        assertNull(reader.update("clean water", true, 2))
    }

    @Test fun oneSubstitutionRequiresThreeOtherHitsAndAnExactEnd() {
        assertEquals("healthy", script.substring(reader.update("water keeps a community healthy", true, 0)!!))
        assertNull(Following(script, "8").update("water not our", true, 0))
        assertNull(Following(script, "9").update("water keeps our community missing", true, 0))
    }

    @Test fun oldTakeCannotMoveTheNewReader() {
        assertNull(reader.accept(SpeechEvent("6", 0, 0, 1, "clean water", true)))
        assertEquals(6..10, reader.accept(SpeechEvent("7", 0, 0, 1, "clean water", true)))
    }

    @Test fun continuousSpeechBeyondTwelveWordsKeepsMoving() {
        val words = "Clean water keeps families healthy while local farms supply fresh food every morning throughout summer and autumn".lowercase().split(" ")
        val text = words.joinToString(" ")
        val long = Following(text, "8")
        for (n in 2..words.size) {
            val range = long.update(words.take(n).joinToString(" "), false, 0)
            if (n >= 3) assertEquals("word count $n", words[n - 2], range?.let(text::substring))
        }
    }

    @Test fun movingWindowDoesNotConfirmAnUnrelatedPhrase() {
        val local = Following("clean water keeps our community healthy", "8")
        assertNull(local.update("clean water", false, 0))
        assertNull(local.update("community healthy", false, 0))
    }

    @Test fun lineMotionSlowsBeforeSettling() {
        val start = scrollStep(0.0, 100, 100.0, 0.016)
        assertTrue(scrollStep(90.0, 100, 100.0, 0.016) - 90 < start)
        for (hz in listOf(60, 90, 120)) {
            var y = 0.0
            repeat(hz / 2) { y = scrollStep(y, 100, 100.0, 1.0 / hz) }
            assertEquals(100.0, y, 0.0)
        }
    }

    @Test fun frameTimeControlsMotionWithoutOvershoot() {
        for (hz in listOf(60, 90, 120)) {
            var offset = 0.0
            repeat(hz / 2) { offset = scrollStep(offset, 500, 100.0, 1.0 / hz) }
            assertEquals(200.0, offset, 0.001)
        }
        assertEquals(110.0, scrollStep(100.0, 110, 100.0, 1.0), 0.001)
        assertEquals(80.0, scrollStep(100.0, 10, 100.0, 1.0), 0.001)
        assertEquals(100.0, scrollStep(100.0, 10, 100.0, -1.0), 0.001)
    }
}

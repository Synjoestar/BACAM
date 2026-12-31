package id.surya.smartteleprompter.data

import id.surya.smartteleprompter.speech.ReaderMode
import id.surya.smartteleprompter.speech.ReaderOptions
import id.surya.smartteleprompter.speech.readerColors
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.*
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @Test fun aTakeKeepsOneScriptLanguageEvenWhenPausingOrUsingTempo() {
        val languages = setOf(ReaderMode.INDONESIAN, ReaderMode.SCRIPT)
        assertEquals(languages, ReaderMode.entries.filter { it.matchesScript }.toSet())
        for (mode in ReaderMode.entries) {
            assertTrue(mode.availableFor(null))
            for (locked in languages) {
                assertEquals(!mode.matchesScript || mode == locked, mode.availableFor(locked))
            }
        }
        assertEquals(ReaderMode.TEMPO, ReaderOptions().mode)
    }

    @Test fun studioTextKeepsContrastOverDarkAndBrightScenes() {
        fun mix(background: Int, color: Int, alpha: Int): Int {
            var result = 0
            for (shift in 0..16 step 8) {
                val base = (background shr shift) and 255
                val ink = (color shr shift) and 255
                val channel = (ink * alpha + base * (255 - alpha) + 127) / 255
                result = result or (channel shl shift)
            }
            return result
        }
        fun luminance(color: Int): Double {
            fun linear(shift: Int): Double {
                val c = ((color shr shift) and 255) / 255.0
                return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
        }
        for (index in readerColors.indices) for (dim in listOf(false, true)) for (opacity in 0..100) {
            val options = ReaderOptions(palette = index, opacity = opacity, dim = dim)
            if (options.lowContrast) continue
            for (scene in listOf(0, 0x808080, 0xffffff, 0xff0000, 0x00ff00, 0x0000ff)) {
                val shade = mix(scene, options.background, options.shadeAlpha)
                val line = mix(shade, options.background, options.lineAlpha)
                val ink = mix(line, options.foreground, options.textAlpha)
                if (opacity == 100) assertEquals(0, options.lineAlpha)
                val a = luminance(line) + 0.05
                val b = luminance(ink) + 0.05
                assertTrue("palette=$index dim=$dim opacity=$opacity scene=$scene", maxOf(a, b) / minOf(a, b) >= 4.5)
            }
        }
    }

    @Test fun preservesLegacyPairsAndFlagsUnreadableCombinations() {
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 1, 0 to 2), readerColors.take(4))
        assertEquals(9, readerColors.distinct().size)
        for ((index, colors) in readerColors.withIndex()) {
            val settings = ReaderOptions(palette = index)
            assertEquals((colors.first == 2) != (colors.second == 1), settings.lowContrast)
        }
    }

    @get:Rule val folder = TemporaryFolder()

    @Test fun personalCameraStartsClearAndRespectsSavedTransparency() = runBlocking {
        val job = SupervisorJob()
        val store = readerStore(CoroutineScope(job + Dispatchers.IO)) { folder.root.resolve("camera.preferences_pb") }
        try {
            val personal = SettingsRepository(store, tempoOnly = true)
            val earlier = SettingsRepository(store)
            assertEquals(0, personal.load().shadeAlpha)
            assertEquals(50, earlier.load().opacity)
            val custom = ReaderOptions(size = 26, spacing = 11, wpm = 240, opacity = 90)
            earlier.save(custom)
            assertEquals(custom, personal.load())
            personal.save(personal.load().copy(opacity = 0))
            assertEquals(custom.copy(opacity = 0), SettingsRepository(store, tempoOnly = true).load())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun tempoUpgradeKeepsSpeedAndDormantVoicePreferences() = runBlocking {
        val job = SupervisorJob()
        val store = readerStore(CoroutineScope(job + Dispatchers.IO)) { folder.root.resolve("upgrade.preferences_pb") }
        try {
            val experimental = SettingsRepository(store)
            val personal = SettingsRepository(store, tempoOnly = true)
            store.edit { it[booleanPreferencesKey("timed")] = false }
            assertEquals(ReaderMode.TEMPO, personal.load().mode)
            for (mode in ReaderMode.entries) {
                val saved = ReaderOptions(mode = mode, wpm = 24, sensitivity = 3, size = 38)
                experimental.save(saved)
                assertEquals(saved.copy(mode = ReaderMode.TEMPO), personal.load())
                personal.save(personal.load().copy(wpm = 360, sensitivity = 1))
                assertEquals(saved.copy(wpm = 360), experimental.load())
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun reopenAndRecover() = runBlocking {
        val file = folder.root.resolve("reader.preferences_pb")
        suspend fun open(malformed: Boolean = false, legacy: Boolean? = null, check: suspend (SettingsRepository) -> Unit) {
            val job = SupervisorJob()
            val store = readerStore(CoroutineScope(job + Dispatchers.IO)) { file }
            try {
                if (malformed) store.edit { it[stringPreferencesKey("timed")] = "true" }
                if (legacy != null) store.edit { it[booleanPreferencesKey("timed")] = legacy }
                check(SettingsRepository(store))
            } finally {
                job.cancelAndJoin()
            }
        }
        open {
            assertEquals(ReaderOptions(), it.load())
            assertEquals(3, it.load().countdown)
            assertEquals(50, it.load().opacity)
        }
        open(legacy = true) { assertEquals(ReaderMode.TEMPO, it.load().mode) }
        open(legacy = false) { assertEquals(ReaderMode.SCRIPT, it.load().mode) }
        open(malformed = true) { assertEquals(ReaderOptions(), it.load()) }
        for (mode in ReaderMode.entries) {
            val saved = ReaderOptions(mode, 150, 30, 3, 14, 1, 50, 2, 5, true, true, true)
            open { it.save(saved) }
            open { assertEquals(saved, it.load()) }
        }
        val custom = ReaderOptions(palette = readerColors.indexOf(1 to 2))
        open { it.save(custom) }
        open { assertEquals(custom, it.load()) }
        for (rate in listOf(24, 360)) {
            val saved = ReaderOptions(wpm = rate, size = 96, spacing = 20)
            open { it.save(saved) }
            open { assertEquals(saved, it.load()) }
        }
        file.writeBytes(byteArrayOf(0))
        open { assertEquals(ReaderOptions(), it.load()) }
    }
}

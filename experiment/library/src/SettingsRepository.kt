package id.surya.smartteleprompter.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import java.io.File
import id.surya.smartteleprompter.speech.ReaderMode
import id.surya.smartteleprompter.speech.ReaderOptions
import id.surya.smartteleprompter.speech.readerColors

internal fun readerStore(scope: CoroutineScope, file: () -> File) =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = file
    )

internal class SettingsRepository(private val store: DataStore<Preferences>, private val tempoOnly: Boolean = false) {
    private val spacing = intPreferencesKey("spacing")
    private val align = intPreferencesKey("align")
    private val opacity = intPreferencesKey("opacity")
    private val palette = intPreferencesKey("palette")
    private val countdown = intPreferencesKey("countdown")
    private val mirror = booleanPreferencesKey("mirror")
    private val volume = booleanPreferencesKey("volume")
    private val dim = booleanPreferencesKey("dim")
    private val timed = booleanPreferencesKey("timed")
    private val mode = stringPreferencesKey("mode")
    private val rate = intPreferencesKey("wpm")
    private val size = intPreferencesKey("text_sp")
    private val sensitivity = intPreferencesKey("sensitivity")

    suspend fun load(): ReaderOptions {
        val prefs = store.data.first().asMap()
        val selected = ReaderMode.entries.firstOrNull { it.name == prefs[mode] } ?: when (prefs[timed]) {
            true -> ReaderMode.TEMPO
            false -> ReaderMode.SCRIPT
            else -> ReaderMode.TEMPO
        }
        return ReaderOptions(if (tempoOnly) ReaderMode.TEMPO else selected,
            (prefs[rate] as? Int)?.takeIf { it in 24..360 } ?: 120,
            (prefs[size] as? Int)?.takeIf { it in 16..96 } ?: 40,
            (prefs[sensitivity] as? Int)?.takeIf { it in 1..3 } ?: 2,
            (prefs[spacing] as? Int)?.takeIf { it in 10..20 } ?: 10,
            (prefs[align] as? Int)?.takeIf { it in 0..2 } ?: 0,
            (prefs[opacity] as? Int)?.takeIf { it in 0..100 } ?: if (tempoOnly) 0 else 50,
            (prefs[palette] as? Int)?.takeIf { it in readerColors.indices } ?: 0,
            (prefs[countdown] as? Int)?.takeIf { it in listOf(0, 3, 5, 10) } ?: 3,
            (prefs[mirror] as? Boolean) ?: false,
            (prefs[volume] as? Boolean) ?: false,
            (prefs[dim] as? Boolean) ?: false)
    }

    suspend fun save(options: ReaderOptions) {
        store.edit {
            it[spacing] = options.spacing
            it[align] = options.align
            it[opacity] = options.opacity
            it[palette] = options.palette
            it[countdown] = options.countdown
            it[mirror] = options.mirror
            it[volume] = options.volume
            it[dim] = options.dim
            if (!tempoOnly) {
                it[mode] = options.mode.name
                it[timed] = options.mode == ReaderMode.TEMPO
                it[sensitivity] = options.sensitivity
            }
            it[rate] = options.wpm
            it[size] = options.size
        }
    }
}

package id.surya.smartteleprompter.speech

import id.surya.smartteleprompter.Indigo

// The first four indices are stored by earlier previews.
internal val readerColors = listOf(0 to 0, 1 to 0, 2 to 1, 0 to 2, 1 to 2, 0 to 1, 1 to 1, 2 to 0, 2 to 2)
internal val textColors = listOf(Indigo.paper, Indigo.warning, Indigo.ink)
internal val backgroundColors = listOf(Indigo.ink, Indigo.paper, Indigo.surface)

internal enum class ReaderMode(val title: String, val description: String) {
    VOICE("Ikuti suara", "Gulir saat ada suara. Ketuk mikrofon untuk latihan. Suara sekitar juga bisa menggerakkan teks."),
    SCRIPT("Naskah Inggris", "Cocokkan ucapan dengan teks Inggris. Ketuk mikrofon untuk latihan atau Putar saat merekam."),
    TEMPO("Tempo otomatis", "Gulir terus dengan kecepatan tetap."),
    INDONESIAN("Naskah Indonesia (uji)", "Untuk latihan saja. Ketuk mikrofon, tunggu hingga siap, lalu baca sesuai naskah.");

    val matchesScript get() = this == SCRIPT || this == INDONESIAN
    val usesPracticeMic get() = this != TEMPO
    val supportsRecording get() = this != INDONESIAN
    fun availableFor(language: ReaderMode?) = language == null || !matchesScript || this == language
}

internal data class ReaderOptions(
    val mode: ReaderMode = ReaderMode.TEMPO,
    val wpm: Int = 120,
    val size: Int = 40,
    val sensitivity: Int = 2,
    val spacing: Int = 10,
    val align: Int = 0,
    val opacity: Int = 50,
    val palette: Int = 0,
    val countdown: Int = 3,
    val mirror: Boolean = false,
    val volume: Boolean = false,
    val dim: Boolean = false
) {
    val colors get() = readerColors[palette]
    val lowContrast get() = (colors.first == 2) != (colors.second == 1)
    val foreground get() = if (palette == 3) Indigo.text else textColors[colors.first]
    val background get() = backgroundColors[colors.second]
    val textAlpha get() = if (dim) 160 else 255
    val shadeAlpha get() = opacity * 255 / 100
    val lineAlpha: Int get() {
        // Minimum combined opacity for 4.5:1 contrast on the opposite camera extreme.
        val minimum = when (foreground) {
            Indigo.ink -> if (dim) 73 else 50
            Indigo.warning -> if (background == Indigo.surface) {
                if (dim) 100 else 78
            } else if (dim) 90 else 70
            Indigo.text -> if (dim) 85 else 66
            else -> if (dim) 74 else 56
        }
        if (opacity >= minimum || lowContrast) return 0
        // Composite with the existing full-frame shade only where there are glyphs.
        return 255 - (100 - minimum) * 255 * 255 / (100 * (255 - shadeAlpha))
    }
    val marker get() = if (colors.second == 1) Indigo.selected else Indigo.primary
}

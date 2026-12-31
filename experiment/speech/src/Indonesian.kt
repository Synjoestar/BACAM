package id.surya.smartteleprompter.speech

// Bookbot streaming-id, revision and license in docs/AUDIO_PIPELINE.md.
internal val indonesianZipformer = listOf(
    ModelFile("encoder-epoch-30-avg-9-with-averaged-model.int8.onnx", 126_764_049,
        "e2bd8ce21dc70bf2e24b536cbbfa4201e91c6ed7fcbb47e7407ddd97b3658a7b"),
    ModelFile("decoder-epoch-30-avg-9-with-averaged-model.int8.onnx", 350_745,
        "e32cb407c0101d118eb1ab3819586021355f0cb2b49ce8886f016a29ea9c74e7"),
    ModelFile("joiner-epoch-30-avg-9-with-averaged-model.int8.onnx", 18_597,
        "799a3b2899f968700e9180ed83175cae03192f4612a1ec1db2aabb98becf07d8"),
    ModelFile("tokens.txt", 179,
        "b16af2582b66b841c37a1984d33c34838f14d04de4e6ccd5d05f1961f3f4cda3")
)

// Approximate written forms only for comparison with the script. Never replace the displayed text.
internal fun indonesianWords(phones: String, final: Boolean = true): String =
    (if (final) phones else phones.substringBeforeLast('|', ""))
    .replace('|', ' ').replace('ɡ', 'g').replace('ə', 'e')
    .replace("ŋ", "ng").replace("ɲ", "ny").replace('j', 'y')
    .replace("dʒ", "j").replace("tʃ", "c").replace("ʃ", "sy")
    .replace('ʔ', 'k').trim()

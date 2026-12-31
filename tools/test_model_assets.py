import hashlib
import io
import unittest
import zipfile

from verify_assets import MODELS, verify_assets
from stage_model import FILES


class AssetTest(unittest.TestCase):
    def test_tempo_rejects_models_and_speech_runtime(self):
        from verify_assets import verify_tempo
        for path in (None, "assets/id/model.onnx", "assets/tokens.txt",
                     "lib/arm64-v8a/libsherpa-onnx-jni.so", "lib/x86_64/libonnxruntime.so"):
            buf = io.BytesIO()
            with zipfile.ZipFile(buf, "w") as archive:
                archive.writestr("assets/dexopt/baseline.prof", b"")
                if path:
                    archive.writestr(path, b"")
            if path:
                with self.assertRaises(ValueError):
                    verify_tempo(buf)
            else:
                verify_tempo(buf)

    def test_signer_accepts_staged_english_filenames(self):
        self.assertEqual(FILES, {name for name in MODELS if "/" not in name})

    def check(self, contents):
        expected = {name: (3, hashlib.sha256(b"abc").hexdigest()) for name in ("tokens.txt", "id/tokens.txt")}
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as archive:
            for name, data in contents.items():
                archive.writestr("assets/" + name, data)
            archive.writestr("assets/dexopt/baseline.prof", b"")
        buf.seek(0)
        verify_assets(buf, expected)

    def test_allows_only_the_expected_language_assets(self):
        self.check({"tokens.txt": b"abc", "id/tokens.txt": b"abc"})
        with self.assertRaises(ValueError):
            self.check({"tokens.txt": b"abc", "id/tokens.txt": b"abc", "fixture.pcm": b""})

    def test_rejects_damaged_or_missing_model_before_signing(self):
        for contents in ({"tokens.txt": b"abc"}, {"tokens.txt": b"abc", "id/tokens.txt": b"abd"}):
            with self.assertRaises(ValueError):
                self.check(contents)

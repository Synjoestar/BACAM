"""Verify the pinned public Bookbot files and stage only the release allowlist."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request

BASE = ("https://huggingface.co/bookbot/sherpa-onnx-pruned-transducer-stateless7-streaming-id/"
        "resolve/70d508a58c1893162f0c924ee31e0b148df084b1/")
BUILD = Path(__file__).resolve().parents[1] / "build"
CACHE = BUILD / "bookbot-id"
ASSETS = BUILD / "bookbot-assets"
SUFFIX = "-epoch-30-avg-9-with-averaged-model.int8.onnx"
FILES = {
    "encoder" + SUFFIX: (126764049, "e2bd8ce21dc70bf2e24b536cbbfa4201e91c6ed7fcbb47e7407ddd97b3658a7b"),
    "decoder" + SUFFIX: (350745, "e32cb407c0101d118eb1ab3819586021355f0cb2b49ce8886f016a29ea9c74e7"),
    "joiner" + SUFFIX: (18597, "799a3b2899f968700e9180ed83175cae03192f4612a1ec1db2aabb98becf07d8"),
    "tokens.txt": (179, "b16af2582b66b841c37a1984d33c34838f14d04de4e6ccd5d05f1961f3f4cda3"),
    "LICENSE.txt": (11373, "81a19fe2730af0011758d71f870947f9a9f05531efef1629f0b22f90bc1bc1a3"),
}


def verify(path, expected):
    size, digest = expected
    with path.open("rb") as source:
        if path.stat().st_size != size or hashlib.file_digest(source, "sha256").hexdigest() != digest:
            raise ValueError(f"Unexpected Bookbot file {path.name}")


def stage(download=False):
    CACHE.mkdir(exist_ok=True, parents=True)
    target = ASSETS / "id"
    target.mkdir(exist_ok=True, parents=True)
    if set(ASSETS.iterdir()) != {target} or any(p.name not in FILES for p in target.iterdir()):
        raise ValueError("Unexpected entry in Bookbot assets")
    for name, expected in FILES.items():
        cached = CACHE / name
        if not cached.exists() and download:
            with tempfile.TemporaryDirectory(dir=CACHE) as temp:
                path = Path(temp) / name
                with urllib.request.urlopen(BASE + name, timeout=90) as response:
                    path.write_bytes(response.read(expected[0] + 1))
                verify(path, expected)
                path.rename(cached)
        verify(cached, expected)
        if not (target / name).exists():
            shutil.copyfile(cached, target / name)
        verify(target / name, expected)
    return target


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--download", action="store_true", help="fetch missing cache files only")
    print("Verified", stage(parser.parse_args().download))

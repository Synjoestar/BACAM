"""Stage only the approved English model files for the local JVM integration test."""
import hashlib
from pathlib import Path
import shutil
import tarfile

BUILD = Path(__file__).resolve().parents[1] / "build"
ROOT = "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17-mobile"
DIGEST = "753a5362538539212442efbfb8dd5748db82e35e7deaec5330f49c56e81e40fd"
FILES = {
    "encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.onnx",
    "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt",
}


def stage():
    target = BUILD / "zipformer-en"
    remaining = set(FILES)
    with (BUILD / "zipformer-mobile.tar.bz2").open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != DIGEST:
            raise ValueError("Archive differs from the local pin in docs/AUDIO_PIPELINE.md")
        stream.seek(0)
        target.mkdir(exist_ok=True)
        with tarfile.open(fileobj=stream, mode="r|bz2") as archive:
            for item in archive:
                name = item.name.removeprefix(ROOT + "/")
                if item.name != ROOT + "/" + name or name not in remaining or not item.isfile():
                    continue
                with archive.extractfile(item) as source, (target / name).open("wb") as out:
                    shutil.copyfileobj(source, out)
                remaining.remove(name)
    if remaining:
        raise ValueError(f"Missing files: {remaining}")
    print("Staged", target)


if __name__ == "__main__":
    stage()

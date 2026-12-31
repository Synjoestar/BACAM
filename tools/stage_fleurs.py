"""Stage twenty public Google FLEURS Indonesian test clips for local checks only."""
import argparse
import csv
import hashlib
import io
import json
from pathlib import Path
import tarfile
import urllib.request

REVISION = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
BASE = f"https://huggingface.co/datasets/google/fleurs/resolve/{REVISION}/data/id_id/"
PIN = "f86597f4485e26c93ff92fffd2ae3fcddc8eb25603f198b19f441ab144168d0d"
FOLDER = Path(__file__).resolve().parents[1] / "build" / "fleurs-id-20"
MANIFEST = FOLDER / "samples.json"
COUNT = 20


def samples():
    data = MANIFEST.read_bytes()
    if hashlib.sha256(data).hexdigest() != PIN:
        raise ValueError("Unexpected FLEURS sample metadata")
    return json.loads(data)


def distance(text, offset):
    """Return remaining words and four-word rows, independent of phone layout."""
    raw = text.encode("utf-16-le")
    if not 0 <= offset * 2 <= len(raw):
        raise ValueError("Invalid Android offset")
    size = len(text.split())
    remaining = len(raw[offset * 2:].decode("utf-16-le").split())
    return remaining, (size - 1) // 4 - (size - remaining - 1) // 4


def download():
    FOLDER.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(BASE + "test.tsv", timeout=60) as labels:
        rows = {r[1]: r[3] for r in csv.reader(io.TextIOWrapper(labels, encoding="utf8"),
                                               delimiter="\t", quoting=csv.QUOTE_NONE)}
    selected, clips = [], []
    with urllib.request.urlopen(BASE + "audio/test.tar.gz", timeout=60) as stream, \
            tarfile.open(fileobj=stream, mode="r|gz") as archive:
        for entry in archive:
            name = entry.name.split("/")[-1]
            text = rows.get(name, "")
            if not entry.isfile() or entry.size > 2400000 or not 8 <= len(text.split()) <= 36:
                continue
            with archive.extractfile(entry) as source:
                data = source.read()
            clips.append(data)
            selected.append(dict(name=name, sha=hashlib.sha256(data).hexdigest(), text=text, ref=REVISION))
            if len(clips) == COUNT:
                break
    metadata = json.dumps(selected, ensure_ascii=False).encode("utf8")
    if hashlib.sha256(metadata).hexdigest() != PIN:
        raise ValueError("Unexpected FLEURS clips or order")
    for index, data in enumerate(clips):
        path = FOLDER / f"{index}.wav"
        if not path.exists():
            path.write_bytes(data)
    if not MANIFEST.exists():
        MANIFEST.write_bytes(metadata)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--download", action="store_true", help="read the pinned public test archive")
    if parser.parse_args().download:
        download()
    for index, sample in enumerate(samples()):
        if hashlib.sha256((FOLDER / f"{index}.wav").read_bytes()).hexdigest() != sample["sha"]:
            raise ValueError(f"Unexpected local sample {index}")
    print(f"Verified {COUNT} public FLEURS clips")

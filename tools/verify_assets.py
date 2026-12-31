"""Check the personal package or the experimental offline model set."""
import argparse
import hashlib
import zipfile

from stage_indonesian import FILES

MODELS = {
    "encoder-epoch-99-avg-1.int8.onnx": (32809961, "ed7e1e12bc624276f2e9e7c721a251485e260532d0593954632b166e1f22fde1"),
    "decoder-epoch-99-avg-1.onnx": (2092272, "45a7f940ecfb53d89fa270ad11b88b961e53a317203eb24b1c8e95ed208b0f30"),
    "joiner-epoch-99-avg-1.int8.onnx": (259572, "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e"),
    "tokens.txt": (5048, "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb"),
    **{"id/" + name: pin for name, pin in FILES.items()},
}


def verify_assets(apk, expected=MODELS):
    with zipfile.ZipFile(apk) as archive:
        profiles = {"assets/dexopt/baseline.prof", "assets/dexopt/baseline.profm"}
        entries = [path[7:] for path in archive.namelist() if path.startswith("assets/") and path not in profiles]
        if sorted(entries) != sorted(expected):
            raise ValueError("Unexpected, duplicate or missing asset")
        for name, (size, digest) in expected.items():
            info = archive.getinfo("assets/" + name)
            with archive.open(info) as source:
                if info.file_size != size or hashlib.file_digest(source, "sha256").hexdigest() != digest:
                    raise ValueError("Damaged model asset " + name)


def verify_tempo(apk):
    verify_assets(apk, expected={})
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if name.endswith((".onnx", ".ort")) or (
                name.endswith(".so") and any(token in name.lower() for token in ("sherpa", "onnxruntime"))
            ):
                raise ValueError("Speech runtime in Tempo package " + name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("--tempo", action="store_true")
    args = parser.parse_args()
    if args.tempo:
        verify_tempo(args.apk)
        print("Verified Tempo package without speech models or native ASR runtime")
    else:
        verify_assets(args.apk)
        print("Verified offline models and Bookbot license")

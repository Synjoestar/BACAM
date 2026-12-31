"""Exercise only generated scripts on the disposable portrait Control emulator."""
import argparse
import re
import shlex
import subprocess
import uuid
import xml.etree.ElementTree as ET

from publication_smoke import PACKAGE


def exercise(adb, serial, recovery=False, settings=False):
    package = PACKAGE + ".live"
    title = "Demo" + uuid.uuid4().hex[:7]
    body = "Fresh water flows through the valley"

    def shell(command):
        return subprocess.check_output([adb, "-s", serial, "shell", "-T", command],
                                       timeout=35).decode().strip()

    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop ro.boot.qemu.avd_name") != "Control":
        raise RuntimeError("Use disposable Control")

    def find(label, enabled=True):
        for _ in range(5):
            xml = shell("x=/data/local/tmp/library.xml; : > $x && uiautomator dump $x >/dev/null && cat $x")
            if "</hierarchy>" not in xml:
                continue
            for node in ET.fromstring(xml).iter("node"):
                if node.get("package") != package or label not in (node.get("text"), node.get("content-desc")):
                    if not (node.get("package") == package and node.get("class") == "android.widget.Button"
                            and label.upper() == node.get("text")):
                        continue
                if node.get("enabled") == str(enabled).lower():
                    return list(map(int, re.findall(r"\d+", node.get("bounds"))))
        raise AssertionError(f"Missing {label}")

    def tap(label):
        x, y, right, bottom = find(label)
        shell(f"input tap {(x + right)//2} {(y + bottom)//2}")

    def restart():
        shell(f"am force-stop {package}")
        shell(f"am start -W -n {package}/id.surya.smartteleprompter.MainActivity")

    def remove(name):
        tap("Pilihan untuk " + name)
        tap("Hapus")
        find("Hapus naskah?")
        tap("Hapus")

    restart()
    if settings:
        labels = ["Ikuti suara", "Tempo otomatis", "Naskah Inggris", "Naskah Indonesia (uji)"]
        find("Atur teks")
        xml = shell("cat /data/local/tmp/library.xml")
        current = next(n.get("text") for n in ET.fromstring(xml).iter("node") if n.get("text") in labels)
        original = current
        for target in labels + [original]:
            if target == current:
                continue
            tap(current)
            tap(target)
            find(target)
            restart()
            find("Atur teks")
            find(target)
            current = target
        print("All reader modes survived restart")
        return
    tap("Naskah")
    tap("Buat naskah")
    find("Pakai naskah", False)
    tap("Judul naskah")
    shell("input text " + title)
    if recovery:
        def sql(statement):
            return shell(f"run-as {package} sqlite3 databases/library.db " + shlex.quote(statement))

        find("Tersimpan")
        trigger = "fail_" + title
        sql(f"CREATE TRIGGER {trigger} BEFORE UPDATE ON scripts WHEN OLD.title='{title}' "
            "BEGIN SELECT RAISE(ABORT, 'test failure'); END;")
        try:
            tap("Ketik atau tempel naskah")
            shell("input text Local")
            find("Naskah belum tersimpan.")
            find("Pakai naskah", False)
        finally:
            sql(f"DROP TRIGGER {trigger}")
        tap("Coba lagi")
        find("Tersimpan")
        if sql(f"SELECT body FROM scripts WHERE title='{title}'") != "Local":
            raise AssertionError("Retry did not persist the draft")
        print("Retry passed")
        sql(f"UPDATE scripts SET revision=revision+1, body='Remote' WHERE title='{title}'")
        tap("Local")
        shell("input keyevent MOVE_END; input text Edit")
        find("Simpan salinan")
        window = shell("dumpsys window | grep mCurrentFocus")
        density = shell("wm density")
        old = density.split()[-1] if "Override" in density else "reset"
        try:
            shell("wm density " + str(int(density.split()[-1]) + 8))
            find("LocalEdit")
            if shell("dumpsys window | grep mCurrentFocus") == window:
                raise AssertionError("Editor window was not recreated")
            find("Versi lain sudah tersimpan.")
            find("Pakai naskah", False)
            find("Simpan salinan")
        finally:
            shell("wm density " + old)
        tap("Simpan salinan")
        find("Tersimpan")
        find("Pakai naskah")
        versions = sql(f"SELECT body FROM scripts WHERE title='{title}' ORDER BY body")
        if versions.splitlines() != ["LocalEdit", "Remote"]:
            raise AssertionError("Expected both revisions")
        tap("Kembali")
        remove(title)
        remove(title)
        print("Conflict recovery passed")
        return
    tap("Ketik atau tempel naskah")
    shell("input text " + body.replace(" ", "%s"))
    find("Tersimpan")
    restart()
    tap("Naskah")
    tap("Cari judul atau isi")
    shell("input text valley")
    tap(title)
    find(body)
    print("Draft survived restart")
    tap("Kosongkan")
    find("Pakai naskah", False)
    tap("Urungkan")
    tap("Pakai naskah")
    find(body)
    restart()
    find(body)
    print("Undo and selection survived restart")
    tap("Naskah")
    tap("Pilihan untuk " + title)
    tap("Gandakan")
    remove("Salinan " + title)
    tap(title)
    tap(title)
    shell("input keyevent MOVE_END; input text X; input keyevent BACK")
    if "ScriptActivity" in shell("dumpsys window | grep mCurrentFocus"):
        xml = shell("uiautomator dump /data/local/tmp/library.xml >/dev/null && cat /data/local/tmp/library.xml")
        if "Pakai naskah" in xml:
            shell("input keyevent BACK")
    find(title + "X")
    print("Duplicate, confirmed deletion and immediate Back passed")
    remove(title + "X")
    tap("Kamera")
    find("Mulai merekam")
    print("Library passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--adb", default="adb")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--recovery", action="store_true")
    mode.add_argument("--settings", action="store_true")
    args = parser.parse_args()
    exercise(args.adb, args.serial, args.recovery, args.settings)

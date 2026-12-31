"""Exercise the studio on the project's isolated Android emulators."""
import argparse
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "id.surya.bacam"


def check_drain(events):
    if "live accepted=" not in events or "PcmStats: buffers=" not in events:
        raise AssertionError("Expected live camera analysis and final buffer stats")
    if "live end fresh=true" not in events or "SpeechProbe: drained" not in events:
        raise AssertionError("Normal Stop did not drain the active speech stream")


def exercise(adb, serial, recovery=False, conflict=False, practice=False, english_take=False, tempo=False,
             large_library=False):
    package = PACKAGE + ".debug.live" if recovery or conflict or large_library else PACKAGE
    def shell(command):
        return subprocess.check_output([adb, "-s", serial, "shell", "-T", command],
                                       timeout=35).decode().strip()

    avd = "Bacam36" if practice else "Control"
    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop ro.boot.qemu.avd_name") != avd:
        raise RuntimeError("Use disposable " + avd)
    if shell("settings get global airplane_mode_on") != "1":
        raise RuntimeError("Enable airplane mode first")

    def bounds(label, enabled="true"):
        for _ in range(4):
            data = shell("uiautomator dump /data/local/tmp/bacam-check.xml >/dev/null && cat /data/local/tmp/bacam-check.xml")
            if not data.endswith("</hierarchy>"):
                continue
            for n in ET.fromstring(data).iter("node"):
                if n.get("package") == package and label in (n.get("text"), n.get("content-desc")):
                    left, top, right, bottom = map(int, re.findall(r"\d+", n.get("bounds")))
                    if right > left and bottom > top and n.get("enabled") == enabled:
                        return left, top, right, bottom
        raise AssertionError("Missing visible control " + label)

    def find(label, enabled="true"):
        left, top, right, bottom = bounds(label, enabled)
        return (left + right) // 2, (top + bottom) // 2

    def tap(label):
        x, y = find(label)
        shell(f"input tap {x} {y}")

    def launch():
        shell(f"am start -W -n {package}/id.surya.smartteleprompter.data.ReaderActivity")

    if practice or english_take or tempo:
        result = subprocess.check_output([adb, "-s", serial, "emu", "avd", "hostmicoff"], timeout=10)
        if result.strip() != b"OK" or shell("settings get global wifi_on") != "0":
            raise RuntimeError("Disable host input and Wi-Fi first")

    def listening():
        return "(running)" in shell("cmd appops get " + package + " RECORD_AUDIO")

    def remaining():
        nodes = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
        for n in nodes.iter("node"):
            match = re.fullmatch(r"Durasi (\d+):(\d+)", n.get("content-desc", ""))
            if n.get("package") == package and match:
                return int(match[1]) * 60 + int(match[2])
        raise AssertionError("Missing reading time")

    if large_library:
        def query(sql):
            return shell(f"run-as {package} sqlite3 databases/library.db " + shlex.quote(sql))

        shell(f"am force-stop {package}")
        original = query("SELECT count(*) FROM scripts")
        seed = "grid" + str(time.time_ns())
        scope = f"id LIKE '{seed}%'"
        assert query("SELECT count(*) FROM scripts WHERE " + scope) == "0"
        try:
            query(f"""WITH RECURSIVE nums(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM nums WHERE n<200)
                INSERT INTO scripts(id,title,body,tags,created,updated,revision,selected)
                SELECT '{seed}'||n,'Kontrol '||n,replace(hex(zeroblob(100)),'00','Baca dengan tenang. ')
                || CASE WHEN n=197 THEN 'PenutupZebra' ELSE '' END,
                CASE WHEN n=197 THEN 'Pagi,Siang,Malam' ELSE '' END,
                1900000000000+n,1900000000000+n,1,0 FROM nums""")
            assert query("SELECT count(*) FROM scripts WHERE " + scope) == "200"
            launch()
            shell(f"dumpsys gfxinfo {package} reset >/dev/null")
            tap("Skrip")
            started = time.monotonic()
            find("Kontrol 200")
            print("Grid visible including automation wait", round(time.monotonic() - started, 2))
            print(shell(f"dumpsys gfxinfo {package} | grep -E 'Janky frames|Total frames rendered|99th percentile'"))
            count = int(shell("dumpsys activity top | grep -c 'android.widget.TextView{'"))
            print("Attached TextViews", count)
            if not 1 <= count < 200:
                raise AssertionError("Expected only visible rows in the script list")
            shell("input swipe 360 910 360 350 400")
            time.sleep(1)
            def visible_titles():
                xml = shell("uiautomator dump /data/local/tmp/bacam-check.xml >/dev/null && cat /data/local/tmp/bacam-check.xml")
                return [n.get("text") for n in ET.fromstring(xml).iter("node")
                        if n.get("package") == package and n.get("text", "").startswith("Kontrol ")]

            scrolled = visible_titles()
            assert len(scrolled) >= 3 and "Kontrol 200" not in scrolled, scrolled
            target = scrolled[len(scrolled) // 2]
            tap("Pilihan untuk " + target)
            find("Ubah judul dan isi")
            find(target)
            tap("Ubah judul dan isi")
            find("Edit Skrip")
            tap("Kembali")
            find(target)
            assert visible_titles()[0] == scrolled[0]
            tap("Cari skrip")
            shell("input text 197")
            find("Kontrol 197")
            assert visible_titles() == ["Kontrol 197"]
            find("+1 tag")
            tap("Pilihan untuk Kontrol 197")
            find("Ubah judul dan isi")
            shell("input keyevent BACK")
            tap("Tutup pencarian")
            find("Kontrol 200")
            tap("Cari skrip")
            shell("input text penutupzebra")
            find("Kontrol 197")
            assert visible_titles() == ["Kontrol 197"]
            tap("Pilihan untuk Kontrol 197")
            tap("Ubah judul dan isi")
            find("Baca dengan tenang. " * 100 + "PenutupZebra")
            tap("Kembali")
            find("Kontrol 197")
            tap("Tutup pencarian")
            find("Kontrol 200")
            print("Large library, scroll, full-body search and filtered actions passed")
        finally:
            shell(f"am force-stop {package}")
            query("DELETE FROM scripts WHERE " + scope)
            assert query("SELECT count(*) FROM scripts") == original
        return
    launch()
    if tempo:
        tap("Tentang BACAM")
        find("Buka GitHub")
        if listening():
            raise AssertionError("About opened the microphone")
        tap("Tutup")
        find("Tentang BACAM")
        totals = []
        distances = []
        for rate in ("0,2", "3,0"):
            tap("Menu")
            tap("Dari awal")
            x, y = find("Putar")
            nodes = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
            bar = next(n for n in nodes.iter("node") if n.get("class") == "android.widget.SeekBar")
            left, top, right, bottom = map(int, re.findall(r"\d+", bar.get("bounds")))
            edge = left + 1 if rate == "0,2" else right - 1
            shell(f"input tap {edge} {(top + bottom) // 2}")
            reset = find(f"Kecepatan {rate}×. Kembali ke kecepatan normal")
            totals.append(remaining())
            if totals[-1] < 5:
                raise AssertionError("Select a longer synthetic Control script")
            shell(f"input tap {x} {y}")
            time.sleep(1)
            if listening():
                raise AssertionError("Tempo playback opened the microphone")
            time.sleep(1.5)
            shell(f"input tap {x} {y}")
            find("Putar")
            if remaining() >= totals[-1]:
                raise AssertionError("Playback did not advance")
            # Compare both paused positions on the same 1x scale.
            shell(f"input tap {reset[0]} {reset[1]}")
            find("Kecepatan 1,0×")
            paused = remaining()
            tap("Menu")
            tap("Dari awal")
            find("Putar")
            distances.append(remaining() - paused)
        print("Slow / fast durations and seconds advanced at 1x", totals, distances)
        if not (totals[0] > 12 * totals[1] and distances[1] > distances[0] + 2):
            raise AssertionError("Speed did not change scroll distance")
        print("Creator dialog, playback without mic, speed range and reset passed")
        return

    if english_take:
        find("Mode baca. Naskah Inggris")
        find("Rekam")
        pid = shell("pidof " + package)
        log = f"logcat -d --pid={int(pid)} -s SpeechProbe:I PcmStats:I"
        try:
            tap("Mulai mendengarkan")
            find("Siap bicara", "false")
            if not listening():
                raise AssertionError("Practice did not acquire the microphone")
            tap("Rekam")
            time.sleep(0.7)
            if listening():
                raise AssertionError("Practice microphone still active during countdown")
            time.sleep(4)
            stop = find("Hentikan rekaman")
            if not listening():
                raise AssertionError("Recorder did not acquire the microphone")
            before = shell(log)
            tap("Putar")
            time.sleep(4)
            shell(f"input tap {stop[0]} {stop[1]}")
            find("Rekam")
            if listening():
                raise AssertionError("Microphone still active after Stop")
            events = shell(log)
            if not events.startswith(before):
                raise AssertionError("Log rotated during this take")
            events = events[len(before):]
            print(events)
            check_drain(events)
            print("English practice, countdown, camera analysis and normal drain passed")
        finally:
            shell("input keyevent HOME")
        return

    if practice:
        find("Mode baca. Naskah Indonesia (uji)")
        find("Rekam")
        try:
            x, y = find("Mulai mendengarkan")
            shell(f"input tap {x} {y}")
            time.sleep(0.6)
            early = listening()
            find("Menyiapkan…", "false")
            early = listening() or early
            shell(f"input tap {x} {y}")
            if early:
                raise AssertionError("Microphone opened while the model was still loading")
            time.sleep(8)
            find("Mulai mendengarkan")
            if listening():
                raise AssertionError("Late model readiness reopened the microphone")
            print("Cancelled startup kept microphone off")
            tap("Mulai mendengarkan")
            deadline = time.monotonic() + 22
            while not listening() and time.monotonic() < deadline:
                time.sleep(0.3)
            find("Siap bicara", "false")
            if not listening():
                raise AssertionError("Ready without microphone input")
            tap("Rekam")
            find("Pilih mode untuk merekam")
            if listening():
                raise AssertionError("Practice still active at the recording gate")
            tap("BATAL")
            find("Mulai mendengarkan")
            print("Practice opened the microphone after preparation and released it before mode choice")
        finally:
            shell("input keyevent HOME")
        return

    title = "Studio" + str(time.time_ns())[-7:]
    tap("Skrip")
    tap("Buat naskah")
    find("Simpan", "false")
    tap("Judul naskah")
    shell("input text " + title)
    if recovery or conflict:
        def private(command):
            return shell(f"run-as {package} " + command)

        def sql(statement):
            return private("sqlite3 databases/library.db " + shlex.quote(statement))

        if conflict:
            tap("Ketik atau tempel naskah")
            shell("input text Awal")
            tap("Simpan")
            tap("Pilihan untuk " + title)
            tap("Ubah judul dan isi")
            tap("Awal")
            shell("input keyevent KEYCODE_MOVE_END; input text Baru")
            find("AwalBaru")
            row = f"FROM scripts WHERE title='{title}'"
            if sql("SELECT count(*) " + row) != "1":
                raise AssertionError("Expected a unique test row")
            sql(f"UPDATE scripts SET revision=revision+1, body='Lain' WHERE title='{title}' "
                "AND body='Awal' AND selected=0")
            tap("Simpan")
            find("Versi lain sudah tersimpan.")
            tap("Kosongkan")
            find("Simpan salinan", "false")
            tap("Urungkan")
            tap("AwalBaru")
            shell("input keyevent KEYCODE_MOVE_END; input text Lagi; sleep 1")
            find("Simpan salinan")
            if "AwalBaruLagi" not in private("cat shared_prefs/private_editor.xml"):
                raise AssertionError("Edits after a conflict must reach the private draft")
            tap("Simpan salinan")
            find("Buat naskah")
            if sql("SELECT body " + row + " ORDER BY body").splitlines() != ["AwalBaruLagi", "Lain"]:
                raise AssertionError("Save copy must preserve both versions")
            for _ in range(2):
                tap("Pilihan untuk " + title)
                tap("Hapus")
                tap("HAPUS")
                find("Buat naskah")
            print("Conflict blocked blank copy, preserved edits and saved both versions")
            return

        find("Draf tersimpan")
        tap("Ketik atau tempel naskah")
        mode = private("stat -c %a shared_prefs")
        if not re.fullmatch("[0-7]{3,4}", mode):
            raise RuntimeError("Unexpected debug preferences mode")
        try:
            private("chmod 500 shared_prefs")
            shell("input text Bandung")
            find("Draf belum tersimpan. Periksa ruang penyimpanan.")
        finally:
            private(f"chmod {mode} shared_prefs")
        tap("Coba lagi")
        check = f"SELECT count(*) FROM scripts WHERE title='{title}'"
        if sql(check) != "0":
            raise AssertionError("Draft retry committed an unconfirmed script")
        find("Draf tersimpan")
        print("Draft retry kept the editor open and Room unchanged")
        shell(f"am force-stop {package}")
        launch()
        tap("Skrip")
        tap("PULIHKAN")
        find("Bandung")
        find(title)
        # A rejected save must expose the error and retry even when the footer is offscreen.
        tap("Bandung")
        shell("input keyevent KEYCODE_MOVE_END")
        shell("input keyevent" + " KEYCODE_ENTER" * 24)
        shell("input text Akhir")
        body = "Bandung" + "\n" * 24 + "Akhir"
        find(body)
        trigger = "reject_" + title
        density = shell("wm density")
        original = density.split()[-1] if "Override" in density else "reset"

        def check_failed_save():
            find("Naskah belum tersimpan.")
            find("Coba lagi")
            visible = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
            if not any(n.get("text") == "Coba lagi" and n.get("focused") == "true"
                       and "Naskah belum tersimpan." in n.get("content-desc", "")
                       for n in visible.iter("node")):
                raise AssertionError("Retry must have focus and describe the failed Save")

        sql(f"CREATE TRIGGER {trigger} BEFORE INSERT ON scripts WHEN NEW.title='{title}' "
            "BEGIN SELECT RAISE(ABORT, 'fixture'); END;")
        try:
            tap("Simpan")
            check_failed_save()
            before = shell("dumpsys window | grep mCurrentFocus")
            shell("wm density " + str(int(density.split()[-1]) + 8))
            check_failed_save()
            find(body)
            if before == shell("dumpsys window | grep mCurrentFocus") or sql(check) != "0":
                raise AssertionError("Expected a recreated editor and no committed row")
        finally:
            sql(f"DROP TRIGGER {trigger}")
            shell("wm density " + original)
        tap("Coba lagi")
        find("Buat naskah")
        # Compare bytes because the sqlite3 shell can translate newlines to CRLF.
        if sql(check) != "1" or sql(f"SELECT hex(body) FROM scripts WHERE title='{title}'") != body.encode().hex().upper():
            raise AssertionError("Retry must write one exact copy")
        tap("Pilihan untuk " + title)
        tap("Hapus")
        tap("HAPUS")
        find("Buat naskah")
        print("Draft restored after restart, failed Save survived recreation, retry committed once")
        return
    tap("Kelola tag")
    tap("BUAT TAG")
    tap("Nama tag")
    tag = "Tag" + title[6:]
    shell("input text " + tag)
    tap("Hijau")
    tap("SIMPAN")
    tap("SELESAI")
    find(tag)
    tap("Ketik atau tempel naskah")
    body = "Pagi cerah di Bandung. " * 6 + "Akhir cerita."
    shell("input text " + body.replace(" ", "%s"))
    find("Draf tersimpan")
    shell(f"am force-stop {PACKAGE}")
    launch()
    tap("Skrip")
    tap("PULIHKAN")
    find(body)
    find(tag)
    shell("input keyevent BACK")
    find("Simpan perubahan?")
    rotation = shell("settings get system user_rotation")
    auto = shell("settings get system accelerometer_rotation")
    try:
        shell("settings put system accelerometer_rotation 0")
        shell("settings put system user_rotation 1")
        time.sleep(1)
        if 'rotation="1"' not in shell("uiautomator dump /data/local/tmp/bacam-check.xml >/dev/null && cat /data/local/tmp/bacam-check.xml"):
            raise AssertionError("Expected landscape on Control")
        find("Simpan perubahan?")
        tap("SIMPAN")
    finally:
        for key, value in (("user_rotation", rotation), ("accelerometer_rotation", auto)):
            shell(f"settings delete system {key}" if value == "null" else f"settings put system {key} {value}")
    find("Buat naskah")
    tap(tag)
    find(title)
    visible = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
    if sum(n.get("text") == title for n in visible.iter("node")) != 1:
        raise AssertionError("Expected one matching card after rotation at Save")
    tap(title)
    _, top, _, bottom = bounds(body)
    if top > bounds("Menu")[1] or bottom < bounds("Putar")[3]:
        raise AssertionError("Tempo must extend behind both toolbars")
    tap(body)
    try:
        _, expanded_top, _, expanded_bottom = bounds(body)
        if (expanded_top, expanded_bottom) != (top, bottom):
            raise AssertionError("Hiding controls must not resize the Tempo script")
        hidden = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
        if any(n.get("package") == package and n.get("class") == "android.widget.Button"
               for n in hidden.iter("node")):
            raise AssertionError("Hidden controls must leave the accessibility tree")
    finally:
        tap(body)
    find("Rekam")
    print("Full-height Tempo stayed in place through hide and restore")
    tap("Menu")
    find("Dari awal")
    menu = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
    if any(n.get("text") == "Rekaman" for n in menu.iter("node")):
        raise AssertionError("Personal Tempo still shows recording history")
    tap("Dari awal")
    # UIAutomator waits for an idle screen and can miss the entire scroll.
    x, y = find("Putar")
    initial = remaining()
    shell(f"input tap {x} {y}")
    time.sleep(2)
    shell(f"input tap {x} {y}")
    find("Putar")
    if not 0 < remaining() < initial:
        raise AssertionError("Reading duration did not follow the script")
    # Leaving for a player can recreate the reader after the last line.
    tap("Putar")
    time.sleep(remaining() + 1)
    find("Baca ulang")
    shell("input keyevent HOME")
    time.sleep(1)
    shell(f"am force-stop {PACKAGE}")
    launch()
    x, y = find("Baca ulang")
    if remaining() != 0:
        raise AssertionError("Restored reader did not start at the end")
    shell(f"input tap {x} {y}")
    # Like the first play above, allow a delayed first frame and a full timer tick.
    time.sleep(2)
    shell(f"input tap {x} {y}")
    find("Putar")
    replay = remaining()
    print("Remaining seconds before reading and after replay", initial, replay)
    if not 0 < replay < initial:
        raise AssertionError("A single tap did not restart the completed script")
    print("One-tap replay after recreation passed")
    tap("Atur teks")
    find("Batal")
    shell("input keyevent BACK")
    tap("Skrip")
    find("Buat naskah")
    find("Impor")
    shell("input keyevent BACK")
    find("Putar")
    tap("Skrip")
    tap("Pilihan untuk " + title)
    tap("Hapus")
    find("Hapus skrip aktif?")
    tap("HAPUS")
    find("Buat naskah")
    shell("input keyevent BACK")
    find(body)
    shell(f"am force-stop {PACKAGE}")
    launch()
    find("Pilih skrip")
    empty = ET.fromstring(shell("cat /data/local/tmp/bacam-check.xml"))
    buttons = [n for n in empty.iter("node") if n.get("package") == package]
    create = next(n for n in buttons if n.get("text") == "Buat naskah")
    bottom = int(re.findall(r"\d+", create.get("bounds"))[-1])
    for node in buttons:
        if node.get("class") == "android.widget.TextView" and node.get("text"):
            top = int(re.findall(r"\d+", node.get("bounds"))[1])
            if top < bottom:
                raise AssertionError("Camera status overlaps empty reader actions")
    find("Buat naskah")
    find("Impor")
    find("Rekam")
    tap("Skrip")
    tap("Cari skrip")
    tap("Cari judul atau isi")
    shell("input text " + title)
    find("Naskah tidak ditemukan")
    tap("Tutup pencarian")
    find("Cari skrip")
    shell("input keyevent BACK")
    print("Offline draft recovery, rotation at save, selection, playback controls, settings, active deletion and restart passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--adb", default=".sdk/platform-tools/adb.exe")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--large-library", action="store_true", help="Check 200 synthetic scripts on Control debug.live")
    mode.add_argument("--tempo", action="store_true", help="Check the personal build on Control with a long synthetic script selected")
    mode.add_argument("--recovery", action="store_true", help="Inject write failures on disposable debug.live only")
    mode.add_argument("--conflict", action="store_true", help="Advance a generated row's revision on disposable debug.live")
    mode.add_argument("--practice", action="store_true", help="Check signed Indonesian practice on offline Bacam36")
    mode.add_argument("--english-take", action="store_true", help="Record a silent test take on signed Control")
    args = parser.parse_args()
    exercise(args.adb, args.serial, args.recovery, args.conflict, args.practice, args.english_take, args.tempo,
             args.large_library)

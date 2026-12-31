"""Exercise the checked-in Room schema and DAO SQL on host SQLite."""
import json
import re
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "id.surya.smartteleprompter.data"
SCHEMA = ROOT / "app/schemas" / (PACKAGE + ".ScriptDatabase") / "1.json"
DAO = ROOT / "experiment/library/java" / PACKAGE.replace(".", "/") / "ScriptDatabase.java"


class LibraryTest(unittest.TestCase):
    def queries(self):
        queries = {}
        for expression, method in re.findall(
            r'@Query\((.*?")\)\s+\S+ (\w+)\(', DAO.read_text(encoding="utf-8"), re.S
        ):
            queries[method] = "".join(re.findall(r'"([^"]*)"', expression))
        return queries

    def test_backup_order_limit_and_tag_only_writes(self):
        entity = json.loads(SCHEMA.with_name("2.json").read_text())["database"]["entities"][0]
        q = self.queries()
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(entity["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
            db.executemany("INSERT INTO scripts VALUES (?,?,?,?,?,?,?,?)", [
                ("b", "B", "B" * 100000, "Pagi,Siang", 3, 1, 5, 1),
                ("a", "A", "A" * 100000, "Pagi", 4, 1, 5, 0),
                ("c", "C", "Tanpa tag", "", 1, 1, 2, 0)])
            db.commit()
            updates = dict(id="b", expected=3, tags="Siang", updated=9)
            def authorize(action, table, column, *_):
                if table == "scripts" and column in ("body", "title") and action in (
                    sqlite3.SQLITE_READ, sqlite3.SQLITE_UPDATE
                ):
                    return sqlite3.SQLITE_DENY
                return sqlite3.SQLITE_OK
            db.set_authorizer(authorize)
            self.assertEqual(db.execute(q["backupRevisions"], {"limit": 1001}).fetchall(),
                             [("a", 4), ("b", 3), ("c", 1)])
            self.assertCountEqual(db.execute(q["tagged"]).fetchall(),
                                  [("a", "Pagi", 4), ("b", "Pagi,Siang", 3)])
            self.assertEqual(db.execute(q["editTags"], dict(id="a", expected=4, tags="", updated=9)).rowcount, 1)
            self.assertEqual(db.execute(q["editTags"], updates).rowcount, 1)
            self.assertEqual(db.execute(q["editTags"], updates).rowcount, 0)
            db.rollback()
            self.assertCountEqual(db.execute(q["tagged"]).fetchall(),
                                  [("a", "Pagi", 4), ("b", "Pagi,Siang", 3)])
            self.assertEqual(db.execute(q["editTags"], updates).rowcount, 1)
            db.commit()
            db.set_authorizer(None)
            self.assertEqual(db.execute(q["byId"], {"id": "b"}).fetchone(),
                             ("b", "B", "B" * 100000, "Siang", 4, 1, 9, 1))
            db.executemany("INSERT INTO scripts VALUES (?, '', '', '', 1, 0, 0, 0)",
                           [(str(i),) for i in range(1000)])
            self.assertEqual(len(db.execute(q["backupRevisions"], {"limit": 1001}).fetchall()), 1001)

    def test_card_previews_are_bounded_and_full_text_is_preserved(self):
        entity = json.loads(SCHEMA.with_name("2.json").read_text())["database"]["entities"][0]
        queries = self.queries()
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(entity["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
            body = "x" * 99994 + "AKHIR!"
            db.executemany("INSERT INTO scripts (id,title,body,revision,created,updated,selected) "
                           "VALUES (?, 'Title', ?, 1, 0, ?, 0)",
                           [(str(i), body, i) for i in range(200)])
            spaces = " \n\t\u00a0"
            rows = db.execute(queries["previews"], dict(spaces=spaces)).fetchall()
            self.assertEqual(len(rows), 200)
            self.assertEqual(sum(len(row[2]) for row in rows), 50000)
            self.assertEqual(rows[0][0], "199")
            self.assertEqual(db.execute(queries["byId"], dict(id="9")).fetchone()[2], body)
            matches = db.execute(queries["bodies"], dict(asciiKey="akhir!"))
            self.assertEqual(sum(text.endswith("AKHIR!") for _, text in matches), 200)
            db.execute("UPDATE scripts SET body=? WHERE id='199'", (spaces * 500 + "Halo" + spaces,))
            self.assertEqual(db.execute(queries["previews"], dict(spaces=spaces)).fetchone()[2], "Halo")

    def test_body_candidates_drop_ascii_misses_and_keep_unicode_for_kotlin(self):
        query = self.queries()["bodies"]
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute("CREATE TABLE scripts(id INTEGER PRIMARY KEY, body TEXT)")
            db.executemany("INSERT INTO scripts(body) VALUES (?)",
                           [("Kopi",), ("Kopi",), ("Susu",), ("A_%",)])
            def candidates(key):
                return {text for _, text in db.execute(query, dict(asciiKey=key))}
            self.assertEqual(candidates("kopi"), {"Kopi", "Kopi"})
            self.assertEqual(candidates("_%"), {"A_%", "Kopi"})
            self.assertEqual(len(candidates(None)), 4)

    def test_reader_loads_only_the_newest_selected_row_with_stable_ties(self):
        entity = json.loads(SCHEMA.with_name("2.json").read_text())["database"]["entities"][0]
        queries = self.queries()
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute(entity["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
            self.assertEqual(db.execute(queries["hasScripts"]).fetchone(), (0,))
            db.executemany("INSERT INTO scripts (id,title,body,revision,created,updated,selected) "
                           "VALUES (?, '', ?, 1, 0, ?, 0)",
                           [(str(i), "x" * 100000, i) for i in range(200)])
            self.assertEqual(db.execute(queries["hasScripts"]).fetchone(), (1,))
            self.assertEqual(db.execute(queries["selected"]).fetchall(), [])
            db.execute("UPDATE scripts SET selected=1 WHERE id IN ('1', '2', '3')")
            db.execute("UPDATE scripts SET updated=3 WHERE id='2'")
            rows = db.execute(queries["selected"]).fetchall()
            self.assertEqual([row[0] for row in rows], ["2"])
            self.assertEqual(len(rows[0][2]), 100000)

    def test_selection_and_stale_writes_after_reopen(self):
        entity = json.loads(SCHEMA.read_text())["database"]["entities"][0]
        queries = self.queries()

        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "library.db"
            with closing(sqlite3.connect(path)) as db, db:
                db.execute(entity["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
                db.executemany("INSERT INTO scripts VALUES (?, '', '', 1, 0, 0, 0)", [("a",), ("b",)])
                db.execute(queries["select"], dict(id="a", revision=1))
                migration = (ROOT / 'experiment/library/src/RoomScriptStore.kt').read_text()
                db.execute(re.search(r'db.execSQL\("([^"]+)"', migration).group(1))
                self.assertEqual(db.execute("SELECT tags FROM scripts").fetchall(), [("",), ("",)])
                edit = dict(tags="pagi", id="b", expected=1, title="Demo", body="Satu\nDua", updated=2)
                self.assertEqual(db.execute(queries["edit"], edit).rowcount, 1)

            with closing(sqlite3.connect(path)) as db, db:
                stale = dict(id="b", revision=1)
                for method in ("select", "delete"):
                    self.assertEqual(db.execute(queries[method], stale).rowcount, 0)
                edit["body"] = "stale"
                self.assertEqual(db.execute(queries["edit"], edit).rowcount, 0)
                db.execute("PRAGMA query_only = ON")
                edit.update(expected=2, body="failed")
                with self.assertRaisesRegex(sqlite3.OperationalError, "readonly"):
                    db.execute(queries["edit"], edit)
                db.execute("PRAGMA query_only = OFF")
                selected = "SELECT id, body, tags FROM scripts WHERE selected"
                self.assertEqual(db.execute(selected).fetchall(), [("a", "", "")])
                db.execute(queries["select"], dict(id="b", revision=2))
                self.assertEqual(db.execute(selected).fetchall(), [("b", "Satu\nDua", "pagi")])


if __name__ == "__main__":
    unittest.main()

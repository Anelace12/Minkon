"""Run the actual scoped SQLDelight statement against an isolated SQLite database."""
from pathlib import Path
import sqlite3
import unittest


class FileHistoryTest(unittest.TestCase):
    def test_pending_time_lookup_is_limited_to_requested_account_and_source(self):
        sql = (Path(__file__).resolve().parents[1] / "data/src/main/sqldelight/tachiyomi/data/history.sq").read_text()
        query = sql.split("readTimesForChapters:", 1)[1].split(";", 1)[0]
        # SQLDelight expands the collection into bound parameters.
        query = query.replace(":chapterUrls", "(:first, :second)")
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.executescript("""
            CREATE TABLE mangas(_id INTEGER PRIMARY KEY, source INTEGER);
            CREATE TABLE chapters(_id INTEGER PRIMARY KEY, manga_id INTEGER, url TEXT);
            CREATE TABLE history(chapter_id INTEGER, last_read INTEGER);
            INSERT INTO mangas VALUES(1, 7), (2, 8);
            INSERT INTO chapters VALUES(1, 1, 'komga://book/A/1'), (2, 1, 'komga://book/B/1'),
                                       (3, 2, 'komga://book/A/1'), (4, 1, 'komga://book/A/2');
            INSERT INTO history VALUES(1, 31), (2, 42), (3, 53), (4, 0);
        """)
        values = dict(sourceId=7, first="komga://book/A/1", second="komga://book/A/2")
        self.assertEqual(db.execute(query, values).fetchall(), [("komga://book/A/1", 31)])

    def test_reset_only_confirmed_rows_still_matching_the_file_history(self):
        sql = (Path(__file__).resolve().parents[1] / "data/src/main/sqldelight/tachiyomi/data/history.sq").read_text()
        query = sql.split("resetSourceHistoryEntry:", 1)[1].split(";", 1)[0]
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.executescript("""
            CREATE TABLE mangas(_id INTEGER PRIMARY KEY, source INTEGER);
            CREATE TABLE chapters(_id INTEGER PRIMARY KEY, manga_id INTEGER, last_page_read INTEGER);
            CREATE TABLE history(_id INTEGER PRIMARY KEY, chapter_id INTEGER, last_read INTEGER, time_read INTEGER);
            INSERT INTO mangas VALUES(1, 7), (2, 9);
            INSERT INTO chapters VALUES(31, 1, 8), (32, 1, 12), (33, 2, 5), (34, 1, 3), (35, 1, 7);
            INSERT INTO history VALUES(1, 31, 20, 12), (2, 32, 25, 16), (3, 33, 20, 24),
                                      (4, 34, 20, 1), (5, 35, 20, 8);
        """)
        # First is selected. Others are newer, another source, a reused row ID, and unselected.
        for row, chapter in [(1, 31), (2, 32), (3, 33), (4, 99)]:
            db.execute(query, dict(sourceId=7, historyId=row, chapterId=chapter, expectedLastRead=20))
        self.assertEqual(db.execute("SELECT last_read, time_read FROM history ORDER BY _id").fetchall(),
                         [(0, 12), (25, 16), (20, 24), (20, 1), (20, 8)])
        self.assertEqual(db.execute("SELECT last_page_read FROM chapters WHERE _id=31").fetchone(), (8,))


if __name__ == "__main__":
    unittest.main()

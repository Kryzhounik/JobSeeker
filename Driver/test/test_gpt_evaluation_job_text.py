"""Saved vacancy text lookup against a minimal disposable database."""

import sqlite3
import unittest
from db.gpt_evaluations import load_job_text


class LoadJobTextTest(unittest.TestCase):
    def setUp(self):
        self.connection = sqlite3.connect(":memory:")
        self.addCleanup(self.connection.close)
        self.connection.executescript("""
            CREATE TABLE jobs (id INTEGER PRIMARY KEY, source_job_ref INTEGER);
            CREATE TABLE source_job_texts (
                source_job_ref INTEGER PRIMARY KEY,
                readable_text TEXT
            );
            INSERT INTO jobs (id, source_job_ref) VALUES
                (31, 700), (32, 701), (33, 702), (34, 703), (35, 704);
        """)
        self.connection.executemany(
            "INSERT INTO source_job_texts VALUES (?, ?)",
            [(700, "text for another job"), (701, "Привет — Unicode ✓\n\nSecond line"),
             (702, None), (703, "   ")],
        )

    def test_joins_by_source_reference_and_returns_multiline_unicode_unchanged(self):
        self.assertEqual(load_job_text(self.connection, 32), "Привет — Unicode ✓\n\nSecond line")

    def test_missing_job_raises_value_error(self):
        with self.assertRaisesRegex(ValueError, "Job not found: 999"):
            load_job_text(self.connection, 999)

    def test_null_blank_and_missing_source_text_raise_value_error(self):
        for job_id in (33, 34, 35):
            with self.subTest(job_id=job_id):
                with self.assertRaises(ValueError):
                    load_job_text(self.connection, job_id)


if __name__ == "__main__":
    unittest.main()

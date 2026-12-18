from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import unittest

from Driver.db.migrate import migrate_database
from Driver.db.semantic_duplicates import load_history, save_decision


class SemanticDuplicateHistoryTest(unittest.TestCase):
    def test_history_window_readiness_company_scope_and_stable_order(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'jobs.sqlite'
            migrate_database(path)
            with closing(sqlite3.connect(path)) as connection:
                connection.execute('PRAGMA foreign_keys=ON')
                runs = [
                    ('current', '2026-01-15 12:00:00'),
                    ('boundary', '2026-01-08 12:00:00'),
                    ('older', '2026-01-08 11:59:59'),
                    ('same', '2026-01-15 12:00:00'),
                    ('future', '2026-01-15 12:00:01'),
                ]
                connection.executemany(
                    'INSERT INTO collection_runs(run_id, started_at, config_json) VALUES (?, ?, \'{}\')', runs)
                connection.executemany('INSERT INTO companies(id,name) VALUES (?,?)', [(1, 'One'), (2, 'Two')])

                def add_job(ident, run_id, status='SAVED', company=1, *, checked=0, duplicate=None, with_job=True):
                    connection.execute(
                        'INSERT INTO source_jobs(id,source,source_job_id,processing_status,collection_run_id,dedup_checked,semantic_duplicate_of) VALUES (?,\'linkedin\',?,?,?, ?, ?)',
                        (ident, str(ident), status, run_id, checked, duplicate))
                    connection.execute(
                        'INSERT INTO source_job_texts(source_job_ref,title,company_id,readable_text) VALUES (?,\'Java Engineer\',?,?)',
                        (ident, company, f'text-{ident}'))
                    if with_job:
                        connection.execute('INSERT INTO jobs(source_job_ref) VALUES (?)', (ident,))

                add_job(1, 'current', 'CLEANED', with_job=False)
                add_job(20, 'boundary', checked=0)
                add_job(10, 'boundary', checked=1)
                add_job(30, 'older')
                add_job(31, 'same')
                add_job(32, 'future')
                for ident, status in enumerate(('CLEANED', 'RELEVANT', 'ANALYZED', 'SCORED'), start=40):
                    add_job(ident, 'boundary', status, with_job=False)
                add_job(34, 'boundary', with_job=False)
                add_job(35, 'boundary', duplicate=20)
                add_job(36, 'boundary', company=2)
                add_job(37, 'current', 'SAVED')
                add_job(38, 'boundary', 'NONRELEVANT', with_job=False)
                connection.commit()

                history = load_history(connection, 'current')
                self.assertEqual([10, 20, 38], [row['id'] for row in history])
                self.assertTrue(all(set(row) == {'id', 'source', 'jobId', 'companyId', 'title', 'text', 'checked', 'duplicateOf'} for row in history))
                self.assertEqual((True, None), (history[0]['checked'], history[0]['duplicateOf']))
                with self.assertRaises(ValueError):
                    load_history(connection, 'missing')

    def test_decision_can_link_ready_historical_original_without_mutating_it(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'jobs.sqlite'
            migrate_database(path)
            with closing(sqlite3.connect(path)) as connection:
                connection.execute('PRAGMA foreign_keys=ON')
                connection.execute("INSERT INTO collection_runs(run_id,config_json) VALUES ('current','{}'),('past','{}')")
                connection.execute("INSERT INTO source_jobs(id,source,source_job_id,processing_status,collection_run_id) VALUES (1,'linkedin','old','SAVED','past'),(2,'linkedin','new','CLEANED','current')")
                connection.execute("""
                    INSERT INTO source_jobs(id,source,source_job_id,processing_status,collection_run_id,semantic_duplicate_of)
                    VALUES (3,'linkedin','unfinished','CLEANED','past',NULL),
                           (4,'linkedin','no-result','SAVED','past',NULL),
                           (5,'linkedin','rejected','NONRELEVANT','past',NULL),
                           (6,'linkedin','linked','SAVED','past',1)
                """)
                connection.execute("INSERT INTO jobs(source_job_ref) VALUES (1),(6)")
                connection.commit()
                save_decision(connection, 'current', 2, 1)
                self.assertEqual((1, 1), connection.execute(
                    'SELECT dedup_checked,semantic_duplicate_of FROM source_jobs WHERE id=2').fetchone())
                self.assertEqual((0, None), connection.execute(
                    'SELECT dedup_checked,semantic_duplicate_of FROM source_jobs WHERE id=1').fetchone())

                for original in (2, 3, 4, 6, 999):
                    with self.subTest(original=original), self.assertRaises(ValueError):
                        save_decision(connection, 'current', 2, original)
                self.assertEqual((1, 1), connection.execute(
                    'SELECT dedup_checked,semantic_duplicate_of FROM source_jobs WHERE id=2').fetchone())
                with self.assertRaises(ValueError):
                    save_decision(connection, 'current', 1, None)
                save_decision(connection, 'current', 2, 5)
                self.assertEqual((1, 5), connection.execute(
                    'SELECT dedup_checked,semantic_duplicate_of FROM source_jobs WHERE id=2').fetchone())
                self.assertEqual((0, None), connection.execute(
                    'SELECT dedup_checked,semantic_duplicate_of FROM source_jobs WHERE id=5').fetchone())


if __name__ == '__main__':
    unittest.main()

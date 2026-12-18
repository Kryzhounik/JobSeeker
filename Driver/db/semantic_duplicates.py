"""Saved collector snapshots and observational duplicate links."""
import sqlite3


def load_batch(connection: sqlite3.Connection, run_id: str) -> list[dict]:
    if connection.execute("SELECT 1 FROM collection_runs WHERE run_id = ?", (run_id,)).fetchone() is None:
        raise ValueError(f"Batch not found: {run_id}")
    rows = connection.execute("""
        SELECT s.id, s.source, s.source_job_id, t.company_id, t.title, t.readable_text, s.dedup_checked, s.semantic_duplicate_of
        FROM source_jobs s JOIN source_job_texts t ON t.source_job_ref = s.id
        WHERE s.collection_run_id = ?
          AND s.processing_status IN ('CLEANED','RELEVANT','NONRELEVANT','ANALYZED','SCORED','SAVED')
        ORDER BY s.id
    """, (run_id,)).fetchall()
    result = [dict(zip(('id', 'source', 'jobId', 'companyId', 'title', 'text', 'checked', 'duplicateOf'), row)) for row in rows]
    for vacancy in result:
        vacancy['checked'] = bool(vacancy['checked'])
    return result


def load_snapshot(connection: sqlite3.Connection, run_id: str, source: str, job_id: str) -> dict:
    row = connection.execute("""
        SELECT s.id, s.source, s.source_job_id, t.company_id, t.title, t.readable_text
        FROM source_jobs s JOIN source_job_texts t ON t.source_job_ref = s.id
        WHERE s.collection_run_id = ? AND s.source = ? AND s.source_job_id = ?
          AND s.processing_status = 'CLEANED'
    """, (run_id, source, job_id)).fetchone()
    if row is None:
        raise ValueError(f"Accepted vacancy snapshot missing: {source}:{job_id} in {run_id}")
    return dict(zip(('id', 'source', 'jobId', 'companyId', 'title', 'text'), row))


def load_history(connection: sqlite3.Connection, run_id: str) -> list[dict]:
    if connection.execute("SELECT 1 FROM collection_runs WHERE run_id = ?", (run_id,)).fetchone() is None:
        raise ValueError(f"Batch not found: {run_id}")
    rows = connection.execute("""
        SELECT s.id, s.source, s.source_job_id, t.company_id, t.title, t.readable_text,
               s.dedup_checked, s.semantic_duplicate_of
        FROM source_jobs s
        JOIN source_job_texts t ON t.source_job_ref = s.id
        JOIN collection_runs past ON past.run_id = s.collection_run_id
        JOIN collection_runs current ON current.run_id = ?
        WHERE s.collection_run_id <> current.run_id
          AND datetime(past.started_at) >= datetime(current.started_at, '-7 days')
          AND datetime(past.started_at) < datetime(current.started_at)
          AND s.semantic_duplicate_of IS NULL
          AND (s.processing_status = 'NONRELEVANT' OR (
              s.processing_status = 'SAVED'
              AND EXISTS (SELECT 1 FROM jobs WHERE source_job_ref = s.id)))
          AND EXISTS (
              SELECT 1 FROM source_jobs batch
              JOIN source_job_texts text ON text.source_job_ref = batch.id
              WHERE batch.collection_run_id = current.run_id AND text.company_id = t.company_id
                AND batch.processing_status IN ('CLEANED','RELEVANT','NONRELEVANT','ANALYZED','SCORED','SAVED'))
        ORDER BY s.id
    """, (run_id,)).fetchall()
    result = [dict(zip(('id', 'source', 'jobId', 'companyId', 'title', 'text', 'checked', 'duplicateOf'), row)) for row in rows]
    for vacancy in result:
        vacancy['checked'] = bool(vacancy['checked'])
    return result


def save_link(connection: sqlite3.Connection, run_id: str, duplicate_id: int, original_id: int) -> None:
    if duplicate_id == original_id:
        raise ValueError("Semantic duplicate cannot refer to itself")
    updated = connection.execute("""
        UPDATE source_jobs SET semantic_duplicate_of = ?
        WHERE id = ? AND collection_run_id = ?
          AND EXISTS (SELECT 1 FROM source_jobs WHERE id = ? AND collection_run_id = ?)
    """, (original_id, duplicate_id, run_id, original_id, run_id))
    if updated.rowcount != 1:
        raise ValueError("Both semantic duplicate records must belong to the current run")
    connection.commit()


def save_decision(connection: sqlite3.Connection, run_id: str,
                  vacancy_id: int, original_id: int | None) -> None:
    updated = connection.execute("""
        UPDATE source_jobs SET semantic_duplicate_of=?, dedup_checked=1
        WHERE id=? AND collection_run_id=? AND
          (? IS NULL OR (? <> id AND EXISTS (
            SELECT 1 FROM source_jobs original
            WHERE original.id=? AND original.semantic_duplicate_of IS NULL
              AND (original.collection_run_id=? OR original.processing_status='NONRELEVANT' OR (
                  original.processing_status='SAVED'
                  AND EXISTS (SELECT 1 FROM jobs WHERE source_job_ref=original.id))))))
    """, (original_id, vacancy_id, run_id, original_id, original_id, original_id, run_id))
    if updated.rowcount != 1:
        raise ValueError("Invalid deduplication decision or batch")
    connection.commit()

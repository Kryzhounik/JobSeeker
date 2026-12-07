"""Application records linked to persisted vacancies."""

from __future__ import annotations

import sqlite3
from collections.abc import Iterable


DEFAULT_APPLICATION_STATUSES = ("Applied", "Refused", "Confirmed")


def get_job_group(connection: sqlite3.Connection, job_id: int) -> list[int]:
    """Return the parent and its direct children as internal job IDs."""
    parent = connection.execute(
        "SELECT coalesce(source.semantic_duplicate_of, source.id) "
        "FROM jobs job JOIN source_jobs source ON source.id = job.source_job_ref "
        "WHERE job.id = ?",
        (job_id,),
    ).fetchone()
    if parent is None:
        return []
    rows = connection.execute(
        "SELECT job.id FROM jobs job "
        "JOIN source_jobs source ON source.id = job.source_job_ref "
        "WHERE source.id = ? OR source.semantic_duplicate_of = ?",
        (parent[0], parent[0]),
    ).fetchall()
    return [int(row[0]) for row in rows]


def update_job_status(connection: sqlite3.Connection, job_id: int, status: str) -> int:
    result = connection.execute(
        """
        UPDATE jobs SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?
        """,
        (status, job_id),
    )
    return int(result.rowcount)


def has_application_for_jobs(connection: sqlite3.Connection, job_ids: list[int]) -> bool:
    placeholders = ", ".join("?" for _ in job_ids)
    return connection.execute(
        f"SELECT 1 FROM applications WHERE job_id IN ({placeholders}) LIMIT 1",
        job_ids,
    ).fetchone() is not None


def create_for_job(connection: sqlite3.Connection, job_id: int, applied_at: str) -> None:
    connection.execute(
        "INSERT INTO applications (job_id, applied_at, status) VALUES (?, ?, 'Applied')",
        (job_id, applied_at),
    )


def create_for_source_urls(
    connection: sqlite3.Connection,
    source_urls: Iterable[str],
    applied_at: str,
) -> int:
    """Create one application per matching vacancy and return the inserted count."""
    urls = list(dict.fromkeys(url for url in source_urls if url))
    if not urls:
        return 0

    placeholders = ", ".join("?" for _url in urls)
    connection.execute(
        f"""
        INSERT OR IGNORE INTO applications (job_id, applied_at, status)
        SELECT job.id, ?, 'Applied'
        FROM jobs job
        JOIN source_job_texts text ON text.source_job_ref = job.source_job_ref
        WHERE text.source_url IN ({placeholders})
        """,
        [applied_at, *urls],
    )
    return int(connection.execute("SELECT changes()").fetchone()[0])


def list_application_statuses(connection: sqlite3.Connection) -> tuple[str, ...]:
    rows = connection.execute(
        """
        SELECT code
        FROM application_statuses
        ORDER BY sort_order, code COLLATE NOCASE
        """
    ).fetchall()
    statuses = tuple(str(row[0]) for row in rows if row[0])
    return statuses or DEFAULT_APPLICATION_STATUSES


def list_applications(connection: sqlite3.Connection) -> list[sqlite3.Row]:
    return list(
        connection.execute(
            """
            SELECT
                a.id,
                a.job_id,
                a.applied_at,
                a.status,
                text.source_url,
                text.title,
                c.id AS company_id,
                coalesce(c.name, '') AS company
            FROM applications a
            JOIN jobs j ON j.id = a.job_id
            LEFT JOIN source_job_texts text
                ON text.source_job_ref = j.source_job_ref
            LEFT JOIN companies c ON c.id = text.company_id
            ORDER BY date(a.applied_at) DESC, a.id DESC
            """
        )
    )


def update_status(
    connection: sqlite3.Connection,
    application_id: int,
    status: str,
) -> None:
    result = connection.execute(
        """
        UPDATE applications
        SET status = ?,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        (status, application_id),
    )
    if result.rowcount != 1:
        raise KeyError(f"Application not found: {application_id}")

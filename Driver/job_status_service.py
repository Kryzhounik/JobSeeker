"""Vacancy status changes and application accounting."""

from collections.abc import Iterable
import sqlite3

from db import applications


def update_job_status_by_ids(
    connection: sqlite3.Connection,
    job_ids: Iterable[int],
    status: str,
    applied_at: str,
) -> tuple[int, int]:
    """Applied covers the parent and its children, with one application per group.

    A new application belongs to the first selected vacancy in its group.
    Existing applications are retained without creating another.
    """
    updated = 0
    created = 0
    processed: set[int] = set()
    for job_id in job_ids:
        if job_id in processed:
            continue
        group = applications.get_job_group(connection, job_id) if status == "Applied" else [job_id]
        processed.update(group)
        for member_id in group:
            updated += applications.update_job_status(connection, member_id, status)
        if group and status == "Applied" and not applications.has_application_for_jobs(connection, group):
            applications.create_for_job(connection, job_id, applied_at)
            created += 1
    if updated == 0:
        raise KeyError("Selected jobs were not found.")
    return updated, created

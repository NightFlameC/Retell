from __future__ import annotations

import json
from dataclasses import dataclass
from uuid import UUID, uuid4

import psycopg
from minio import Minio

from .config import Settings
from .fixture import Chunk, Segment


class LeaseLost(RuntimeError):
    """The Worker no longer owns the lease and must not touch derived rows."""


@dataclass(frozen=True)
class ClaimedJob:
    id: UUID
    session_id: UUID
    attempt_count: int
    lease_token: UUID


@dataclass(frozen=True)
class AssetRef:
    id: UUID
    object_key: str
    content_type: str


class PostgresStore:
    """The Worker only writes transcript/chunk rows and intermediate job fields."""

    def __init__(self, db_url: str):
        self.db_url = db_url

    def claim_next(self, lease_owner: str, lease_seconds: int) -> ClaimedJob | None:
        token = uuid4()
        query = """
            WITH candidate AS (
                SELECT id FROM analysis_jobs
                WHERE (status = 'PENDING'
                       OR (status = 'RUNNING' AND lease_expires_at < now()))
                  AND attempt_count < max_attempts
                ORDER BY created_at
                FOR UPDATE SKIP LOCKED
                LIMIT 1
            )
            UPDATE analysis_jobs j
               SET status = 'RUNNING',
                   lease_owner = %s,
                   lease_token = %s,
                   lease_expires_at = now() + (%s * interval '1 second'),
                   attempt_count = attempt_count + 1,
                   progress = 0,
                   last_error_code = NULL,
                   last_error_message = NULL,
                   updated_at = now()
              FROM candidate
             WHERE j.id = candidate.id
            RETURNING j.id, j.session_id, j.attempt_count, j.lease_token
        """
        with psycopg.connect(self.db_url, autocommit=True) as conn:
            row = conn.execute(query, (lease_owner, token, lease_seconds)).fetchone()
            if row is None:
                return None
            return ClaimedJob(row[0], row[1], row[2], row[3])

    def inputs(self, job_id: UUID) -> list[AssetRef]:
        query = """
            SELECT a.id, a.object_key, a.content_type
              FROM analysis_job_assets ja
              JOIN assets a ON a.id = ja.asset_id
             WHERE ja.job_id = %s AND a.status = 'UPLOADED'
             ORDER BY a.created_at, a.id
        """
        with psycopg.connect(self.db_url) as conn:
            return [AssetRef(*row) for row in conn.execute(query, (job_id,)).fetchall()]

    def heartbeat(self, job_id: UUID, lease_token: UUID, lease_seconds: int, progress: int) -> bool:
        query = """
            UPDATE analysis_jobs
               SET lease_expires_at = now() + (%s * interval '1 second'),
                   progress = GREATEST(progress, %s),
                   updated_at = now()
             WHERE id = %s AND status = 'RUNNING' AND lease_token = %s
        """
        with psycopg.connect(self.db_url, autocommit=True) as conn:
            return conn.execute(query, (lease_seconds, progress, job_id, lease_token)).rowcount == 1

    def write_outputs(self, job_id: UUID, lease_token: UUID, asset_id: UUID,
                      segments: list[Segment], chunks: list[Chunk]) -> None:
        """Write outputs only while the same RUNNING attempt still owns the row lock.

        Checking the lease in the same transaction as the delete/insert closes the race where a
        stale Worker wakes after a new Worker reclaimed the job and overwrites its fresh output.
        """
        with psycopg.connect(self.db_url) as conn:
            with conn.transaction():
                owner = conn.execute(
                    "SELECT status::text, lease_token FROM analysis_jobs WHERE id = %s FOR UPDATE",
                    (job_id,),
                ).fetchone()
                if owner is None or owner[0] != "RUNNING" or owner[1] != lease_token:
                    raise LeaseLost("lease no longer owned")
                conn.execute("DELETE FROM transcript_segments WHERE job_id = %s", (job_id,))
                conn.execute("DELETE FROM knowledge_chunks WHERE job_id = %s", (job_id,))
                with conn.cursor() as cursor:
                    cursor.executemany(
                        """INSERT INTO transcript_segments
                           (id, job_id, asset_id, seq, start_ms, end_ms, text, confidence, created_at)
                           VALUES (%s, %s, %s, %s, %s, %s, %s, %s, now())""",
                        [(uuid4(), job_id, asset_id, s.seq, s.start_ms, s.end_ms, s.text, s.confidence)
                         for s in segments],
                    )
                    cursor.executemany(
                        """INSERT INTO knowledge_chunks
                           (id, job_id, asset_id, seq, text, source_refs, created_at)
                           VALUES (%s, %s, %s, %s, %s, %s, now())""",
                        [(uuid4(), job_id, asset_id, c.seq, c.text, json.dumps(c.source_refs, ensure_ascii=False))
                         for c in chunks],
                    )


class StorageReader:
    def __init__(self, settings: Settings):
        self.settings = settings
        self.client = Minio(settings.minio_endpoint, access_key=settings.minio_access_key,
                            secret_key=settings.minio_secret_key, secure=settings.minio_secure)

    def verify_readable(self, object_key: str) -> int:
        """Stream the uploaded object to prove the Worker can access it; never log its content."""
        response = self.client.get_object(self.settings.minio_bucket, object_key)
        size = 0
        try:
            for chunk in response.stream(1024 * 1024):
                size += len(chunk)
        finally:
            response.close()
            response.release_conn()
        if size <= 0:
            raise ValueError("uploaded object is empty")
        return size

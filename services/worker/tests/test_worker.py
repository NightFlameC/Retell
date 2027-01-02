from __future__ import annotations

from dataclasses import replace
from decimal import Decimal
from uuid import UUID, uuid4

from app.config import Settings
from app.fixture import build_chunks, build_segments
from app.store import AssetRef, ClaimedJob, LeaseLost
from app.worker import process_one


def settings() -> Settings:
    return Settings(
        db_url="unused", backend_url="http://unused", worker_token="unused",
        minio_endpoint="unused", minio_secure=False, minio_access_key="unused",
        minio_secret_key="unused", minio_bucket="unused",
        lease_seconds=60, heartbeat_seconds=3600, poll_seconds=0.01, lease_owner="test",
    )


class FakeStore:
    def __init__(self):
        self.jobs = []
        self.written = None
        self.alive = True
        self.asset_id = uuid4()

    def claim_next(self, lease_owner, lease_seconds):
        return ClaimedJob(uuid4(), uuid4(), 1, uuid4())

    def inputs(self, job_id):
        return [AssetRef(self.asset_id, "users/test.mp3", "audio/mpeg")]

    def heartbeat(self, job_id, lease_token, lease_seconds, progress):
        return self.alive

    def write_outputs(self, job_id, lease_token, asset_id, segments, chunks):
        self.written = (job_id, lease_token, asset_id, segments, chunks)


class FakeReader:
    def __init__(self, fail=False):
        self.fail = fail
        self.keys = []

    def verify_readable(self, object_key):
        self.keys.append(object_key)
        if self.fail:
            raise ConnectionError("storage unavailable")
        return 100


class FakeNotifier:
    def __init__(self):
        self.completed = []
        self.failed = []

    def complete(self, job_id, lease_token, attempt_count):
        self.completed.append((job_id, lease_token, attempt_count))

    def fail(self, job_id, lease_token, attempt_count, retryable, code, message):
        self.failed.append((job_id, retryable, code))


def test_fixture_is_ordered_and_nonempty():
    asset_id = uuid4()
    segments = build_segments(asset_id)
    chunks = build_chunks(asset_id)
    assert [s.seq for s in segments] == list(range(len(segments)))
    assert all(s.end_ms > s.start_ms and s.text for s in segments)
    assert all(Decimal(0) <= s.confidence <= Decimal(1) for s in segments)
    assert [c.seq for c in chunks] == list(range(len(chunks)))
    assert all(c.source_refs and c.text for c in chunks)


def test_processing_writes_intermediate_rows_then_calls_complete():
    job = ClaimedJob(uuid4(), uuid4(), 1, uuid4())
    store, reader, notifier = FakeStore(), FakeReader(), FakeNotifier()
    assert process_one(job, settings(), store, reader, notifier) is True
    assert reader.keys == ["users/test.mp3"]
    assert store.written is not None and store.written[0] == job.id
    assert store.written[1] == job.lease_token
    assert len(store.written[3]) == 4 and len(store.written[4]) == 3
    assert notifier.completed == [(job.id, job.lease_token, 1)]
    assert notifier.failed == []


def test_storage_error_reports_retryable_failure_without_writing_outputs():
    job = ClaimedJob(uuid4(), uuid4(), 1, uuid4())
    store, notifier = FakeStore(), FakeNotifier()
    assert process_one(job, settings(), store, FakeReader(fail=True), notifier) is False
    assert store.written is None
    assert notifier.completed == []
    assert notifier.failed == [(job.id, True, "MOCK_WORKER_ERROR")]


def test_lost_lease_stops_without_calling_backend():
    job = ClaimedJob(uuid4(), uuid4(), 1, uuid4())
    store, notifier = FakeStore(), FakeNotifier()
    store.alive = False
    assert process_one(job, settings(), store, FakeReader(), notifier) is False
    assert store.written is None
    assert notifier.completed == [] and notifier.failed == []


def test_lease_lost_during_output_write_does_not_report_terminal_state():
    job = ClaimedJob(uuid4(), uuid4(), 1, uuid4())
    store, notifier = FakeStore(), FakeNotifier()

    def reject(*args, **kwargs):
        raise LeaseLost("reclaimed by another worker")

    store.write_outputs = reject
    assert process_one(job, settings(), store, FakeReader(), notifier) is False
    assert notifier.completed == [] and notifier.failed == []

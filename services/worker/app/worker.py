from __future__ import annotations

import logging
import threading
from typing import Protocol

from .config import Settings
from .fixture import Chunk, Segment, build_chunks, build_segments
from .store import AssetRef, ClaimedJob, LeaseLost

log = logging.getLogger("retell.worker")


class JobStore(Protocol):
    def claim_next(self, lease_owner: str, lease_seconds: int) -> ClaimedJob | None: ...
    def inputs(self, job_id) -> list[AssetRef]: ...
    def heartbeat(self, job_id, lease_token, lease_seconds: int, progress: int) -> bool: ...
    def write_outputs(self, job_id, lease_token, asset_id, segments: list[Segment], chunks: list[Chunk]) -> None: ...


class ObjectReader(Protocol):
    def verify_readable(self, object_key: str) -> int: ...


class Notifier(Protocol):
    def complete(self, job_id, lease_token, attempt_count: int) -> None: ...
    def fail(self, job_id, lease_token, attempt_count: int, retryable: bool, code: str, message: str) -> None: ...


def process_one(job: ClaimedJob, settings: Settings, store: JobStore, reader: ObjectReader,
                notifier: Notifier) -> bool:
    """Process one claimed job. Terminal job state is always written by the backend."""
    stop = threading.Event()
    lost = threading.Event()
    progress = [5]

    def maintain_lease() -> None:
        while not stop.wait(settings.heartbeat_seconds):
            try:
                if not store.heartbeat(job.id, job.lease_token, settings.lease_seconds, progress[0]):
                    lost.set()
                    return
            except Exception:
                log.warning("heartbeat failed job=%s", job.id)
                lost.set()
                return

    thread = threading.Thread(target=maintain_lease, daemon=True, name=f"heartbeat-{str(job.id)[:8]}")
    thread.start()
    written = False
    try:
        inputs = store.inputs(job.id)
        if not inputs:
            raise ValueError("NO_UPLOADED_ASSETS")
        for item in inputs:
            reader.verify_readable(item.object_key)
            if lost.is_set():
                raise LeaseLost()
        progress[0] = 35
        if not store.heartbeat(job.id, job.lease_token, settings.lease_seconds, 35):
            raise LeaseLost()
        first_asset = inputs[0].id
        segments = build_segments(first_asset)
        chunks = build_chunks(first_asset)
        progress[0] = 70
        if lost.is_set():
            raise LeaseLost()
        store.write_outputs(job.id, job.lease_token, first_asset, segments, chunks)
        written = True
        progress[0] = 95
        if lost.is_set():
            raise LeaseLost()
        notifier.complete(job.id, job.lease_token, job.attempt_count)
        log.info("job=%s attempt=%s completed (mock=true)", job.id, job.attempt_count)
        return True
    except LeaseLost:
        log.warning("lease lost; stop without terminal write job=%s", job.id)
        return False
    except Exception as exc:
        if isinstance(exc, Exception) and exc.__class__.__name__ == "NotifyError" and written:
            log.warning("completion callback uncertain; let backend lease/retry decide job=%s", job.id)
            return False
        if lost.is_set():
            log.warning("lease lost during failure; no terminal write job=%s", job.id)
            return False
        retryable = not isinstance(exc, ValueError)
        log.warning("job=%s attempt=%s failed class=%s", job.id, job.attempt_count, exc.__class__.__name__)
        try:
            notifier.fail(job.id, job.lease_token, job.attempt_count, retryable,
                          "MOCK_WORKER_ERROR", "Mock Worker 处理失败，请检查输入对象与存储连接")
        except Exception:
            log.warning("failure callback failed; backend lease will decide job=%s", job.id)
        return False
    finally:
        stop.set()
        thread.join(timeout=1)


def run_forever(settings: Settings, store: JobStore, reader: ObjectReader, notifier: Notifier) -> None:
    failures = 0
    while True:
        try:
            job = store.claim_next(settings.lease_owner, settings.lease_seconds)
        except Exception as exc:
            failures += 1
            delay = min(30.0, settings.poll_seconds * (2 ** min(failures, 6)))
            log.warning("claim unavailable class=%s retry_in=%.1fs", exc.__class__.__name__, delay)
            threading.Event().wait(delay)
            continue
        if job is None:
            failures = 0
            threading.Event().wait(settings.poll_seconds)
            continue
        failures = 0
        try:
            process_one(job, settings, store, reader, notifier)
        except Exception as exc:
            # process_one normally contains its own failures; this is the last line of defence
            # so a transient bug does not permanently kill the queue consumer.
            log.warning("unexpected processing error class=%s job=%s", exc.__class__.__name__, job.id)
            threading.Event().wait(settings.poll_seconds)

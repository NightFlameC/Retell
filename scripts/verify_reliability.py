#!/usr/bin/env python3
"""Optional reliability check against the local demo database.

It simulates lease claims/expiry with direct SQL, so keep the Mock Worker stopped while it runs.
Never point this at production data. Requires the Worker's psycopg dependency.
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid

import psycopg

BASE = os.getenv("RETELL_BASE_URL", "http://127.0.0.1:5080/api/v1").rstrip("/")
SERVER_ROOT = BASE.removesuffix("/api/v1")
DATABASE_URL = os.getenv("DATABASE_URL", "postgresql://postgres@127.0.0.1:55432/retell")
WORKER_TOKEN = os.getenv("WORKER_TOKEN", "retell-local-worker-token-change-me")
SESSION_ID = "00000000-0000-4000-8000-000000000201"


def call(method, path, body=None, token=None, headers=None):
    h = {"Accept": "application/json"}
    if token:
        h["Authorization"] = f"Bearer {token}"
    if headers:
        h.update(headers)
    raw = json.dumps(body).encode() if body is not None else None
    if raw is not None:
        h.setdefault("Content-Type", "application/json")
    req = urllib.request.Request((SERVER_ROOT if path.startswith("/internal/") else BASE) + path,
                                 data=raw, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            return response.status, json.loads(response.read())
    except urllib.error.HTTPError as exc:
        return exc.code, json.loads(exc.read())


def must(status, expected, payload=None):
    if status != expected:
        raise AssertionError(f"expected HTTP {expected}, got {status}: {payload}")


def main():
    status, payload = call("POST", "/auth/login", {"email": "demo@retell.local", "password": "RetellDemo123!"})
    must(status, 200, payload)
    token = payload["data"]["accessToken"]
    status, payload = call("GET", f"/sessions/{SESSION_ID}/assets", token=token)
    must(status, 200, payload)
    assets = [a for a in payload["data"] if a["status"] == "UPLOADED"]
    if not assets:
        raise SystemExit("Run smoke.py or upload a demo asset first")
    asset_id = assets[0]["id"]

    def create():
        status, payload = call("POST", f"/sessions/{SESSION_ID}/analysis-jobs", {"assetIds": [asset_id]}, token)
        must(status, 200, payload)
        return payload["data"]["id"]

    def force_running(job_id, token_uuid, attempt, expiry_sql):
        with psycopg.connect(DATABASE_URL, autocommit=True) as conn:
            conn.execute(
                f"""UPDATE analysis_jobs SET status='RUNNING', lease_owner='reliability-test',
                    lease_token=%s, lease_expires_at={expiry_sql}, attempt_count=%s, updated_at=now()
                    WHERE id=%s""", (uuid.UUID(token_uuid), attempt, uuid.UUID(job_id)))

    def callback(job_id, lease, attempt, action="complete", retryable=True):
        return call("POST", f"/internal/v1/analysis-jobs/{job_id}/{action}",
                    {"leaseToken": lease, "attemptCount": attempt, "retryable": retryable,
                     "errorCode": "INJECTED_TEST_FAILURE", "errorMessage": "合成可靠性测试"},
                    headers={"X-Worker-Token": WORKER_TOKEN})

    job = create()
    lease = str(uuid.uuid4())
    force_running(job, lease, 1, "now() + interval '2 minutes'")
    status, payload = callback(job, str(uuid.uuid4()), 1)
    must(status, 409, payload)
    assert payload["error"]["code"] == "INVALID_LEASE"
    print("[ok] wrong lease is rejected")
    status, payload = callback(job, lease, 1)
    must(status, 409, payload)
    assert payload["error"]["code"] == "OUTPUT_MISSING"
    print("[ok] success cannot be reported without worker output")
    status, payload = callback(job, lease, 1, "fail", True)
    must(status, 200, payload)
    assert payload["data"]["status"] == "PENDING"
    print("[ok] retryable failure is returned to PENDING by backend")
    lease2 = str(uuid.uuid4())
    force_running(job, lease2, 2, "now() + interval '2 minutes'")
    status, payload = callback(job, lease2, 2, "fail", True)
    must(status, 200, payload)
    assert payload["data"]["status"] == "PENDING"
    lease3 = str(uuid.uuid4())
    force_running(job, lease3, 3, "now() + interval '2 minutes'")
    status, payload = callback(job, lease3, 3, "fail", True)
    must(status, 200, payload)
    assert payload["data"]["status"] == "FAILED" and payload["data"]["lastErrorCode"] == "INJECTED_TEST_FAILURE"
    print("[ok] retryable failure becomes FAILED on the last allowed attempt")

    job2 = create()
    lease4 = str(uuid.uuid4())
    force_running(job2, lease4, 3, "now() - interval '1 minute'")
    deadline = time.time() + 45
    state = None
    while time.time() < deadline:
        status, payload = call("GET", f"/analysis-jobs/{job2}", token=token)
        must(status, 200, payload)
        state = payload["data"]["status"]
        if state == "FAILED":
            break
        time.sleep(1)
    assert state == "FAILED", f"sweeper did not mark exhausted job failed: {state}"
    assert payload["data"]["lastErrorCode"] == "LEASE_EXPIRED"
    print("[ok] background sweeper marks exhausted expired lease FAILED")
    print("RELIABILITY PASSED")


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    main()

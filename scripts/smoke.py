#!/usr/bin/env python3
"""End-to-end API smoke for the Retell cloud MVP.

Requires the backend, PostgreSQL, MinIO, and the Mock Worker to be running.
Uses only synthetic bytes and randomized accounts; it never touches real data.
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
from typing import Any

BASE = os.getenv("RETELL_BASE_URL", "http://127.0.0.1:5080/api/v1").rstrip("/")
SERVER_ROOT = BASE.removesuffix("/api/v1")
TIMEOUT = float(os.getenv("RETELL_SMOKE_TIMEOUT", "25"))


class Failure(AssertionError):
    pass


def http(method: str, url: str, body: Any = None, token: str | None = None,
         headers: dict[str, str] | None = None) -> tuple[int, Any]:
    if not url.startswith("http"):
        url = (SERVER_ROOT if url.startswith("/internal/") else BASE) + url
    raw = None
    actual_headers = {"Accept": "application/json"}
    if token:
        actual_headers["Authorization"] = f"Bearer {token}"
    if headers:
        actual_headers.update(headers)
    if body is not None and not isinstance(body, (bytes, bytearray)):
        raw = json.dumps(body).encode("utf-8")
        actual_headers.setdefault("Content-Type", "application/json")
    else:
        raw = body
    request = urllib.request.Request(url, data=raw, method=method, headers=actual_headers)
    try:
        with urllib.request.urlopen(request, timeout=15) as response:
            data = response.read()
            try:
                return response.status, json.loads(data) if data else None
            except json.JSONDecodeError:
                return response.status, data
    except urllib.error.HTTPError as exc:
        data = exc.read()
        try:
            return exc.code, json.loads(data)
        except json.JSONDecodeError:
            return exc.code, data


def expect(status: int, expected: int, label: str) -> None:
    if status != expected:
        raise Failure(f"{label}: expected HTTP {expected}, got {status}")


def data(payload: Any) -> Any:
    if not isinstance(payload, dict) or "data" not in payload:
        raise Failure(f"unexpected response envelope: {payload!r}")
    return payload["data"]


def run() -> None:
    suffix = uuid.uuid4().hex[:8]
    password = f"Smoke-{uuid.uuid4().hex[:12]}!"
    status, health = http("GET", "/health")
    expect(status, 200, "health")
    if data(health)["status"] != "UP":
        raise Failure("health status is not UP")
    print("[ok] health")

    def account(name: str) -> tuple[str, str]:
        email = f"{name}-{suffix}@smoke.retell.local"
        status, payload = http("POST", "/auth/register", {
            "email": email, "password": password, "displayName": f"Smoke {name.upper()}",
        })
        expect(status, 201 if status == 201 else 200, f"register {name}")
        if status not in (200, 201):
            raise Failure(f"register {name} failed: {payload}")
        return data(payload)["accessToken"], email

    token_a, email_a = account("a")
    token_b, _ = account("b")
    print("[ok] register two isolated accounts")
    status, _ = http("GET", "/courses")
    expect(status, 401, "unauthenticated courses")

    status, created = http("POST", "/courses", {"name": f"冒烟课程 {suffix}", "description": "合成冒烟数据"}, token_a)
    if status not in (200, 201):
        raise Failure(f"create course: {status} {created}")
    course = data(created)
    status, created = http("POST", f"/courses/{course['id']}/sessions", {"title": "第 1 讲 冒烟测试", "location": "本地"}, token_a)
    if status not in (200, 201):
        raise Failure(f"create session: {status} {created}")
    session = data(created)
    status, _ = http("GET", f"/courses/{course['id']}", token=token_b)
    expect(status, 404, "cross-user course access")
    status, _ = http("GET", f"/sessions/{session['id']}", token=token_b)
    expect(status, 404, "cross-user session access")
    print("[ok] ownership isolation")

    status, bad = http("POST", f"/sessions/{session['id']}/assets/presign",
                       {"filename": "evil.exe", "contentType": "application/x-msdownload", "sizeBytes": 4}, token_a)
    expect(status, 400, "unsupported MIME")
    if bad["error"]["code"] != "UNSUPPORTED_FILE_TYPE":
        raise Failure("unsupported file did not return UNSUPPORTED_FILE_TYPE")

    content = (b"Retell synthetic demo audio. " * 80)
    status, ticket_payload = http("POST", f"/sessions/{session['id']}/assets/presign",
                                  {"filename": "smoke-lecture.mp3", "contentType": "audio/mpeg", "sizeBytes": len(content)}, token_a)
    if status not in (200, 201):
        raise Failure(f"presign: {status} {ticket_payload}")
    ticket = data(ticket_payload)
    asset_id = ticket["assetId"]
    status, payload = http("POST", f"/assets/{asset_id}/complete", token=token_a)
    expect(status, 400, "confirm before upload")
    if payload["error"]["code"] != "UPLOAD_NOT_FOUND":
        raise Failure("missing object did not return UPLOAD_NOT_FOUND")
    status, _ = http("PUT", ticket["uploadUrl"], content, headers=ticket["headers"])
    expect(status, 200, "presigned PUT")
    status, payload = http("POST", f"/assets/{asset_id}/complete", token=token_a)
    if status not in (200, 201) or data(payload)["status"] != "UPLOADED":
        raise Failure(f"asset confirmation failed: {status} {payload}")
    status, payload = http("POST", f"/assets/{asset_id}/complete", token=token_a)
    expect(status, 200, "idempotent confirmation")
    print("[ok] presign, direct upload, verification and idempotent confirmation")

    idem = f"smoke-{suffix}"
    headers = {"Idempotency-Key": idem}
    status, payload = http("POST", f"/sessions/{session['id']}/analysis-jobs", {"assetIds": [asset_id]}, token_a, headers)
    if status not in (200, 201):
        raise Failure(f"create job: {status} {payload}")
    job = data(payload)
    job_id = job["id"]
    deadline = time.time() + TIMEOUT
    while time.time() < deadline:
        status, payload = http("GET", f"/analysis-jobs/{job_id}", token=token_a)
        expect(status, 200, "poll job")
        job = data(payload)
        if job["status"] in ("SUCCEEDED", "FAILED"):
            break
        time.sleep(0.4)
    if job["status"] != "SUCCEEDED":
        raise Failure(f"job did not succeed: {job}")
    if job["mode"] != "MOCK" or job["progress"] != 100:
        raise Failure("completed job is not a 100% MOCK job")
    status, payload = http("POST", f"/sessions/{session['id']}/analysis-jobs", {"assetIds": [asset_id]}, token_a, headers)
    expect(status, 200, "idempotent job create")
    if data(payload)["id"] != job_id:
        raise Failure("duplicate request created a different job")
    print("[ok] lease -> worker -> backend terminal state and idempotent job creation")

    status, payload = http("GET", f"/sessions/{session['id']}/timeline", token=token_a)
    expect(status, 200, "timeline")
    timeline = data(payload)
    if len(timeline["segments"]) != 4 or timeline["provenance"] != "MOCK":
        raise Failure("unexpected timeline result")
    status, payload = http("GET", f"/sessions/{session['id']}/findings", token=token_a)
    expect(status, 200, "findings")
    findings = data(payload)
    if len(findings) != 3 or any(item["provenance"] != "MOCK" or not item["sourceRefs"] for item in findings):
        raise Failure("findings must be 3 MOCK cards with source references")
    status, payload = http("GET", f"/sessions/{session['id']}/recap", token=token_a)
    expect(status, 200, "recap")
    recap = data(payload)
    if recap["provenance"] != "MOCK" or len(recap["keyPoints"]) != 3:
        raise Failure("unexpected recap result")
    print("[ok] timeline, findings with sources, and recap are labelled MOCK")

    for path in (f"/sessions/{session['id']}/findings", f"/sessions/{session['id']}/recap",
                 f"/sessions/{session['id']}/analysis-jobs", f"/analysis-jobs/{job_id}"):
        status, _ = http("GET", path, token=token_b)
        expect(status, 404, f"cross-user read {path}")
    status, _ = http("POST", f"/internal/v1/analysis-jobs/{job_id}/complete",
                     {"leaseToken": str(uuid.uuid4()), "attemptCount": 1}, headers={"X-Worker-Token": "wrong"})
    expect(status, 401, "invalid worker token")
    print("[ok] result isolation and worker authentication")

    status, payload = http("DELETE", f"/courses/{course['id']}", token=token_a)
    expect(status, 200, "cleanup delete course")
    status, _ = http("GET", f"/courses/{course['id']}", token=token_a)
    expect(status, 404, "deleted course")
    print(f"[ok] cleanup; account={email_a}; job={job_id}")
    print("SMOKE PASSED")


if __name__ == "__main__":
    try:
        if hasattr(sys.stdout, "reconfigure"):
            sys.stdout.reconfigure(encoding="utf-8")
        run()
    except Failure as exc:
        print(f"SMOKE FAILED: {exc}", file=sys.stderr)
        sys.exit(1)
    except Exception as exc:
        print(f"SMOKE ERROR: {type(exc).__name__}: {exc}", file=sys.stderr)
        sys.exit(1)

#!/usr/bin/env python3
"""End-to-end smoke for the merged AI orchestration module (Mock LLM mode).

Requires backend + PostgreSQL + MinIO + Mock Worker. On a fresh demo database it first uploads
the synthetic WAV and generates the four-segment Mock classroom evidence used by retrieval.
No real DeepSeek key or network model call is used.
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

BASE = os.getenv("RETELL_BASE_URL", "http://127.0.0.1:5080/api/v1").rstrip("/")
DEMO_SESSION = "00000000-0000-4000-8000-000000000201"
ROOT = Path(__file__).resolve().parent.parent


def http(method: str, path: str, body=None, token: str | None = None,
         headers: dict[str, str] | None = None) -> tuple[int, str]:
    url = path if path.startswith("http") else BASE + path
    request_headers = {"Accept": "application/json"}
    if token:
        request_headers["Authorization"] = "Bearer " + token
    if headers:
        request_headers.update(headers)
    raw = None
    if isinstance(body, (bytes, bytearray)):
        raw = bytes(body)
    elif body is not None:
        raw = json.dumps(body).encode("utf-8")
        request_headers.setdefault("Content-Type", "application/json")
    req = urllib.request.Request(url, data=raw, method=method, headers=request_headers)
    try:
        with urllib.request.urlopen(req, timeout=35) as response:
            return response.status, response.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read().decode("utf-8", errors="replace")


def expect_status(status: int, wanted: int, label: str, raw: str) -> None:
    if status != wanted:
        raise AssertionError(f"{label}: expected HTTP {wanted}, got {status}: {raw[:500]}")


def ensure_evidence(token: str) -> None:
    status, raw = http("GET", f"/sessions/{DEMO_SESSION}/recap", token=token)
    if status == 200:
        return
    status, raw = http("GET", f"/sessions/{DEMO_SESSION}/assets", token=token)
    expect_status(status, 200, "list demo assets", raw)
    uploaded = [a for a in json.loads(raw)["data"] if a["status"] == "UPLOADED"]
    if not uploaded:
        content = (ROOT / "data/samples/demo_tone.wav").read_bytes()
        status, raw = http("POST", f"/sessions/{DEMO_SESSION}/assets/presign",
                           {"filename": "demo_tone.wav", "contentType": "audio/wav", "sizeBytes": len(content)}, token)
        expect_status(status, 200, "presign demo WAV", raw)
        ticket = json.loads(raw)["data"]
        status, raw = http("PUT", ticket["uploadUrl"], content, headers=ticket["headers"])
        expect_status(status, 200, "PUT demo WAV", raw)
        status, raw = http("POST", f"/assets/{ticket['assetId']}/complete", token=token)
        expect_status(status, 200, "complete demo WAV", raw)
        uploaded = [{"id": ticket["assetId"]}]
    status, raw = http("POST", f"/sessions/{DEMO_SESSION}/analysis-jobs",
                       {"assetIds": [a["id"] for a in uploaded]}, token,
                       {"Idempotency-Key": "ai-smoke-" + uuid.uuid4().hex})
    expect_status(status, 200, "create Mock analysis job", raw)
    job_id = json.loads(raw)["data"]["id"]
    deadline = time.time() + 30
    while time.time() < deadline:
        status, raw = http("GET", f"/analysis-jobs/{job_id}", token=token)
        expect_status(status, 200, "poll analysis job", raw)
        if json.loads(raw)["data"]["status"] == "SUCCEEDED":
            print("[ok] Mock evidence is ready")
            return
        time.sleep(0.4)
    raise AssertionError("Mock Worker did not finish demo job in time")


def run() -> None:
    status, raw = http("POST", "/auth/login", {"email": "demo@retell.local", "password": "RetellDemo123!"})
    expect_status(status, 200, "demo login", raw)
    token = json.loads(raw)["data"]["accessToken"]
    ensure_evidence(token)

    # 1. Evidence-grounded Q&A in JSON fallback mode.
    status, raw = http("POST", "/ai/qa?stream=false",
                       {"session_id": DEMO_SESSION, "question": "可导和连续有什么关系？", "knowledge_point_id": "kp-2"}, token)
    expect_status(status, 200, "AI QA", raw)
    qa = json.loads(raw)
    data = qa["data"]
    assert data["content"] and data.get("citations"), "QA should cite retrieved evidence"
    assert data["unsupported"] is False
    assert qa.get("request_id"), "AI envelope should include request_id"
    print("[ok] JWT-authenticated QA uses persisted B evidence and returns citations")

    # 2. Teachback creation + 24h in-process idempotency, SSE turn, finish.
    key = "ai-tb-" + uuid.uuid4().hex
    create_body = {"session_id": DEMO_SESSION, "knowledge_point_id": "kp-1", "self_rating": 4}
    status, raw = http("POST", "/ai/teachback", create_body, token, {"Idempotency-Key": key})
    expect_status(status, 200, "create teachback", raw)
    teachback_id = json.loads(raw)["data"]["teachback_id"]
    status, raw = http("POST", "/ai/teachback", create_body, token, {"Idempotency-Key": key})
    expect_status(status, 200, "idempotent teachback", raw)
    assert json.loads(raw)["data"]["teachback_id"] == teachback_id
    status, raw = http("POST", f"/ai/teachback/{teachback_id}/turns",
                       {"content": "导数来自平均变化率的极限。可导一定连续，但连续不一定可导。",
                        "input_mode": "TEXT", "help_level": "AUTO"}, token, {"Accept": "text/event-stream"})
    expect_status(status, 200, "teachback turn SSE", raw)
    assert "event:delta" in raw and "event:done" in raw, "SSE stream should include delta and done events"
    status, raw = http("POST", f"/ai/teachback/{teachback_id}/finish", {}, token)
    expect_status(status, 200, "finish teachback", raw)
    assert json.loads(raw)["data"]["status"] == "COMPLETED"
    print("[ok] teachback: create, idempotency, SSE turn, finish")

    # 3. Generate a question, make sure the public response hides answer/rubric, then attempt it.
    status, raw = http("POST", "/ai/questions/generate",
                       {"session_id": DEMO_SESSION, "knowledge_point_id": "kp-1", "count": 1,
                        "type": "AUTO", "difficulty": "MEDIUM"}, token,
                       {"Idempotency-Key": "ai-q-" + uuid.uuid4().hex})
    expect_status(status, 200, "generate question", raw)
    question = json.loads(raw)["data"]["questions"][0]
    assert "answer" not in question and "rubric" not in question, "public question must not leak answer"
    assert question.get("citations"), "question should be grounded in retrieved evidence"
    status, raw = http("POST", "/ai/attempts",
                       {"question_id": question["id"], "answer": "导数描述瞬时变化率。", "help_level": "L0"},
                       token, {"Idempotency-Key": "ai-a-" + uuid.uuid4().hex})
    expect_status(status, 200, "submit attempt", raw)
    attempt = json.loads(raw)["data"]
    assert attempt["result"] in ("CORRECT", "PARTIAL", "INCORRECT", "UNCERTAIN")
    assert attempt["mastery"]["knowledge_point_id"] == "kp-1"
    print("[ok] quiz generation hides answers; attempt + mastery response work")

    # 4. Another authenticated user cannot attach to the demo session.
    suffix = uuid.uuid4().hex[:8]
    status, raw = http("POST", "/auth/register",
                       {"email": f"ai-outside-{suffix}@smoke.retell.local",
                        "password": "AI-Outside-" + uuid.uuid4().hex[:12] + "!", "displayName": "AI Outside"})
    expect_status(status, 200, "register outsider", raw)
    outsider = json.loads(raw)["data"]["accessToken"]
    status, raw = http("POST", "/ai/qa?stream=false",
                       {"session_id": DEMO_SESSION, "question": "可导和连续有什么关系？"}, outsider)
    expect_status(status, 404, "AI cross-user isolation", raw)
    assert json.loads(raw)["error"]["code"] == "NOT_FOUND"
    print("[ok] AI resources keep course ownership isolation")
    print("AI SMOKE PASSED")


if __name__ == "__main__":
    try:
        if hasattr(sys.stdout, "reconfigure"):
            sys.stdout.reconfigure(encoding="utf-8")
        run()
    except Exception as exc:
        print(f"AI SMOKE FAILED: {type(exc).__name__}: {exc}", file=sys.stderr)
        sys.exit(1)

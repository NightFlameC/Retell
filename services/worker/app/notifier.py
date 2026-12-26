from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
from uuid import UUID


class NotifyError(RuntimeError):
    pass


class BackendNotifier:
    def __init__(self, backend_url: str, worker_token: str, attempts: int = 3):
        self.backend_url = backend_url.rstrip("/")
        self.worker_token = worker_token
        self.attempts = attempts

    def complete(self, job_id: UUID, lease_token: UUID, attempt_count: int) -> None:
        self._post(f"/internal/v1/analysis-jobs/{job_id}/complete",
                   {"leaseToken": str(lease_token), "attemptCount": attempt_count})

    def fail(self, job_id: UUID, lease_token: UUID, attempt_count: int, retryable: bool,
             code: str, message: str) -> None:
        self._post(f"/internal/v1/analysis-jobs/{job_id}/fail",
                   {"leaseToken": str(lease_token), "attemptCount": attempt_count,
                    "retryable": retryable, "errorCode": code, "errorMessage": message})

    def _post(self, path: str, body: dict) -> None:
        data = json.dumps(body).encode("utf-8")
        request = urllib.request.Request(
            self.backend_url + path, data=data, method="POST",
            headers={"Content-Type": "application/json", "X-Worker-Token": self.worker_token},
        )
        last: Exception | None = None
        for number in range(self.attempts):
            try:
                with urllib.request.urlopen(request, timeout=10) as response:
                    response.read()
                    if 200 <= response.status < 300:
                        return
                    last = NotifyError(f"backend returned {response.status}")
            except urllib.error.HTTPError as exc:
                last = NotifyError(f"backend returned {exc.code}")
                if 400 <= exc.code < 500 and exc.code != 429:
                    break
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                last = exc
            if number + 1 < self.attempts:
                time.sleep(0.5 * (2 ** number))
        raise NotifyError("backend callback failed") from last

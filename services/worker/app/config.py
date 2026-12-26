from __future__ import annotations

import os
import socket
import uuid
from dataclasses import dataclass
from urllib.parse import urlparse


@dataclass(frozen=True)
class Settings:
    db_url: str
    backend_url: str
    worker_token: str
    minio_endpoint: str
    minio_secure: bool
    minio_access_key: str
    minio_secret_key: str
    minio_bucket: str
    lease_seconds: int = 60
    heartbeat_seconds: float = 15
    poll_seconds: float = 0.5
    mock: bool = True
    lease_owner: str = ""

    @classmethod
    def from_env(cls) -> "Settings":
        endpoint = os.getenv("MINIO_ENDPOINT", "http://127.0.0.1:59000").strip()
        parsed = urlparse(endpoint if "://" in endpoint else "http://" + endpoint)
        return cls(
            db_url=os.getenv("DATABASE_URL", "postgresql://postgres@127.0.0.1:55432/retell"),
            backend_url=os.getenv("BACKEND_URL", "http://127.0.0.1:5080").rstrip("/"),
            worker_token=os.getenv("WORKER_TOKEN", "retell-local-worker-token-change-me"),
            minio_endpoint=parsed.netloc or endpoint,
            minio_secure=parsed.scheme == "https",
            minio_access_key=os.getenv("MINIO_ACCESS_KEY", "retellminio"),
            minio_secret_key=os.getenv("MINIO_SECRET_KEY", "retellminio123"),
            minio_bucket=os.getenv("MINIO_BUCKET", "retell-private"),
            lease_seconds=int(os.getenv("WORKER_LEASE_SECONDS", "60")),
            heartbeat_seconds=float(os.getenv("WORKER_HEARTBEAT_SECONDS", "15")),
            poll_seconds=float(os.getenv("WORKER_POLL_SECONDS", "0.5")),
            mock=os.getenv("MOCK_WORKER", "true").lower() == "true",
            lease_owner=os.getenv(
                "WORKER_ID", f"{socket.gethostname()}:{os.getpid()}:{str(uuid.uuid4())[:8]}"
            ),
        )

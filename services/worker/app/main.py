from __future__ import annotations

import logging

from .config import Settings
from .notifier import BackendNotifier
from .store import PostgresStore, StorageReader
from .worker import run_forever


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    settings = Settings.from_env()
    if not settings.mock:
        raise SystemExit("Only MOCK_WORKER=true is implemented in this MVP; real ASR/OCR is not included.")
    logging.getLogger("retell.worker").info("Mock Worker started owner=%s", settings.lease_owner)
    run_forever(settings, PostgresStore(settings.db_url), StorageReader(settings),
                BackendNotifier(settings.backend_url, settings.worker_token))


if __name__ == "__main__":
    main()

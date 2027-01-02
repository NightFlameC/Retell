.PHONY: up down logs reset smoke ai-smoke test backend-test worker-test web-build

up:
	docker compose up -d --build

down:
	docker compose down

logs:
	docker compose logs -f --tail=100

reset:
	docker compose down -v

smoke:
	python scripts/smoke.py

ai-smoke:
	python scripts/ai_smoke.py

backend-test:
	cd services/backend && mvn test

worker-test:
	cd services/worker && python -m pytest -q

web-build:
	cd apps/web && pnpm build

test: backend-test worker-test web-build

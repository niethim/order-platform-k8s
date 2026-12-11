# order-platform-k8s

Single-repository Kubernetes, GitOps, Kafka, and observability capstone implementing an **Order & Inventory Fulfillment Saga** (`edge-gateway`, `order-service`, `inventory-service`) with **Transactional Outbox**, **GitHub Actions + GHCR digest promotion**, **Flux v2**, **Strimzi Kafka**, and **Prometheus / Loki / Fluent Bit / Tempo / OpenTelemetry**.

Repository: [`https://github.com/niethim/order-platform-k8s`](https://github.com/niethim/order-platform-k8s)

## Architecture

| Service | Role | Kafka | Database |
| :--- | :--- | :--- | :--- |
| `edge-gateway` | Routes `/api/orders/**` and `/api/inventory/**`, verifies HS256 JWT, strips client identity headers, injects `X-Customer-Id` / `X-Customer-Email` | — | — |
| `order-service` | `POST /api/orders` (`202`, `Idempotency-Key`), `GET /api/orders/**`. Writes `orders` + `outbox_events` atomically; completes saga on inventory events (`@Version`) | Produces `<env>.order-events.v1`; consumes `<env>.inventory-events.v1` (+ `.dlt`) | `orders_db` |
| `inventory-service` | `PUT/GET /api/inventory/{sku}`. Deduplicates via `processed_events`, reserves stock atomically (`available_qty >= quantity`), emits result via outbox | Consumes `<env>.order-events.v1` (+ `.dlt`); produces `<env>.inventory-events.v1` | `inventory_db` |

## Repository Layout

```text
.github/workflows/   # ci.yml (PR/main/tags), service.yml (test/build/trivy), promote-staging.yml, promote-prod.yml
ci/scripts/          # promote.sh (updates gitops/apps/<env>/*.yaml with [skip ci])
services/            # edge_gateway/, order_service/, inventory_service/
gitops/              # bootstrap/, clusters/local/, infrastructure/, charts/, apps/{staging,prod}/
loadtest/            # k6 end-to-end saga & idempotency burst scenario
docs/                # runbook-rollback.md, game-days.md
agent-docs/          # SPEC.md, PLAN.md, TEST_PLAN.md, TEST_REPORT.md, PRODUCTION_READINESS.md
```

## Running Tests Locally

Requirements: JDK 25, Podman (rootless socket active) or Docker.

```bash
export DOCKER_HOST=unix:///run/user/$(id -u)/podman/podman.sock
export TESTCONTAINERS_RYUK_DISABLED=true

for svc in edge_gateway order_service inventory_service; do
  (cd services/$svc && ./mvnw -B verify)
done
```

## Running the Local Stack

```bash
podman compose up -d
# Start services in separate terminals (with JWT_SECRET >= 32 bytes):
#   order_service (SERVER_PORT=8081)
#   inventory_service (SERVER_PORT=8082)
#   edge_gateway (SERVER_PORT=8080, ORDER_SERVICE_URL=http://localhost:8081, INVENTORY_SERVICE_URL=http://localhost:8082)
k6 run loadtest/order-saga.js
```

## Bootstrapping `kind` + Flux GitOps

```bash
cp gitops/bootstrap/.env.example gitops/bootstrap/.env
# Fill GITHUB_TOKEN, GHCR_USER, GHCR_TOKEN, JWT_SECRET, ORDER_DB_PASSWORD, INVENTORY_DB_PASSWORD
./gitops/bootstrap/bootstrap.sh
```

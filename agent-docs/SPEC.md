# Specification: Order & Inventory Fulfillment Platform (Single-Repo v2)

## 1. Fast-Track Stage 1 Working Assumptions
Because the requirements and tech stack were aligned prior to invoking `/my-team-sdlc` ("just make a plan to implement into a one repo only"), Stage 1 advances on fast-track with these explicit assumptions:
1. **Single Monorepo Target:** All application source code, CI workflows, local compose setup, Helm charts, and Flux GitOps manifests live in **one GitHub repository**: `order-platform-k8s` (`/run/media/tienvm/WORK/UIT_AUTUMN2026-2027/order-platform-k8s`, `https://github.com/niethim/order-platform-k8s`).
2. **Same Core App/K8s Tech Stack, Adapted for GitHub:**
   - **Services:** Java 25, Spring Boot 4.2, Spring Cloud Gateway (WebMVC), Spring for Apache Kafka, Spring Data JPA + Flyway, PostgreSQL 16, Maven Wrapper (`./mvnw`), Testcontainers.
   - **CI/CD & Registry:** **GitHub Actions** (`.github/workflows/` with `workflow_call` reusable service workflow and `paths` filtering), **GHCR** (`ghcr.io/niethim/order-platform-k8s/<service>`), image build exporting `sha256` digest, Trivy vulnerability scan, `ci/scripts/promote.sh` (`sed` + `yq`), and manual `promote-prod` gated by tag `vX.Y.Z` / GitHub `prod` Environment approval.
   - **Cluster & GitOps:** 1-node `kind` cluster (Kubernetes 1.37), Flux v2 (`flux bootstrap github`, `Kustomization` with `wait: true`, `HelmRelease` with `driftDetection: enabled`), Strimzi Kafka (KRaft mode, `auto.create.topics.enable: false`, `.dlt` topics).
   - **Observability & Chaos:** `kube-prometheus-stack` (Prometheus, Alertmanager, Grafana), Loki, Fluent Bit, Tempo, OpenTelemetry Java agent (`opentelemetry-javaagent`), ECS JSON logs, RFC 9457 `application/problem+json`, `FAULT_ERROR_RATE`, `FAULT_CONSUMER_DELAY_MS`.
3. **Domain & Reliability Scope:** Business domain is an **Order & Inventory Fulfillment Saga** (`edge-gateway`, `order-service`, `inventory-service`) using the **Transactional Outbox** pattern to eliminate v1's dual-write limitation, plus a working `k6` load test, a Grafana dashboard ConfigMap, a rollback runbook (`docs/runbook-rollback.md`), Trivy image scanning, and `NetworkPolicy` isolation.
4. **Secret Handling:** Keeps v1's `bootstrap/bootstrap.sh` + `.env` (git-ignored) pattern for lab simplicity (no SOPS key management overhead unless requested later).

---

## 2. Workload Profile Scaling
- **Declared Profiles:** `Backend/API` + `GitOps/Infrastructure`
- **Applicable Stage 4–6 Checks:**
  - Unit & boundary tests (`>= 80%` coverage, skip-guard active).
  - Testcontainers integration tests (PostgreSQL 16 + Kafka) & WireMock gateway tests.
  - Probe verification (`/actuator/health/liveness`, `/actuator/health/readiness`), graceful shutdown (`SIGTERM` / `terminationGracePeriodSeconds: 40`).
  - Stateful API user journeys (`curl` / `k6`), chaos/game-day fault injection, Flux reconciliation & rollback.
- **Explicitly Skipped Checks:** Frontend/Browser UI 3-viewport audits and DevTools console checks (no web UI exists in this system).

---

## 3. Single-Repo Architecture & Loop-Free GitOps Flow

```text
order-platform-k8s/
├── .github/
│   └── workflows/
│       ├── ci.yml                   # PR / main / tag v* orchestrator; paths-ignore gitops/**
│       ├── service.yml              # Reusable workflow_call: test -> build (digest) -> trivy scan
│       ├── promote-staging.yml      # main: updates gitops/apps/staging/*.yaml [skip ci]
│       └── promote-prod.yml         # tag vX.Y.Z / environment: prod manual gate -> gitops/apps/prod/*.yaml [skip ci]
├── compose.yaml                     # Local Postgres 16 + Kafka KRaft
├── local/postgres-init.sql
├── docs/
│   ├── runbook-rollback.md          # Linked by PrometheusRule runbook_url
│   └── game-days.md                 # Chaos & rollback verification playbook
├── ci/
│   └── scripts/
│       ├── promote.sh               # Operates on gitops/apps/ in the SAME GitHub repo
│       └── github.com.known_hosts
├── services/
│   ├── edge_gateway/
│   ├── order_service/
│   └── inventory_service/
├── loadtest/
│   └── order-saga.js                # k6 end-to-end saga + idempotency burst scenario
└── gitops/
    ├── bootstrap/                   # kind-config.yaml, bootstrap.sh, .env.example, get-pods.sh
    ├── clusters/local/              # flux-system/, infrastructure.yaml, apps.yaml (path: ./gitops/...)
    ├── infrastructure/              # strimzi/, kafka/, monitoring/, monitoring-config/
    ├── charts/                      # springboot-services/ (with NetworkPolicy), db/
    └── apps/
        ├── staging/                 # 5 HelmReleases: edge-gateway, order-service, inventory-service, order-db, inventory-db
        └── prod/                    # 5 HelmReleases
```

### Single-Repo Loop Prevention Contract
When `ci/scripts/promote.sh` pushes updated digests to `gitops/apps/<env>/*.yaml` on `main` of the **same GitHub repository**:
1. The commit message includes `[skip ci]` (natively honored by GitHub Actions).
2. `.github/workflows/ci.yml` uses `paths-ignore: ['gitops/**', 'docs/**']` plus per-service path filters (`dorny/paths-filter` on `services/<dir>/**` and `.github/**`, `ci/**`) so GitOps commits never trigger builds.
3. Flux `GitRepository` watches `main` and reconciles `./gitops/clusters/local`, while `HelmRelease` charts resolve from `./gitops/charts/...`.

```mermaid
flowchart LR
    C["Client"] --> G["edge-gateway<br/>verify HS256 JWT<br/>strip & inject X-Customer-Id"]
    G -->|"/api/orders/**"| O["order-service"]
    G -->|"/api/inventory/**"| I["inventory-service"]
    O --> ODB[("orders_db<br/>orders + outbox_events")]
    I --> IDB[("inventory_db<br/>stock_items + processed_events + outbox_events")]
    O -->|"Outbox poller"| T1[["env.order-events.v1"]]
    T1 -->|"consume, idempotent"| I
    I -.->|"after 3 attempts"| DLT1[["env.order-events.v1.dlt"]]
    I -->|"Outbox poller"| T2[["env.inventory-events.v1"]]
    T2 -->|"consume, optimistic @Version"| O
    O -.->|"after 3 attempts"| DLT2[["env.inventory-events.v1.dlt"]]
```

---

## 4. Numbered Acceptance Criteria (ACs)

- **AC-1 (Edge Auth & Anti-Spoofing):** `edge-gateway` verifies HS256 Bearer JWTs (`JWT_SECRET >= 32` UTF-8 bytes) for `/api/orders/**` and `/api/inventory/**`, strips any client-supplied `X-Customer-Id` / `X-Customer-Email`, injects verified claims, and returns RFC 9457 `401`/`404`/`503`/`504` on auth or upstream failures.
- **AC-2 (Transactional Order + Outbox Atomicity):** `POST /api/orders` validates `Idempotency-Key` and payload, inserts `orders` (`PENDING`) and `outbox_events` (`OrderCreated`) in a single ACID transaction, and returns `202 Accepted`. Duplicate `Idempotency-Key` for the same customer returns the existing order without duplicating rows or outbox events.
- **AC-3 (Outbox Publishing & Trace Propagation):** `order-service` and `inventory-service` outbox pollers claim unpublished rows with `FOR UPDATE SKIP LOCKED`, publish to Kafka with `traceparent` header preserved, and mark `published_at`.
- **AC-4 (Idempotent Inventory Reservation):** `inventory-service` consumes `<env>.order-events.v1`, deduplicates via `processed_events(event_id)`, atomically decrements `stock_items.available_qty` when `available_qty >= quantity`, and emits `InventoryReserved` or `InventoryRejected` via its own outbox.
- **AC-5 (Saga Completion & Optimistic Locking):** `order-service` consumes `<env>.inventory-events.v1` and transitions `PENDING` orders to `CONFIRMED` or `REJECTED` using `@Version` optimistic locking.
- **AC-6 (Retry & DLT Routing):** Transient Kafka consumer errors retry 3 times (`1000ms` fixed backoff); exhausted retries and malformed events route to `<topic>.dlt` preserving partition key.
- **AC-7 (Single-Repo Loop-Free CI & Digest Promotion):** `.github/workflows/ci.yml` runs per-service `test` (fail on skipped tests) → `build` (GHCR `sha256` digest) → `scan` (Trivy `CRITICAL` gate) → `promote-staging` committing `<= 2` lines per HelmRelease in `gitops/apps/staging/` with `[skip ci]`. Tag `vX.Y.Z` triggers `promote-prod` gated by GitHub Environment (`prod`) manual approval.
- **AC-8 (Ordered Flux GitOps & Drift Correction):** `gitops/bootstrap/bootstrap.sh` creates `kind` cluster, namespaces, secrets (including `ghcr-registry` pull secret), and runs `flux bootstrap github --path=gitops/clusters/local`. Flux reconciles `strimzi-operator` → `kafka-cluster` + `monitoring` → `monitoring-config` + `apps-staging` (`:30080`) + `apps-prod` (`:30081`), reverting manual drift (`driftDetection: enabled`).
- **AC-9 (Network Isolation):** `NetworkPolicy` in `charts/springboot-services` restricts ingress to `order-service` and `inventory-service` on port `8080` so only `edge-gateway` and Prometheus (`monitoring`) can reach them.
- **AC-10 (Observability, Alerts & Runbook):** All services emit ECS JSON logs (`trace_id`, `span_id`, `service.name`, `service.version`, `service.environment`), OTLP traces to Tempo, `/actuator/prometheus` metrics, and `monitoring-config` provisions 5 PrometheusRules (including `OutboxBacklogHigh`), a Grafana dashboard ConfigMap, and `docs/runbook-rollback.md`.
- **AC-11 (Chaos / Game-Day Fault Injection):** `FAULT_ERROR_RATE` (`[0, 1]`) injects `500` on `/api/**` (never `/actuator/**`), and `FAULT_CONSUMER_DELAY_MS` (`>= 0`) delays Kafka consumption; invalid values fail startup.
- **AC-12 (Load & End-to-End Verification):** `loadtest/order-saga.js` (`k6`) executes order creation, duplicate idempotency burst, and eventual `CONFIRMED`/`REJECTED` polling against `http://localhost:30080`.

---

## 5. Frozen Contracts

### 5.1 Error Contract (All Services, RFC 9457)
All 4xx/5xx responses return `Content-Type: application/problem+json` with all 5 fields:
```json
{
  "type": "urn:problem:validation-error",
  "title": "Bad Request",
  "status": 400,
  "detail": "quantity must be between 1 and 100",
  "instance": "/api/orders"
}
```

### 5.2 HTTP Endpoints

#### `edge-gateway` (Port `8080`, NodePort `30080` staging / `30081` prod)
| Method & Path | Target | Auth | Headers In/Out | Status Codes |
| :--- | :--- | :--- | :--- | :--- |
| `POST /api/orders` | `order-service` | Bearer JWT (HS256) | Strip client `X-Customer-Id`, `X-Customer-Email`; inject from JWT `sub`, `email`; forward `Idempotency-Key` | Proxied + `401`, `500`, `503`, `504` |
| `GET /api/orders/{orderId}` | `order-service` | Bearer JWT (HS256) | Inject `X-Customer-Id` | Proxied + `401`, `500`, `503`, `504` |
| `GET /api/orders?page=0&size=20` | `order-service` | Bearer JWT (HS256) | Inject `X-Customer-Id` | Proxied + `401`, `500`, `503`, `504` |
| `PUT /api/inventory/{sku}` | `inventory-service` | Bearer JWT (HS256, `role=ADMIN` or valid JWT) | Inject `X-Customer-Id` | Proxied + `401`, `500`, `503`, `504` |
| `GET /api/inventory/{sku}` | `inventory-service` | Bearer JWT (HS256) | Inject `X-Customer-Id` | Proxied + `401`, `500`, `503`, `504` |
| `GET /actuator/health/{liveness,readiness}` | Local | Public | — | `200 {"status":"UP"}` |
| `GET /actuator/prometheus` | Local | Public | — | `200 text/plain` |
| Any other path | Local | — | — | `404 application/problem+json` |

*JWT Validation Rules:* `alg == HS256`, valid HMAC signature via `JWT_SECRET` (`>= 32` UTF-8 bytes), `iss == "capstone-auth"`, `exp >= now - 30s`, `iat <= now + 30s`, `sub` matches strict 36-char UUID.

#### `order-service` (Port `8080`)
- **`POST /api/orders`**
  - Required Headers: `X-Customer-Id` (36-char UUID; missing → `401`, malformed → `400`), `Idempotency-Key` (`1..64` chars `[A-Za-z0-9._-]`; missing/invalid → `400`).
  - Request JSON: `{"sku": "SKU-100", "quantity": 2}` (`sku`: `^[A-Z0-9-]{3,64}$`, `quantity`: `1..100`).
  - Response `202 Accepted` (or `200 OK` on idempotent replay with same payload; `409 Conflict` if same `Idempotency-Key` is reused with different `sku`/`quantity`):
    ```json
    {
      "orderId": "550e8400-e29b-41d4-a716-446655440000",
      "customerId": "11111111-1111-1111-1111-111111111111",
      "sku": "SKU-100",
      "quantity": 2,
      "status": "PENDING",
      "failureReason": null,
      "createdAt": "2026-12-11T05:30:00.123456Z",
      "updatedAt": "2026-12-11T05:30:00.123456Z"
    }
    ```
- **`GET /api/orders/{orderId}`**
  - Required Header: `X-Customer-Id`. Returns `200` (if owned by `X-Customer-Id`), `404` (if missing or owned by another customer), `400`/`401`.
- **`GET /api/orders?page=0&size=20`**
  - Required Header: `X-Customer-Id`. `page >= 0`, `1 <= size <= 100`. Sorted `created_at DESC, id ASC`. Returns `200` page JSON (`items`, `page`, `size`, `totalElements`, `totalPages`).

#### `inventory-service` (Port `8080`)
- **`PUT /api/inventory/{sku}`**
  - Required Header: `X-Customer-Id`. Path `sku`: `^[A-Z0-9-]{3,64}$`.
  - Request JSON: `{"availableQty": 50}` (`>= 0`, `<= 1000000`).
  - Response `200 OK`: `{"sku": "SKU-100", "availableQty": 50, "updatedAt": "2026-12-11T05:30:00.123456Z"}`.
- **`GET /api/inventory/{sku}`**
  - Required Header: `X-Customer-Id`. Returns `200 OK` or `404 Not Found`.

### 5.3 Kafka Event Contracts
Topics (3 partitions, 1d retention; `.dlt` 7d retention; `auto.create.topics.enable: false`):
1. **`${APP_ENV}.order-events.v1`** (partition key = `orderId`)
   ```json
   {
     "eventId": "uuid",
     "eventType": "OrderCreated",
     "version": 1,
     "occurredAt": "2026-12-11T05:30:00.123456Z",
     "orderId": "uuid",
     "customerId": "uuid",
     "sku": "SKU-100",
     "quantity": 2
   }
   ```
2. **`${APP_ENV}.inventory-events.v1`** (partition key = `orderId`)
   ```json
   {
     "eventId": "uuid",
     "eventType": "InventoryReserved",
     "version": 1,
     "occurredAt": "2026-12-11T05:30:00.250000Z",
     "orderId": "uuid",
     "sku": "SKU-100",
     "quantity": 2,
     "reason": null
   }
   ```
   (`eventType` is `"InventoryReserved"` or `"InventoryRejected"`, with `reason` populated on rejection, e.g. `"INSUFFICIENT_STOCK"` or `"SKU_NOT_FOUND"`).

### 5.4 Flyway Database Schemas

**`orders_db` (`order-service`):**
- `V1__create_orders_and_outbox.sql`:
  - `orders (id UUID PK, customer_id UUID NOT NULL, idempotency_key VARCHAR(64) NOT NULL, sku VARCHAR(64) NOT NULL, quantity INT NOT NULL CHECK (quantity > 0), status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','CONFIRMED','REJECTED')), failure_reason VARCHAR(200), version BIGINT NOT NULL DEFAULT 0, created_at TIMESTAMPTZ NOT NULL, updated_at TIMESTAMPTZ NOT NULL, CONSTRAINT uq_orders_customer_idem UNIQUE (customer_id, idempotency_key))`
  - Index `idx_orders_customer_created (customer_id, created_at DESC, id ASC)`
  - `outbox_events (id UUID PK, aggregate_id UUID NOT NULL, topic VARCHAR(128) NOT NULL, event_type VARCHAR(64) NOT NULL, payload TEXT NOT NULL, traceparent VARCHAR(128), created_at TIMESTAMPTZ NOT NULL, published_at TIMESTAMPTZ)`
  - Partial index `idx_outbox_unpublished ON outbox_events (created_at ASC) WHERE published_at IS NULL`

**`inventory_db` (`inventory-service`):**
- `V1__create_inventory_outbox_and_dedup.sql`:
  - `stock_items (sku VARCHAR(64) PK, available_qty INT NOT NULL CHECK (available_qty >= 0), version BIGINT NOT NULL DEFAULT 0, updated_at TIMESTAMPTZ NOT NULL)`
  - `processed_events (event_id UUID PK, order_id UUID NOT NULL, processed_at TIMESTAMPTZ NOT NULL)`
  - `outbox_events` (same schema & partial index as `orders_db`)

---

## 6. Triad Analysis (Edge, Eval, Worst Case)

| Module | Edge Cases | Eval Cases | Worst Cases & Blast Radius |
| :--- | :--- | :--- | :--- |
| **`edge-gateway`** | Empty `Bearer `, non-UUID `sub`, clock skew `+-30s`, spoofed `X-Customer-Id`, huge headers/payloads, unknown routes (`/foo`) | Proxied p95 `< 100ms` local, strict RFC 9457 on all 4xx/5xx, zero credential/header logging | Downstream down → `503` within `2s` connect timeout; downstream hangs → `504` at `10s` response timeout; forced HTTP/1.1 prevents `h2c` `EOFException` |
| **`order-service`** | Duplicate `Idempotency-Key` (same vs mismatched body → `200` vs `409`), `quantity = 0 / 101`, `sku` lowercase/unicode, empty `GET` list, concurrent outbox pollers | Order creation p95 `< 150ms`; Outbox publish lag `< 1s`; `orders` + `outbox_events` strictly atomic | Kafka broker down → orders persist safely in `orders` + `outbox_events` without 503 failure or orphan events; DB pool saturation bounded by Hikari max pool + timeout; `FOR UPDATE SKIP LOCKED` prevents duplicate outbox dispatch |
| **`inventory-service`** | `availableQty = 0`, exact boundary `quantity == availableQty`, duplicate `OrderCreated` delivery during rebalance, missing SKU, malformed JSON event | Idempotent consumer never double-deducts stock; DLT receives malformed/exhausted events within ~3s | Concurrent orders for same SKU → atomic SQL/optimistic lock prevents negative stock (`CHECK >= 0`); poison pill quarantined to `.dlt` without blocking partition indefinitely |
| **`ci/promote.sh`** | Unchanged service skipped, no-op promote (digest identical), concurrent pushes to `main`, `GITOPS_DEPLOY_KEY` / `GITHUB_TOKEN` auth | Diff strictly `<= 2` lines per HelmRelease; `yq` readback verifies exact digest & SHA | Infinite CI loop prevented by `[skip ci]` + `paths-ignore: ['gitops/**']`; workflow `concurrency` group prevents concurrent git push corruption; up to 4 rebase retries |
| **`gitops` & Cluster** | Bootstrap re-run on existing cluster, Kafka slower than Flux app sync, manual `kubectl scale` | Flux Ready in `< 10m` cold start; rolling update `maxUnavailable: 0` zero downtime; alert triggers within 2–5m | `NetworkPolicy` blocks direct pod access bypassing gateway; `startupProbe` (3m) + `readinessProbe` prevents routing to unready JVMs; `maxRAMPercentage=75` bounds OOM blast radius |

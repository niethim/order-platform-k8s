# Implementation Plan: Order & Inventory Fulfillment Platform (Single-Repo)

## 1. Overview
We will implement the **Order & Inventory Fulfillment Platform** inside a single **GitHub** monorepo (`order-platform-k8s` at `/run/media/tienvm/WORK/UIT_AUTUMN2026-2027/order-platform-k8s`) using Java 25, Spring Boot 4.2, Spring Cloud Gateway WebMVC, PostgreSQL 16 + Flyway, Strimzi Kafka 4.3.2 KRaft, Testcontainers, **GitHub Actions + GHCR**, `kind` + Flux v2 (`flux bootstrap github`), and Prometheus/Loki/Fluent Bit/Tempo/OTel while fixing v1's known gaps (Transactional Outbox, `k6` load test, Trivy scan, `NetworkPolicy`, Grafana dashboard, and rollback runbook).

---

## 2. Architecture Decisions
1. **Single-Repo Monorepo Layout (`services/`, `.github/workflows/`, `ci/`, `gitops/`, `loadtest/`, `docs/`):**
   - Eliminates cross-repo SSH key coordination overhead during local bootstrap while still exercising GitOps separation of concerns via directory boundaries and workflow path filters.
   - `ci/scripts/promote.sh` updates `gitops/apps/<env>/*.yaml` in the **same repo** using `GITHUB_TOKEN` (or `GITOPS_DEPLOY_KEY`), appends `[skip ci]` to the commit subject, and `.github/workflows/ci.yml` sets `paths-ignore: ['gitops/**', 'docs/**']` so GitOps commits never trigger recursive builds.
   - Container images are pushed to **GHCR** (`ghcr.io/niethim/order-platform-k8s/<service>`) by `sha256` digest; `prod` promotion is gated by tag `vX.Y.Z` + GitHub `prod` Environment reviewer approval.
2. **Transactional Outbox in Both Domain Services:**
   - `order-service` and `inventory-service` write state + `outbox_events` inside one JPA transaction (`saveAndFlush` + `Persistable<UUID>`), then a `@Scheduled` poller claims rows using `SELECT ... FOR UPDATE SKIP LOCKED`, injects stored `traceparent` into Kafka headers, and sets `published_at`.
3. **Shared Helm Chart with `NetworkPolicy` Toggle:**
   - `gitops/charts/springboot-services` serves all 3 services; `order-service` and `inventory-service` enable `networkPolicy.enabled: true` allowing ingress on port `8080` solely from `edge-gateway` pods and `monitoring` namespace scrapers.

---

## 3. Dynamic Subagent Team Assembly (Stage 3–6)

| Role / Subagent | Skills Adopted | Stage Ownership |
| :--- | :--- | :--- |
| **Platform Foundation Implementer** (`self`) | `incremental-implementation`, `observability-and-instrumentation` | Stage 3 (Task 1: repo root, compose, shared conventions) |
| **Gateway Implementer** (`self`) | `api-and-interface-design`, `test-driven-development`, `security-and-hardening` | Stage 3 (Task 2: `services/edge_gateway`) |
| **Order Service Implementer** (`self`) | `api-and-interface-design`, `test-driven-development` | Stage 3 (Task 3: `services/order_service`) |
| **Inventory Service Implementer** (`self`) | `api-and-interface-design`, `test-driven-development` | Stage 3 (Task 4: `services/inventory_service`) |
| **CI/CD & Supply-Chain Implementer** (`self`) | `ci-cd-and-automation`, `security-and-hardening` | Stage 3 (Task 5: `.gitlab-ci.yml`, `ci/`) |
| **GitOps & Observability Implementer** (`self`) | `observability-and-instrumentation`, `shipping-and-launch` | Stage 3 (Task 6–7: `gitops/`, `docs/`, `loadtest/`) |
| **Adversarial QA Gatekeeper** (`test-engineer`) | `test-driven-development`, `constraint-driven-development`, `verification-before-completion` | Stage 4 (Tier 1–4 verification & `TEST_REPORT.md`) |
| **Real-User Journey Simulator** (`self`) | `verification-before-completion` | Stage 5 (Live Compose/kind journeys + SIGTERM/teardown) |
| **Pre-Release Reviewer** (`code-reviewer` + `security-auditor`) | `code-review-and-quality`, `security-and-hardening`, `performance-optimization` | Stage 6 (`PRODUCTION_READINESS.md`) |

---

## 4. Disjoint File-Ownership Partitioning

| Task | Exclusive File Ownership (No Parallel Overlap) | Sequential / Parallel Rule |
| :--- | :--- | :--- |
| **Task 1 (Foundation)** | `README.md`, `compose.yaml`, `local/postgres-init.sql`, `.gitignore` | **Sequential first** (shared local infra) |
| **Task 2 (`edge-gateway`)** | `services/edge_gateway/**` | **Parallelizable** after Task 1 |
| **Task 3 (`order-service`)** | `services/order_service/**` | **Parallelizable** after Task 1 |
| **Task 4 (`inventory-service`)** | `services/inventory_service/**` | **Parallelizable** after Task 1 |
| **Task 5 (CI/CD)** | `.github/workflows/**`, `ci/**` | **Parallelizable** after Task 1 (verified after Tasks 2–4) |
| **Task 6 (GitOps Charts & Infra)** | `gitops/bootstrap/**`, `gitops/clusters/**`, `gitops/infrastructure/**`, `gitops/charts/**` | **Parallelizable** after Task 1 |
| **Task 7 (GitOps Apps, Alerts, Runbook & Load Test)** | `gitops/apps/**`, `loadtest/order-saga.js`, `docs/runbook-rollback.md`, `docs/game-days.md` | **Sequential after Task 6** (depends on chart values & alert URLs) |

---

## 5. Ordered Task Breakdown

### Phase 1: Shared Foundation
- [ ] **Task 1: Initialize single-repo structure and local Compose stack** (`Scope: S`)
  - **Description:** Create root `README.md`, `.gitignore`, `compose.yaml` (PostgreSQL 16 with `orders_db` + `inventory_db`, single-node KRaft Kafka 4.3.2, topic init container for `local.order-events.v1` + `.dlt` and `local.inventory-events.v1` + `.dlt`), and `local/postgres-init.sql`.
  - **Acceptance Criteria:**
    - `podman compose config` (or `docker compose config`) validates cleanly.
    - `compose.yaml` initializes both databases and all 4 `local.*` topics (`auto.create.topics.enable=false`).
  - **Verification:** `docker compose config -q` / `podman compose config` + start/verify healthy DB & Kafka containers.
  - **Dependencies:** None.
  - **Files:** `README.md`, `.gitignore`, `compose.yaml`, `local/postgres-init.sql`.

### Phase 2: Microservices (Parallel Disjoint Vertical Slices — Tier 1 TDD)
- [ ] **Task 2: Implement `edge-gateway` service (Java 25 / Spring Cloud Gateway WebMVC)** (`Scope: M`)
  - **Description:** Implement Maven project, `JwtVerifier` (HS256, `>= 32`-byte `JWT_SECRET` startup guard, `+-30s` clock skew, strict UUID `sub`), `GatewayRoutesConfig` (`/api/orders/**`, `/api/inventory/**`), identity header stripper/injector (`X-Customer-Id`, `X-Customer-Email`), `FaultInjectionFilter` (`FAULT_ERROR_RATE`), RFC 9457 `ProblemDetail` error handling (`401`/`404`/`500`/`503`/`504`), HTTP/1.1 downstream client, ECS logging, Actuator probes/Prometheus, and multi-stage `Dockerfile` (user `10001`, OTel agent).
  - **Acceptance Criteria:**
    - Satisfies `AC-1`, `AC-10`, `AC-11` for gateway.
    - Unit + WireMock integration tests cover valid JWT, expired/bad-sig/non-UUID JWT, spoofed `X-Customer-Id` stripping, 503/504 upstream handling, fault injection skipping `/actuator/**`, and startup failure on short `JWT_SECRET`.
  - **Verification:** `cd services/edge_gateway && ./mvnw -B verify` (all tests pass, coverage `>= 80%`).
  - **Dependencies:** Task 1.
  - **Files:** `services/edge_gateway/**`.

- [ ] **Task 3: Implement `order-service` (Orders API + Transactional Outbox + Saga Consumer)** (`Scope: M`)
  - **Description:** Implement Maven project, Flyway `V1__create_orders_and_outbox.sql`, `Order` (`Persistable<UUID>`, `@Version`) and `OutboxEvent` entities, `POST /api/orders` (idempotent by `(customer_id, idempotency_key)` returning `202` on create, `200` on exact replay, `409` on payload mismatch), `GET /api/orders/{orderId}` & `GET /api/orders`, `OutboxPublisher` (`@Scheduled` + `FOR UPDATE SKIP LOCKED` + OTel `traceparent` injection), Kafka consumer on `${APP_ENV}.inventory-events.v1` with 3x retry + `.dlt`, `FaultInjectionFilter` + `FAULT_CONSUMER_DELAY_MS`, ECS logging, and multi-stage `Dockerfile`.
  - **Acceptance Criteria:**
    - Satisfies `AC-2`, `AC-3`, `AC-5`, `AC-6`, `AC-10`, `AC-11`.
    - Testcontainers tests verify Postgres + Flyway `validate`, atomic `orders` + `outbox_events` insert, idempotency replay/conflict, outbox dispatch, saga `CONFIRMED`/`REJECTED` transitions, `@Version` conflict handling, and `.dlt` routing.
  - **Verification:** `cd services/order_service && ./mvnw -B verify`.
  - **Dependencies:** Task 1.
  - **Files:** `services/order_service/**`.

- [ ] **Task 4: Implement `inventory-service` (Stock API + Idempotent Consumer + Outbox)** (`Scope: M`)
  - **Description:** Implement Maven project, Flyway `V1__create_inventory_outbox_and_dedup.sql`, `StockItem` (`@Version`), `ProcessedEvent`, and `OutboxEvent` entities, `PUT /api/inventory/{sku}` & `GET /api/inventory/{sku}`, Kafka consumer on `${APP_ENV}.order-events.v1` checking `processed_events`, atomic stock deduction (`available_qty >= quantity`), emitting `InventoryReserved` or `InventoryRejected` via `outbox_events`, `OutboxPublisher` (`FOR UPDATE SKIP LOCKED`), 3x retry + `.dlt`, fault injection, ECS logging, and multi-stage `Dockerfile`.
  - **Acceptance Criteria:**
    - Satisfies `AC-3`, `AC-4`, `AC-6`, `AC-10`, `AC-11`.
    - Testcontainers tests verify duplicate event idempotency, atomic stock reservation at boundary (`availableQty == quantity`), rejection on insufficient stock/missing SKU, concurrent reservation safety, and `.dlt` routing for malformed events.
  - **Verification:** `cd services/inventory_service && ./mvnw -B verify`.
  - **Dependencies:** Task 1.
  - **Files:** `services/inventory_service/**`.

### Checkpoint 1: Local Services & End-to-End Saga
- [ ] All 3 services pass `./mvnw -B verify` with `>= 80%` coverage and zero skipped tests.
- [ ] Local `compose.yaml` + 3 service containers pass manual end-to-end `curl` journey (create SKU → create order → observe `CONFIRMED` + trace correlation).

### Phase 3: Single-Repo CI/CD & GitOps Infrastructure
- [ ] **Task 5: Implement single-repo GitHub Actions CI & promotion (`ci/` + `.github/workflows/`)** (`Scope: M`)
  - **Description:** Author `.github/workflows/ci.yml` (`paths-ignore: ['gitops/**', 'docs/**']`, `dorny/paths-filter` per service, `concurrency` per ref), `.github/workflows/service.yml` (`workflow_call`: `./mvnw verify` skip-guard + Maven cache → build/push to GHCR exporting `sha256` digest → Trivy `CRITICAL` scan gate), `.github/workflows/promote-staging.yml` (`main`), `.github/workflows/promote-prod.yml` (`v*` tags + `environment: prod` approval gate), and `ci/scripts/promote.sh` (operating on `gitops/apps/<env>/<svc>.yaml` in the **same repo** with `[skip ci]` commit message and `<= 2` lines changed guard).
  - **Acceptance Criteria:**
    - Satisfies `AC-7`.
    - `ci/scripts/promote.sh` passes dry-run unit tests (shell test verifying `sed` + `yq` readback, `> 2` lines rejection, `[skip ci]` commit subject, no-op handling).
  - **Verification:** Shell test suite for `promote.sh` + GitHub Actions workflow YAML validation (`actionlint` if installed or YAML schema check).
  - **Dependencies:** Task 1 (and Tasks 2–4 image names/paths).
  - **Files:** `.github/workflows/**`, `ci/**`.

- [ ] **Task 6: Implement GitOps bootstrap, Flux Kustomizations, Kafka, Monitoring & Helm charts** (`Scope: M`)
  - **Description:** Create `gitops/bootstrap/{kind-config.yaml,bootstrap.sh,.env.example,get-pods.sh}` (with `flux bootstrap github --path=gitops/clusters/local` and `ghcr-registry` pull secret), `gitops/clusters/local/{infrastructure.yaml,apps.yaml}`, `gitops/infrastructure/{strimzi,kafka,monitoring,monitoring-config}` (Strimzi Kafka topics for `staging` & `prod`, 5 PrometheusRules including `OutboxBacklogHigh`, Grafana dashboard ConfigMap), and `gitops/charts/{springboot-services,db}` (adding `networkpolicy.yaml` template to `springboot-services`).
  - **Acceptance Criteria:**
    - Satisfies `AC-8`, `AC-9`, `AC-10`.
    - `helm lint` and `helm template` pass for both charts (with `networkPolicy.enabled=true` and `false`).
    - `bootstrap.sh` passes `shellcheck` and `--dry-run` / syntax validation.
  - **Verification:** `helm lint gitops/charts/springboot-services gitops/charts/db`, `helm template ... | kubectl apply --dry-run=client -f -`, `shellcheck gitops/bootstrap/*.sh`.
  - **Dependencies:** Task 1.
  - **Files:** `gitops/bootstrap/**`, `gitops/clusters/**`, `gitops/infrastructure/**`, `gitops/charts/**`.

- [ ] **Task 7: Wire `gitops/apps/{staging,prod}`, `loadtest/order-saga.js`, and operational docs** (`Scope: S`)
  - **Description:** Create the 5 `HelmRelease` files in `gitops/apps/staging/` and `gitops/apps/prod/` (with `# managed by CI (promote job)` markers and `NetworkPolicy` enabled for backend services), implement `loadtest/order-saga.js` (`k6` testing order creation, duplicate `Idempotency-Key` burst, and polling to `CONFIRMED`/`REJECTED`), and write `docs/runbook-rollback.md` and `docs/game-days.md`.
  - **Acceptance Criteria:**
    - Satisfies `AC-7`, `AC-8`, `AC-10`, `AC-12`.
    - `promote.sh` dry-run cleanly updates `gitops/apps/staging/*.yaml` and copies to `gitops/apps/prod/*.yaml` with `<= 2` lines changed per file.
    - `k6` script parses cleanly and executes against local gateway.
  - **Verification:** `GITOPS_DRY_RUN=1` test against `gitops/apps/staging/` & `prod/`; `k6 inspect loadtest/order-saga.js` (or live local run).
  - **Dependencies:** Task 5, Task 6.
  - **Files:** `gitops/apps/**`, `loadtest/order-saga.js`, `docs/runbook-rollback.md`, `docs/game-days.md`.

### Checkpoint 2: Full System Verification (Stages 4–6)
- [ ] Stage 4 (`test-engineer`): Full Tier 1–4 adversarial gate passed → `agent-docs/TEST_REPORT.md`.
- [ ] Stage 5 (Persona simulation): Stateful API journeys, `k6` load test, chaos injections, graceful shutdown, clean teardown.
- [ ] Stage 6 (Pre-release review): Security, `NetworkPolicy`, N+1/pool performance, rollback safety → `agent-docs/PRODUCTION_READINESS.md`.

---

## 6. Risks & Mitigations

| Risk | Impact | Mitigation |
| :--- | :--- | :--- |
| **Infinite CI loop on single-repo promote** | High (runaway workflows) | Dual guard: `[skip ci]` in `promote.sh` commit subject + `paths-ignore: ['gitops/**']` in `.github/workflows/ci.yml`. |
| **Outbox duplicate publishing under multiple replicas** | Medium (duplicate Kafka messages) | Claim rows with `SELECT ... FOR UPDATE SKIP LOCKED` + consumer deduplication via `processed_events(event_id)`. |
| **Rootless Podman / Testcontainers / `kind` inotify limits** | Medium (flaky tests or kube-proxy crash) | Document `DOCKER_HOST` + `TESTCONTAINERS_RYUK_DISABLED=true` and `fs.inotify.max_user_*` sysctl in `README.md` and `bootstrap.sh` preflight check. |
| **Helm chart `NetworkPolicy` breaking Prometheus scrape or Kafka egress** | High (metrics lost or Kafka blocked) | Explicitly allow ingress from `namespaceSelector: monitoring` on port `8080` and restrict `NetworkPolicy` to ingress only (keeping egress open for Kafka/DB/Tempo). |

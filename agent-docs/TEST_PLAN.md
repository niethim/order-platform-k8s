# Test Plan: Order & Inventory Fulfillment Platform (Single-Repo)

**Workload Profile:** `Backend/API` + `GitOps/Infrastructure`  
**Minimum Gate:** `>= 80%` line coverage enforced by JaCoCo (`LINE COVEREDRATIO >= 0.80`; branch coverage tracked per service), zero skipped tests in Maven/CI (`failIfNoTests=true` + CI XML check), all 4 Failure Taxonomy tiers verified.

---

## 1. Acceptance Criteria (AC) Summary

- **AC-1:** `edge-gateway` verifies HS256 JWTs, strips spoofed `X-Customer-Id`/`X-Customer-Email`, injects verified claims, and returns RFC 9457 `401`/`404`/`503`/`504`.
- **AC-2:** `POST /api/orders` atomically writes `orders` + `outbox_events` (`202`), replays identical `Idempotency-Key` (`200`), and rejects mismatched replay (`409`).
- **AC-3:** Outbox pollers claim rows via `FOR UPDATE SKIP LOCKED`, publish to Kafka with `traceparent`, and mark `published_at`.
- **AC-4:** `inventory-service` consumes `order-events.v1` idempotently (`processed_events`), prevents negative stock, and writes `InventoryReserved`/`InventoryRejected` to its outbox.
- **AC-5:** `order-service` consumes `inventory-events.v1` and transitions `PENDING` → `CONFIRMED`/`REJECTED` with `@Version` optimistic locking.
- **AC-6:** Kafka consumers retry 3x (`1000ms` fixed backoff) and route exhausted/malformed records to `.dlt` on the same partition.
- **AC-7:** Single-repo GitHub Actions tests changed services, builds/pushes GHCR images by digest, scans images (Trivy), and `promote.sh` updates `gitops/apps/<env>/` (`<= 2` lines, `[skip ci]`).
- **AC-8:** `bootstrap.sh` + Flux reconciles `kind` cluster in dependency order and enforces `driftDetection: enabled`.
- **AC-9:** `NetworkPolicy` isolates `order-service` and `inventory-service` port `8080` to `edge-gateway` and `monitoring`.
- **AC-10:** ECS JSON logs, OTel traces, `/actuator/prometheus`, 5 PrometheusRules, Grafana dashboard ConfigMap, and `docs/runbook-rollback.md` are wired and valid.
- **AC-11:** `FAULT_ERROR_RATE` and `FAULT_CONSUMER_DELAY_MS` inject faults on `/api/**`/consumers without affecting `/actuator/**` and fail fast on invalid config.
- **AC-12:** `loadtest/order-saga.js` (`k6`) validates end-to-end saga completion and idempotency bursts.

---

## 2. AC-to-Test-Case Traceability Matrix (Zero Orphan ACs)

| AC | Test Case ID(s) | Failure Taxonomy Tier | Verifiable Expected Outcome |
| :--- | :--- | :--- | :--- |
| **AC-1** | `GW-U1..U5`, `GW-I1..I6` | Tier 1, Tier 2, Tier 3 | Valid JWT injects claims & strips client headers; invalid/expired/non-UUID JWT returns `401` RFC 9457; downstream down/slow returns `503`/`504`. |
| **AC-2** | `ORD-U1..U4`, `ORD-I1..I4` | Tier 1, Tier 2 | `POST /api/orders` inserts 1 `orders` + 1 `outbox_events` row (`202`); same `Idempotency-Key` + payload returns `200` with 0 extra rows; same key + different payload returns `409`. |
| **AC-3** | `ORD-I5`, `INV-I5`, `STG-J1` | Tier 2, Tier 4 | Poller publishes pending outbox rows even after temporary Kafka outage, preserves `traceparent` header, and never double-publishes under concurrent pollers. |
| **AC-4** | `INV-U1..U4`, `INV-I1..I4` | Tier 1, Tier 2, Tier 4 | Duplicate `eventId` is ignored (`processed_events`); `availableQty == quantity` succeeds; `quantity > availableQty` emits `InventoryRejected`; concurrent orders never drive stock `< 0`. |
| **AC-5** | `ORD-I6..I7` | Tier 2 | `InventoryReserved` transitions order `PENDING` → `CONFIRMED`; `InventoryRejected` → `REJECTED` with `failureReason`; stale `@Version` update handles conflict cleanly. |
| **AC-6** | `ORD-I8`, `INV-I6..I7` | Tier 2, Tier 4 | Transient DB/handler error retries 3x (`1000ms`) then lands in `.dlt`; malformed JSON skips retry and routes straight to `.dlt` with same key/partition. |
| **AC-7** | `CI-T1..T4` | Tier 3 | `promote.sh` dry-run mutates `<= 2` lines per YAML, passes `yq` readback, includes `[skip ci]`, and aborts on `> 2`-line diff; `.github/workflows/ci.yml` sets `paths-ignore: ['gitops/**']`. |
| **AC-8** | `OPS-T1..T3` | Tier 3 | `helm lint` + `helm template` pass; `bootstrap.sh` passes `shellcheck`; Flux Kustomization `dependsOn` & `driftDetection: enabled` present in rendered YAML. |
| **AC-9** | `SEC-T1` | Tier 3 | Rendered `NetworkPolicy` allows port `8080` ingress only from `app.kubernetes.io/name=edge-gateway` and `monitoring` namespace. |
| **AC-10** | `GW-I7`, `ORD-I9`, `INV-I8`, `OPS-T4` | Tier 2, Tier 3 | `/actuator/prometheus` exports `http_server_requests_seconds_bucket`; ECS logs include `trace_id`/`service.version`; all 5 PrometheusRules + dashboard + runbook exist and lint cleanly. |
| **AC-11** | `GW-U6`, `GW-I8`, `ORD-I10`, `INV-I9` | Tier 1, Tier 3, Tier 4 | `FAULT_ERROR_RATE=1` returns `500` RFC 9457 on `/api/**` and `200` on `/actuator/health/liveness`; invalid `FAULT_ERROR_RATE` or negative `FAULT_CONSUMER_DELAY_MS` fails context startup. |
| **AC-12** | `STG-J1`, `STG-J2` | Tier 4 | `k6 run loadtest/order-saga.js` completes with 0% unexpected errors, 100% idempotency consistency, and p95 within SLA. |

---

## 3. Profile-Scoped 4-Tier Failure Taxonomy Matrix

### Tier 1: Dev / Unit & Logic Verification (JUnit 5 + Mockito + JaCoCo)
- **Logic & Boundary Errors:**
  - `GW-U1`: `JwtVerifier` rejects `JWT_SECRET < 32` UTF-8 bytes at startup; accepts `== 32` bytes.
  - `GW-U2`: Clock skew boundary (`exp == now - 29s` accepted; `exp == now - 31s` rejected; `iat == now + 31s` rejected).
  - `ORD-U1` / `INV-U1`: Bean validation boundaries (`quantity = 0`, `1`, `100`, `101`; `availableQty = -1`, `0`, `1000000`, `1000001`; `sku` length `2`, `3`, `64`, `65`).
  - `ORD-U2`: Strict 36-char UUID regex rejects shortened UUIDs (`1-2-3-4-5`) in `X-Customer-Id` and `orderId`.
- **Edge Inputs & Null/Type Safety:**
  - `GW-U3`: `Authorization: Bearer ` (empty), `Basic ...`, non-string `email` claim, non-HS256 `alg`.
  - `ORD-U3`: Missing/whitespace `Idempotency-Key`, null JSON fields, unicode in `sku`/`Idempotency-Key`.
- **State Leakage, Stale Mocks & Coverage Guard:**
  - No static mutable test state across unit tests; mocks verified against actual interfaces; JaCoCo enforces `>= 80%` line coverage (branch coverage tracked); Maven Surefire configured with `failIfNoTests=true` and CI checks JUnit XML for `0` skipped tests.

### Tier 2: CI / Integration & Contract Verification (WireMock + Testcontainers Postgres 16 & Kafka 4.3.2)
- **Interface & Contract Compatibility:**
  - `GW-I1..I6`: Header stripping (`X-Customer-Id` spoofed by client replaced by JWT `sub`), `404` RFC 9457 on unmatched routes, `503` on connection refused, `504` on slow upstream (`> GATEWAY_RESPONSE_TIMEOUT_MS`), HTTP/1.1 POST/PUT body proxying.
  - `ORD-I9` / `INV-I8` / `GW-I7`: `@AutoConfigureMetrics` verifies `/actuator/prometheus` histogram and `/actuator/health/{liveness,readiness}`.
- **Database, Flyway & Transaction Atomicity:**
  - `ORD-I1..I4`: `spring.jpa.hibernate.ddl-auto=validate` passes against Flyway `V1`; `POST /api/orders` inserts `orders` + `outbox_events` atomically; `Persistable<UUID>` executes direct `INSERT` without extra `SELECT`.
  - `INV-I1..I4`: `availableQty == quantity` succeeds; `availableQty < quantity` emits `InventoryRejected` without decrementing; duplicate `eventId` in `processed_events` is skipped.
- **Concurrency & Idempotency:**
  - `ORD-I2`: Concurrent `POST /api/orders` with identical `(customer_id, idempotency_key)` creates exactly 1 row (`uq_orders_customer_idem`) and 1 outbox row.
  - `INV-I4`: Concurrent `OrderCreated` events for the same SKU never leave `available_qty < 0`.
  - `ORD-I5` / `INV-I5`: Concurrent outbox pollers (`FOR UPDATE SKIP LOCKED`) publish each outbox row once.
- **Retry & Dead-Letter Topic:**
  - `ORD-I8` / `INV-I6..I7`: Transient exception retries 3 times then moves to `.dlt`; malformed JSON moves immediately to `.dlt` on the same partition.

### Tier 3: Staging / Environment Parity Verification (CI Dry-Run, Helm, Flux, Security)
- **Configuration & Secret Validation:**
  - `GW-S1` / `ORD-S1` / `INV-S1`: App fails fast on missing `JWT_SECRET` (gateway), invalid `FAULT_ERROR_RATE` (`-0.1`, `1.1`, `"abc"`), or negative `FAULT_CONSUMER_DELAY_MS` (`-1`).
- **Single-Repo Promote & Loop Guard (`CI-T1..T4`):**
  - `CI-T1`: `promote.sh staging` dry-run updates only `digest` and `appVersion` in `gitops/apps/staging/*.yaml` and checks `yq` readback.
  - `CI-T2`: `promote.sh` refuses to commit if `> 2` lines changed in any YAML file.
  - `CI-T3`: Commit message contains `[skip ci]`; `.github/workflows/ci.yml` includes `paths-ignore: ['gitops/**', 'docs/**']`.
  - `CI-T4`: `promote.sh prod` copies staging digests to `gitops/apps/prod/*.yaml` without rebuilding.
- **GitOps, Helm & NetworkPolicy (`OPS-T1..T4`, `SEC-T1`):**
  - `OPS-T1`: `helm lint` + `helm template` pass for `springboot-services` and `db`; `kubectl apply --dry-run=client` succeeds.
  - `OPS-T2`: `bootstrap.sh` passes `shellcheck` and runs idempotently.
  - `OPS-T3`: Flux `Kustomization` dependency graph (`strimzi` → `kafka-cluster` → `apps-*`) and `driftDetection: enabled` verified.
  - `SEC-T1`: `NetworkPolicy` restricts backend pod ingress to `edge-gateway` + `monitoring`.

### Tier 4: Production Reality & Worst-Case Resilience Gate (Fuzz, Chaos, Load, Rollback)
- **Unanticipated Data Shapes & Payload Attacks:**
  - Oversized JSON bodies, deeply nested JSON, malformed UTF-8 / control characters, ReDoS probes against `sku` / `Idempotency-Key` / UUID regexes → clean `400` RFC 9457 without stack traces or thread stalls.
- **Worst-Case Starvation & Outage Resilience:**
  - **Kafka Outage During Order Creation (`STG-J1`):** Stop Kafka broker → `POST /api/orders` still returns `202` and persists `outbox_events` (`published_at IS NULL`); restart Kafka → outbox poller catches up and saga completes to `CONFIRMED`.
  - **Chaos Injection (`GW-I8`, `ORD-I10`, `INV-I9`):** `FAULT_ERROR_RATE=1.0` returns `500` on `/api/**` while `/actuator/health/liveness` stays `200 UP`; `FAULT_CONSUMER_DELAY_MS=2000` delays consumer without OOM or thread leakage.
  - **Connection Pool / Downstream Hang:** Downstream delay `> GATEWAY_RESPONSE_TIMEOUT_MS` returns clean `504` without leaking sockets.
- **Load & End-to-End Journey (`STG-J2`):**
  - `k6 run loadtest/order-saga.js` sends seeded inventory + concurrent orders + duplicate `Idempotency-Key` bursts against `edge-gateway`, asserting `p(95) < 500ms`, `0` unexpected `5xx`, and `100%` eventual order resolution (`CONFIRMED`/`REJECTED`).
- **Rollback & Graceful Shutdown:**
  - Verify `SIGTERM` drains in-flight HTTP requests within 30s (`terminationGracePeriodSeconds: 40`), and `git revert` of a promote commit restores previous image digests cleanly.

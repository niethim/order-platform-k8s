# Test Report: Order & Inventory Fulfillment Platform (Single-Repo)

**Status:** PASS (All Stage 4 Defects Remediated & Verified)  
**Workload Profile:** `Backend/API` + `GitOps/Infrastructure`

---

## 1. Stage 4 Defect Remediation Log

| Defect ID | Severity | Description | Resolution & Re-Verification |
| :--- | :--- | :--- | :--- |
| `DEFECT-QA-001` | CRITICAL | `order_service/src/main/resources/application.properties` used `${DB_USER}`/`${DB_PASSWORD}` instead of `${POSTGRES_USER}`/`${POSTGRES_PASSWORD}` injected by `order-db-secret`. | Fixed in `application.properties` & `README.md`; added `StartupValidationTest#resolvesDatasourceCredentialsFromPostgresEnvVars`; re-ran `./mvnw -B verify` (`56/56` passed). |
| `DEFECT-QA-002` | HIGH | Monitoring rules, dashboard, and rollback runbook queried `outbox_unpublished_events`, while services export `outbox_pending_events`. | Aligned `order-platform-rules.yaml`, `order-platform-dashboard.yaml`, and `docs/runbook-rollback.md` to `outbox_pending_events`; re-verified YAML + embedded Grafana JSON parsing. |
| `DEFECT-QA-003` | MEDIUM | `order_service/pom.xml` lacked `maven-surefire-plugin` `failIfNoTests=true`, and `TEST_PLAN.md` mentioned branch enforcement while `pom.xml` enforces `LINE >= 0.80`. | Added `<failIfNoTests>true</failIfNoTests>` to `order_service/pom.xml`; aligned `TEST_PLAN.md` to `>= 80%` line coverage enforced + branch coverage tracked. |

---

## 2. Test Execution Summary

| Component | Command | Tests Run | Failures / Errors / Skipped | Coverage / Result |
| :--- | :--- | ---: | ---: | :--- |
| `services/edge_gateway` | `./mvnw -B verify` | 28 | 0 / 0 / 0 | Line: `166/176` (**94.32%**), Branch: `85/100` (**85.00%**) — `BUILD SUCCESS` |
| `services/order_service` | `./mvnw -B verify` | 56 | 0 / 0 / 0 | Line: `337/355` (**94.93%**), Branch: `114/142` (**80.28%**) — `BUILD SUCCESS` |
| `services/inventory_service` | `./mvnw -B verify` | 66 | 0 / 0 / 0 | Line: `301/343` (**87.76%**), Branch: `83/122` (**68.03%**) — `BUILD SUCCESS` |
| `ci/scripts/promote.sh` | `./ci/scripts/promote_test.sh` | 5 scenarios | 0 failures | `ALL PROMOTE TESTS PASSED` (`staging`, `prod`, `yq` readback, `<=2` lines, `[skip ci]`, `>2` guard) |
| Local Compose | `podman compose config -q` | — | — | Exit code `0` |
| Load Test (Static + Live) | `k6 inspect` + `k6 run loadtest/order-saga.js` | 141 checks | 0 failed | `rate=100.00%`, `http_req_failed=0.00%`, `p(95)=24.72ms` (`< 500ms` SLA) |
| Skipped/Disabled Guard | `grep -rnE '@Disabled\|assumeTrue\|assumeFalse\|Assume\.' services/*/src/test` | — | — | `NONE` |

*(Note: In an earlier combined run, `order_service` experienced a transient rootless-Podman Testcontainers `sh: /tmp/testcontainers_start.sh: Permission denied` race during `Startables.deepStart`; switched `AbstractIntegrationTest` to sequential `POSTGRES.start(); KAFKA.start();`, after which all 3 services passed consecutively under `set -euo pipefail` — **150/150 tests passing**.)*

---

## 3. Acceptance Criteria Traceability Status

| AC | Verification Evidence | Status |
| :--- | :--- | :--- |
| **AC-1** | `JwtVerifierTest` (10), `GatewayIntegrationTest` (6), `GatewayDownstreamUnavailableIntegrationTest`, `GatewayTimeoutIntegrationTest`, `GatewayStartupTests` (4) + QA cross-service contract audit | PASS |
| **AC-2** | `OrderServiceIntegrationTest` (`postOrderWritesOrderAndOutboxAtomicallyAndReplaysOrConflicts`, `concurrentIdempotencyRaceCreatesSingleOrderAndOutbox`), `CreateOrderRequestValidationTest` | PASS |
| **AC-3** | `OrderServiceIntegrationTest` (`outboxPublisherDispatchesOrderCreatedWithTraceparentAndMarksPublished`), `InventoryOutboxConcurrencyIntegrationTest` | PASS |
| **AC-4** | `InventoryServiceIntegrationTest` (boundary `availableQty == quantity`, `INSUFFICIENT_STOCK`, `SKU_NOT_FOUND`, sequential & concurrent `eventId` dedup, 10 concurrent reservations) | PASS |
| **AC-5** | `OrderServiceIntegrationTest` (`sagaCompletesConfirmedAndRejectedAndHandlesVersionConflict`) | PASS |
| **AC-6** | `OrderServiceIntegrationTest` (`kafkaConsumerRoutesMalformedAndExhaustedEventsToDltPreservingPartition`), `InventoryRetryDltIntegrationTest`, `InventoryServiceIntegrationTest` | PASS |
| **AC-7** | `./ci/scripts/promote_test.sh` + dry-run against `gitops/apps/{staging,prod}/*.yaml` + `.github/workflows/{ci,service,promote-staging,promote-prod}.yml` YAML validation | PASS |
| **AC-8** | `gitops/` YAML validation across 34 manifests (`bootstrap.sh`, `clusters/local/`, `infrastructure/`, `apps/`) | PASS (Note: `helm`, `kind`, `flux` binaries not installed locally) |
| **AC-9** | Static audit of `gitops/charts/springboot-services/templates/networkpolicy.yaml`, `_helpers.tpl`, `deployment.yaml`, `apps/{staging,prod}/*.yaml` | PASS |
| **AC-10** | `GatewayIntegrationTest`, `OrderServiceIntegrationTest`, `InventoryServiceIntegrationTest` (`/actuator/prometheus` + ECS JSON logs) + `order-platform-rules.yaml`, `order-platform-dashboard.yaml`, `docs/runbook-rollback.md` | PASS |
| **AC-11** | `GatewayFaultInjectionIntegrationTest`, `FaultInjectionIntegrationTest` (`order_service`), `InventoryFaultIntegrationTest`, `FaultInjectionPropertiesTest` | PASS |
| **AC-12** | `k6 inspect loadtest/order-saga.js` + Stage 5 live `k6 run loadtest/order-saga.js` (`141/141` checks, `p(95)=24.72ms`) | PASS |

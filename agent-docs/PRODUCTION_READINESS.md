# Production Readiness Signoff: order-platform-k8s

**Status:** APPROVED FOR RELEASE (Single-Repo Capstone)  
**Workload Profile:** `Backend/API` + `GitOps/Infrastructure`

---

## 1. Stage 6 Review & Remediation Summary

| Review Axis | Reviewer | Initial Verdict | Final Status |
| :--- | :--- | :--- | :--- |
| **Security & Launch Safety** | `security-auditor` | APPROVED (0 blocking) | **PASS** |
| **Code & Performance** | `code-reviewer` | REQUEST CHANGES (1 blocking) | **PASS** (remediated & re-verified) |

### Blocking Finding Remediated & Re-Verified
- **`[BLOCKING]` Missing Kafka Producer Timeouts in `inventory-service`:**
  - Added `spring.kafka.producer.properties.max.block.ms=${KAFKA_MAX_BLOCK_MS:3000}`, `request.timeout.ms=${KAFKA_REQUEST_TIMEOUT_MS:3000}`, and `delivery.timeout.ms=${KAFKA_DELIVERY_TIMEOUT_MS:5000}` in `services/inventory_service/src/main/resources/application.properties`.
  - Reduced `OutboxPublisher.java` `.get(...)` timeout from `10s` to `5s` (`SEND_TIMEOUT_SECONDS = 5L`) and updated `publishPendingBatch()` to log and `break` on Kafka failure so prior succeeded batch items commit `published_at` without rolling back.
  - Added `OTEL_METRICS_EXPORTER="none"` and `OTEL_LOGS_EXPORTER="none"` to `order_service/Dockerfile` and `inventory_service/Dockerfile`.
  - Added tests `InventoryOutboxConcurrencyIntegrationTest#kafkaProducerConfiguresBoundedTimeouts` and `OutboxPublisherTest#preservesPartialBatchProgressAndBreaksOnKafkaSendFailure`.
  - Re-ran full Stage 4 (`150/150` tests across all 3 services, `promote_test.sh`, `k6 inspect`, `podman compose config -q`) and Stage 5 live Compose + 3-service + `k6` (`141/141` checks, `p(95)=24.72ms`, `0` log errors, clean `SIGTERM` + `podman compose down -v` teardown).

---

## 2. Security & Rollout Safety Checklist

- [x] **Edge Auth & Anti-Spoofing:** HS256 JWT (`>= 32`-byte UTF-8 `JWT_SECRET`, `iss="capstone-auth"`, `+-30s` clock skew, strict 36-char UUID `sub`), client `X-Customer-Id`/`X-Customer-Email` stripped and replaced.
- [x] **Input Validation & SQL Safety:** Strict regex/range bean validation + strict UUID validation + parameterized JPA/native queries + RFC 9457 `application/problem+json` on all 4xx/5xx.
- [x] **Pod & Network Hardening:** Non-root `10001:10001`, `readOnlyRootFilesystem: true`, `capabilities.drop: [ALL]`, `RuntimeDefault` seccomp, `automountServiceAccountToken: false`, `NetworkPolicy` isolating `order-service`/`inventory-service` ingress to `edge-gateway` and `monitoring`.
- [x] **Supply Chain & GitOps Loop Safety:** GitHub Actions least-privilege `permissions`, `Trivy CRITICAL` gate, `environment: prod` manual gate, `promote.sh` `<= 2`-line diff + `yq` readback + `[skip ci]` + `paths-ignore: ['gitops/**', 'docs/**']`, Flux `driftDetection: enabled`.
- [x] **Graceful Shutdown & Observability:** `server.shutdown=graceful` (`30s`) + `terminationGracePeriodSeconds: 40`, `maxUnavailable: 0`, Flyway `ddl-auto=validate`, ECS JSON logs, OTel Java agent traces, 5 PrometheusRules (`outbox_pending_events`), Grafana dashboard ConfigMap, `docs/runbook-rollback.md`, `docs/game-days.md`.

---

## 3. Known Lab Limits & Future Scale Notes (Non-Blocking)
- **Outbox & Dedup Retention:** Add scheduled cleanup/partitioning for published `outbox_events` and `processed_events` before high-volume production traffic.
- **Image Scan Before Push & Action Pinning:** Currently `service.yml` pushes `:short-sha` to GHCR before Trivy runs (blocking promotion, though tag remains in GHCR), and actions/downloads use tags rather than SHA digests.
- **Local Tooling Not Installed Here:** `helm`, `kind`, `flux`, `shellcheck`, and `actionlint` were absent in this workstation environment, so live `kind`/Flux cluster reconciliation and Helm chart linting should be verified during first cluster bootstrap (`./gitops/bootstrap/bootstrap.sh`).

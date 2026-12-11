# Chaos & Game-Day Playbook

Verification drills for the **Order & Inventory Fulfillment Platform** in `staging` (`http://localhost:30080`). Never run destructive chaos experiments against `prod` without an approved maintenance window.

---

## Game Day 1: HTTP Fault Injection (`FAULT_ERROR_RATE`) & Probe Immunity

**Objective:** Confirm `FAULT_ERROR_RATE` injects RFC 9457 `500` responses on `/api/**`, leaves `/actuator/health/liveness` unaffected, and triggers `HighErrorRate`.

1. Update `gitops/apps/staging/order-service.yaml` setting `FAULT_ERROR_RATE: "1"` (or `"0.2"` for partial error rate), commit, and reconcile Flux:
   ```bash
   flux reconcile kustomization flux-system --with-source
   flux reconcile kustomization apps-staging --with-source
   ```
2. Verify `/api/orders` returns `500` `application/problem+json`:
   ```bash
   curl -i -H "Authorization: Bearer $JWT" http://localhost:30080/api/orders
   ```
3. Verify probes stay `200 UP` inside the pod:
   ```bash
   kubectl exec -n staging deploy/order-service -- \
     wget -qO- http://localhost:8080/actuator/health/liveness
   ```
4. Check Prometheus/Alertmanager for `HighErrorRate` firing, then revert `FAULT_ERROR_RATE: "0"`.

---

## Game Day 2: Consumer Delay (`FAULT_CONSUMER_DELAY_MS`) & Gateway Timeout (`504`)

**Objective:** Verify saga lag builds safely under slow consumption (`KafkaConsumerLagHigh`) and gateway returns `504` on downstream hangs without socket leaks.

1. Set `FAULT_CONSUMER_DELAY_MS: "2000"` in `gitops/apps/staging/inventory-service.yaml` and reconcile.
2. Run `k6 run loadtest/order-saga.js` against `http://localhost:30080`.
3. Observe `kafka_consumergroup_lag` rising in Grafana (`Order Platform Overview`) and verify all orders still settle cleanly to `CONFIRMED` without negative stock or duplicate reservations.
4. Revert `FAULT_CONSUMER_DELAY_MS: "0"`.

---

## Game Day 3: Kafka Outage & Outbox Catch-Up + DLT Routing

**Objective:** Prove transactional outbox durability when Kafka is down and verify dead-letter topic routing on malformed events.

1. Scale Kafka down temporarily or pause the broker in `staging`/local Compose:
   ```bash
   podman compose stop kafka
   ```
2. Send `POST /api/orders` with a valid JWT and `Idempotency-Key`. Confirm the API still returns `202 Accepted` and persists both `orders` and `outbox_events` (`published_at IS NULL`).
3. Restart Kafka (`podman compose start kafka`) and observe the outbox poller publishing pending rows (`OutboxBacklogHigh` clears) and the order transitioning to `CONFIRMED`.
4. Publish a malformed JSON payload to `staging.order-events.v1` and verify `inventory-service` routes it to `staging.order-events.v1.dlt` on the same partition without blocking subsequent valid orders (`KafkaDLTMessages` fires).

---

## Game Day 4: GitOps Drift Detection & Rollback Drill

**Objective:** Verify Flux `driftDetection: enabled` reverts manual cluster mutations and `git revert` cleanly rolls back a release.

1. Mutate the live Deployment in `staging`:
   ```bash
   kubectl scale deployment/order-service -n staging --replicas=3
   flux reconcile helmrelease order-service -n staging
   kubectl get deployment/order-service -n staging
   ```
   Expected: Flux reverts `replicas` back to `1`.
2. Practice rollback using `docs/runbook-rollback.md` Section 1 (`git revert <sha>`) and verify pods return to the previous `appVersion` and digest.

---

## Game Day 5: NetworkPolicy Isolation Check

**Objective:** Verify `order-service` and `inventory-service` accept port `8080` traffic only from `edge-gateway` and `monitoring`.

1. Launch a temporary debug pod in `staging` without the `edge-gateway` label and attempt to connect directly to `order-service:8080`:
   ```bash
   kubectl run nettest -n staging --rm -it --restart=Never \
     --image=curlimages/curl:8.10.1 -- \
     curl -m 5 -i http://order-service:8080/actuator/health/liveness
   ```
   Expected: connection times out / is blocked by `NetworkPolicy`.
2. Verify Prometheus (`monitoring` namespace) continues scraping `/actuator/prometheus` and `edge-gateway` continues proxying `/api/orders` and `/api/inventory`.

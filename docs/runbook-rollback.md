# Operations Runbook & Rollback Guide

Linked by `PrometheusRule` `order-platform` (`gitops/infrastructure/monitoring-config/order-platform-rules.yaml`).

---

## 1. Immediate Rollback Procedure (GitOps)

Every deployment to `staging` and `prod` is driven by commits updating `gitops/apps/<env>/*.yaml` (`image.digest` and `appVersion`). Rollback restores the prior commit in Git and lets Flux reconcile.

```bash
# 1. Identify the promote commit that introduced the regression
git log --oneline -n 10 -- gitops/apps/prod

# 2. Revert the promote commit (keep [skip ci] in commit message if editing manually)
git revert <promote-commit-sha> --no-edit
git push origin main

# 3. Trigger immediate Flux reconciliation instead of waiting up to 10 minutes
flux reconcile kustomization flux-system --with-source
flux reconcile kustomization apps-prod --with-source

# 4. Verify rollout and pod health
kubectl rollout status deployment/edge-gateway -n prod
kubectl rollout status deployment/order-service -n prod
kubectl rollout status deployment/inventory-service -n prod
```

### Emergency Manual Intervention (Bypassing Drift Detection Temporarily)

`HelmRelease` resources enable `driftDetection: mode: enabled`. Manual `kubectl scale` or `kubectl set image` edits will be reverted by Flux unless the release is suspended first:

```bash
flux suspend helmrelease <service> -n prod
# Perform emergency kubectl action, then commit the permanent fix to Git before resuming:
flux resume helmrelease <service> -n prod
```

---

## 2. Alert Triage Playbooks

### `HighErrorRate` (`severity: critical`)
- **Symptom:** > 5% of non-actuator HTTP requests returning `5xx` over 5 minutes.
- **First checks:**
  1. Check recent deploys: `git log -n 5 --oneline -- gitops/apps/<env>`
  2. Inspect logs in Loki/kubectl:
     ```bash
     kubectl logs -n <env> deploy/edge-gateway --tail=100
     kubectl logs -n <env> deploy/order-service --tail=100
     ```
  3. Confirm whether `FAULT_ERROR_RATE` is non-zero in the service's `HelmRelease` (`gitops/apps/<env>/<svc>.yaml`).
  4. Check DB connectivity (`order-db` / `inventory-db` pod readiness) and `503`/`504` gateway upstream errors.
- **Mitigation:** If caused by a recent release, execute Section 1 rollback immediately.

### `HighLatencyP95` (`severity: warning`)
- **Symptom:** p95 HTTP request latency > 1s over 5 minutes.
- **First checks:**
  1. Open Grafana **Order Platform Overview** (`order-platform-dashboard`) and filter by `namespace`.
  2. Query Tempo by slow trace (`duration > 1s`) or jump from Loki JSON log `trace_id` to Tempo span graph.
  3. Check `FAULT_CONSUMER_DELAY_MS`, Hikari connection pool saturation, and DB pod CPU/memory throttling.

### `KafkaConsumerLagHigh` (`severity: warning`)
- **Symptom:** Consumer group lag > 50 messages for 2 minutes.
- **First checks:**
  1. Check Kafka pod and Strimzi operator status:
     ```bash
     kubectl get kafka,kafkanodepool,kafkatopic -n kafka
     kubectl get pods -n kafka
     ```
  2. Inspect consumer logs in `order-service` and `inventory-service` for retry loops (`1000ms` fixed backoff x 3) or `FAULT_CONSUMER_DELAY_MS`.
  3. Verify `order-db` / `inventory-db` health (slow consumer transactions back up Kafka offsets).

### `KafkaDLTMessages` (`severity: warning`)
- **Symptom:** New records arrived on `<env>.order-events.v1.dlt` or `<env>.inventory-events.v1.dlt`.
- **First checks:**
  1. Inspect consumer `ERROR` logs in `order-service` or `inventory-service` around the alert timestamp (filter by `level=ERROR` in Loki).
  2. Peek at DLT messages without committing offsets:
     ```bash
     kubectl exec -n kafka order-platform-kafka-dual-role-0 -- \
       /opt/kafka/bin/kafka-console-consumer.sh \
       --bootstrap-server localhost:9092 \
       --topic <env>.order-events.v1.dlt \
       --from-beginning --max-messages 10 \
       --property print.key=true --property print.headers=true
     ```
  3. Determine whether the root cause is a poison-pill schema mismatch or downstream outage, fix/deploy, and replay validated records if needed.

### `OutboxBacklogHigh` (`severity: critical`)
- **Symptom:** `outbox_pending_events > 100` for 2 minutes in `staging` or `prod`.
- **Means:** `order-service` or `inventory-service` is committing business transactions to PostgreSQL, but the `@Scheduled` outbox poller cannot publish to Kafka (`published_at IS NULL` rows accumulating).
- **First checks:**
  1. Verify Kafka cluster health in `kafka` namespace (`kubectl get pods -n kafka`).
  2. Check outbox backlog directly in PostgreSQL:
     ```bash
     kubectl exec -n <env> order-db-0 -- \
       psql -U order_svc -d orders_db -c \
       "SELECT count(*), min(created_at) FROM outbox_events WHERE published_at IS NULL;"
     ```
  3. Inspect `order-service` / `inventory-service` logs for `KafkaException` / broker timeouts.
- **Recovery:** Restore Kafka availability; the outbox poller claims rows via `FOR UPDATE SKIP LOCKED` and drains the backlog automatically without data loss.

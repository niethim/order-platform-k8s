# inventory-service

Manages SKU stock levels (`PUT/GET /api/inventory/{sku}`), consumes `${APP_ENV}.order-events.v1` idempotently via `processed_events`, performs conditional atomic stock reservation (`available_qty >= quantity`), and publishes `InventoryReserved` / `InventoryRejected` events via a transactional outbox (`FOR UPDATE SKIP LOCKED`) to `${APP_ENV}.inventory-events.v1`.

## Configuration

| Environment Variable | Default | Description |
| :--- | :--- | :--- |
| `SERVER_PORT` | `8080` | HTTP port |
| `APP_ENV` | `local` | Topic & consumer group prefix (`<env>.order-events.v1`) |
| `DB_HOST` | `localhost` | PostgreSQL host |
| `DB_PORT` | `5432` | PostgreSQL port |
| `POSTGRES_DB` | `inventory_db` | Database name |
| `POSTGRES_USER` | `inventory_svc` | Database user |
| `POSTGRES_PASSWORD` | `inventory_svc` | Database password |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `FAULT_ERROR_RATE` | `0` | Chaos HTTP 500 rate `[0, 1]` for `/api/**` |
| `FAULT_CONSUMER_DELAY_MS` | `0` | Chaos artificial consumer delay (`>= 0` ms) |
| `OTEL_SERVICE_NAME` | `inventory-service` | OpenTelemetry & ECS service name |

## Running Tests

```bash
export DOCKER_HOST=unix:///run/user/$(id -u)/podman/podman.sock
export TESTCONTAINERS_RYUK_DISABLED=true
./mvnw -B verify
```

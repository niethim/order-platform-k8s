# order-service

Spring Boot 4.2 (Java 25) microservice handling order creation, idempotency, transactional outbox publishing, and saga completion via Kafka.

## Endpoints

- `POST /api/orders` — Create an order (`202 Accepted` new, `200 OK` exact idempotent replay, `409 Conflict` payload mismatch). Requires `X-Customer-Id` (36-char UUID) and `Idempotency-Key` (`1..64` chars `[A-Za-z0-9._-]`).
- `GET /api/orders/{orderId}` — Fetch single order scoped to `X-Customer-Id`.
- `GET /api/orders?page=0&size=20` — Paginated customer orders sorted `createdAt DESC, id ASC` (`REPEATABLE_READ`).
- `GET /actuator/health/liveness`, `GET /actuator/health/readiness`, `GET /actuator/prometheus`.

## Configuration

| Variable | Default | Description |
| :--- | :--- | :--- |
| `DB_HOST`, `DB_PORT`, `POSTGRES_DB` | `localhost`, `5432`, `orders_db` | PostgreSQL connection |
| `POSTGRES_USER`, `POSTGRES_PASSWORD` | `order_svc`, `order_svc` | Database credentials |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `APP_ENV` | `local` | Topic & consumer-group prefix |
| `FAULT_ERROR_RATE` | `0` | HTTP 500 fault rate on `/api/**` (`[0, 1]`) |
| `FAULT_CONSUMER_DELAY_MS` | `0` | Artificial Kafka consumer delay in ms (`>= 0`) |

## Verification

With rootless Podman:

```bash
export DOCKER_HOST=unix:///run/user/1000/podman/podman.sock
export TESTCONTAINERS_RYUK_DISABLED=true
./mvnw -B verify
```

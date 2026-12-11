# edge-gateway

API Edge Gateway for the Order & Inventory Fulfillment Platform built with Java 25, Spring Boot 4.2.0, and Spring Cloud Gateway Server WebMVC (`2026.0.0`).

## Responsibilities

- Routes `/api/orders` and `/api/orders/**` to `ORDER_SERVICE_URL`
- Routes `/api/inventory` and `/api/inventory/**` to `INVENTORY_SERVICE_URL`
- Verifies Bearer HS256 JWTs (`iss == "capstone-auth"`, `exp >= now - 30s`, `iat <= now + 30s`, strict 36-char UUID `sub`, optional string `email`)
- Strips client-supplied `X-Customer-Id` and `X-Customer-Email`, then injects verified claims
- Forces upstream `HTTP/1.1` and maps upstream connect/read failures to RFC 9457 `503` / `504` (`application/problem+json`)
- Supports chaos fault injection on `/api/**` (never `/actuator/**`) via `FAULT_ERROR_RATE`
- Emits ECS JSON structured logs and exposes `/actuator/health/{liveness,readiness}` and `/actuator/prometheus`

## Environment Variables

| Variable | Default | Description |
| :--- | :--- | :--- |
| `SERVER_PORT` | `8080` | HTTP server listen port |
| `ORDER_SERVICE_URL` | `http://localhost:8081` | Upstream `order-service` base URL |
| `INVENTORY_SERVICE_URL` | `http://localhost:8082` | Upstream `inventory-service` base URL |
| `JWT_SECRET` | _(required)_ | HS256 shared secret (`>= 32` UTF-8 bytes; fails startup otherwise) |
| `GATEWAY_CONNECT_TIMEOUT_MS` | `2000` | Downstream HTTP connect timeout in ms |
| `GATEWAY_RESPONSE_TIMEOUT_MS` | `10000` | Downstream HTTP response timeout in ms |
| `FAULT_ERROR_RATE` | `0` | Fault injection probability `[0, 1]` on `/api/**` (fails startup if invalid) |
| `APP_VERSION` | `0.1.0` | `service.version` ECS log field |
| `APP_ENV` | `local` | `service.environment` ECS log field |

## Running Tests

```bash
./mvnw -B verify
```

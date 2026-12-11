CREATE TABLE orders (
    id              UUID PRIMARY KEY,
    customer_id     UUID NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    sku             VARCHAR(64) NOT NULL,
    quantity        INT NOT NULL CHECK (quantity > 0),
    status          VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED')),
    failure_reason  VARCHAR(200),
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_orders_customer_idem UNIQUE (customer_id, idempotency_key)
);

CREATE INDEX idx_orders_customer_created
    ON orders (customer_id, created_at DESC, id ASC);

CREATE TABLE outbox_events (
    id           UUID PRIMARY KEY,
    aggregate_id UUID NOT NULL,
    topic        VARCHAR(128) NOT NULL,
    event_type   VARCHAR(64) NOT NULL,
    payload      TEXT NOT NULL,
    traceparent  VARCHAR(128),
    created_at   TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_unpublished
    ON outbox_events (created_at ASC)
    WHERE published_at IS NULL;

CREATE TABLE IF NOT EXISTS orders (
                                      id             UUID          PRIMARY KEY,
                                      user_id        VARCHAR(64)   NOT NULL,
    amount         NUMERIC(18,2) NOT NULL CHECK (amount > 0),
    description    VARCHAR(255),
    status         VARCHAR(24)   NOT NULL,   -- PENDING_PAYMENT | PAID | PAYMENT_FAILED
    failure_reason VARCHAR(32),
    payment_id     UUID,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
    );

CREATE INDEX IF NOT EXISTS idx_orders_user ON orders (user_id, created_at DESC);

-- Transactional Inbox: дедупликация входящих payment-событий (заработает на шаге 5)
CREATE TABLE IF NOT EXISTS inbox (
                                     message_id  UUID        PRIMARY KEY,
                                     event_type  VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
    );

-- Transactional Outbox: событие коммитится ВМЕСТЕ с заказом
CREATE TABLE IF NOT EXISTS outbox (
                                      id           UUID        PRIMARY KEY,
                                      aggregate_id UUID        NOT NULL,
                                      event_type   VARCHAR(64) NOT NULL,
    routing_key  VARCHAR(64) NOT NULL,
    payload      TEXT        NOT NULL,
    status       VARCHAR(16) NOT NULL DEFAULT 'NEW',   -- NEW | SENDING | SENT | FAILED
    attempts     INT         NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
    );

CREATE INDEX IF NOT EXISTS idx_outbox_pending ON outbox (status, created_at);
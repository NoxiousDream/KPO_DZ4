-- Счёт пользователя. version — счётчик для Compare-And-Swap.
CREATE TABLE IF NOT EXISTS accounts (
                                        user_id    VARCHAR(64)   PRIMARY KEY,
    balance    NUMERIC(18,2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
    version    BIGINT        NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ   NOT NULL DEFAULT now()
    );

-- Факт оплаты заказа. UNIQUE(order_id) — второй слой exactly-once:
-- даже если придёт ДРУГОЕ сообщение по тому же заказу, второй записи не будет.
CREATE TABLE IF NOT EXISTS payments (
                                        id         UUID          PRIMARY KEY,
                                        order_id   UUID          NOT NULL UNIQUE,
                                        user_id    VARCHAR(64)   NOT NULL,
    amount     NUMERIC(18,2) NOT NULL,
    status     VARCHAR(16)   NOT NULL,
    reason     VARCHAR(32),
    created_at TIMESTAMPTZ   NOT NULL DEFAULT now()
    );

-- Transactional Inbox: первый слой exactly-once (дедупликация доставки).
CREATE TABLE IF NOT EXISTS inbox (
                                     message_id  UUID        PRIMARY KEY,
                                     event_type  VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
    );

-- Transactional Outbox: событие коммитится вместе с бизнес-изменением.
CREATE TABLE IF NOT EXISTS outbox (
                                      id           UUID        PRIMARY KEY,
                                      aggregate_id UUID        NOT NULL,
                                      event_type   VARCHAR(64) NOT NULL,
    routing_key  VARCHAR(64) NOT NULL,
    payload      TEXT        NOT NULL,
    status       VARCHAR(16) NOT NULL DEFAULT 'NEW',
    attempts     INT         NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
    );

CREATE INDEX IF NOT EXISTS idx_outbox_pending ON outbox (status, created_at);
CREATE INDEX IF NOT EXISTS idx_payments_user  ON payments (user_id, created_at);
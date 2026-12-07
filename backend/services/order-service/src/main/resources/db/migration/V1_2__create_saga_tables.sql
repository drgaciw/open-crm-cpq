-- =====================================================
-- Flyway Migration V1_2: Quote-to-Revenue Saga Tables, Inbox & Outbox
-- =====================================================
-- DRG-505 / SAGA-01 (ADR-024, ADR-025 D-02/D-03/D-05, ADR-027, ADR-018 D6).
-- Lives exclusively in the `orders` schema owned by order-service.
-- Completed sagas and step logs are retained forever for the skeleton (DRG-505 Q4).
--
-- Rollback: db/rollback/V1_2__drop_saga_tables.sql (manual, never on the Flyway location).
-- =====================================================

CREATE TABLE IF NOT EXISTS orders.saga_instance (
    id                    UUID         PRIMARY KEY,
    saga_type             VARCHAR(64)  NOT NULL,
    correlation_id        VARCHAR(128) NOT NULL,
    quote_id              VARCHAR(128) NOT NULL,
    tenant_id             VARCHAR(128),
    state                 VARCHAR(32)  NOT NULL,
    current_step          VARCHAR(64),
    current_attempt       INTEGER      NOT NULL DEFAULT 0,
    compensation_step     VARCHAR(64),
    compensation_attempt  INTEGER      NOT NULL DEFAULT 0,
    completed_steps       TEXT         NOT NULL DEFAULT '[]',
    compensated_steps     TEXT         NOT NULL DEFAULT '[]',
    skipped_steps         TEXT         NOT NULL DEFAULT '[]',
    version               BIGINT       NOT NULL DEFAULT 0,
    deadline_at           TIMESTAMPTZ,
    remaining_deadline_ms BIGINT,
    hold_reason           VARCHAR(64),
    pre_hold_state        VARCHAR(32),
    payload_json          TEXT         NOT NULL,
    last_error            TEXT,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    completed_at          TIMESTAMPTZ,
    CONSTRAINT uq_saga_instance_type_correlation UNIQUE (saga_type, correlation_id),
    CONSTRAINT ck_saga_instance_state CHECK (
        state IN ('RUNNING', 'ON_HOLD', 'COMPENSATING', 'COMPLETED', 'COMPENSATED', 'NEEDS_ATTENTION')
    ),
    CONSTRAINT ck_saga_instance_pre_hold_state CHECK (
        pre_hold_state IS NULL OR pre_hold_state IN ('RUNNING', 'COMPENSATING')
    )
);

CREATE INDEX IF NOT EXISTS idx_saga_instance_due_deadlines
    ON orders.saga_instance (deadline_at, id)
    WHERE state IN ('RUNNING', 'COMPENSATING') AND deadline_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_saga_instance_tenant_state
    ON orders.saga_instance (tenant_id, state);

CREATE INDEX IF NOT EXISTS idx_saga_instance_quote_id
    ON orders.saga_instance (quote_id);

COMMENT ON TABLE orders.saga_instance IS 'DRG-505 / ADR-025 D-03: persisted process manager state, one Q2R saga per quoteId.';

CREATE TABLE IF NOT EXISTS orders.saga_step_log (
    id             UUID         PRIMARY KEY,
    saga_id        UUID         NOT NULL REFERENCES orders.saga_instance (id),
    tenant_id      VARCHAR(128),
    step_name      VARCHAR(64)  NOT NULL,
    step_class     VARCHAR(32)  NOT NULL,
    direction      VARCHAR(16)  NOT NULL,
    command_name   VARCHAR(64),
    command_id     UUID,
    attempt        INTEGER      NOT NULL DEFAULT 0,
    outcome        VARCHAR(32)  NOT NULL,
    correlation_id VARCHAR(128),
    causation_id   VARCHAR(128),
    error_message  TEXT,
    actor          VARCHAR(255),
    reason         TEXT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_saga_step_log_class CHECK (
        step_class IN ('COMPENSATABLE', 'PIVOT', 'RETRIABLE')
    ),
    CONSTRAINT ck_saga_step_log_direction CHECK (
        direction IN ('FORWARD', 'COMPENSATION', 'LIFECYCLE')
    )
);

CREATE INDEX IF NOT EXISTS idx_saga_step_log_saga_created
    ON orders.saga_step_log (saga_id, created_at, id);

CREATE INDEX IF NOT EXISTS idx_saga_step_log_tenant
    ON orders.saga_step_log (tenant_id, saga_id);

COMMENT ON TABLE orders.saga_step_log IS 'DRG-505 / ADR-025 D-03: append-only log of saga step dispatches, outcomes, compensations and manual actions.';

-- ADR-018 D6: claim-once consumer inbox (used by KafkaInbox.claim / claimKey).
CREATE TABLE IF NOT EXISTS orders.processed_events (
    consumer_group VARCHAR(100) NOT NULL,
    event_id       VARCHAR(200) NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (consumer_group, event_id)
);

CREATE INDEX IF NOT EXISTS idx_processed_events_processed_at
    ON orders.processed_events (processed_at);

-- ADR-018 D1/D4: transactional outbox table matching com.opencrm.common.event.OutboxEvent JPA entity
-- (relay remains off by default per ADR-025 D-07; COMMAND contracts wait for DRG-464 per DRG-505 Q3).
CREATE TABLE IF NOT EXISTS orders.outbox_events (
    id              BIGSERIAL    PRIMARY KEY,
    uuid            VARCHAR(36)  NOT NULL UNIQUE,
    aggregate_type  VARCHAR(100) NOT NULL,
    aggregate_id    VARCHAR(100) NOT NULL,
    event_type      VARCHAR(100) NOT NULL,
    payload         TEXT         NOT NULL,
    published       BOOLEAN      NOT NULL DEFAULT FALSE,
    published_at    TIMESTAMPTZ,
    error_message   VARCHAR(500),
    retry_count     INTEGER      NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ,
    created_by      VARCHAR(100),
    updated_by      VARCHAR(100),
    version         BIGINT       NOT NULL DEFAULT 0,
    is_deleted      BOOLEAN      NOT NULL DEFAULT FALSE,
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    next_attempt_at TIMESTAMPTZ,
    topic           VARCHAR(255),
    event_version   INTEGER,
    correlation_id  VARCHAR(100),
    causation_id    VARCHAR(100),
    actor           VARCHAR(255),
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED', 'SKIPPED'))
);

CREATE INDEX IF NOT EXISTS idx_outbox_published ON orders.outbox_events (published);
CREATE INDEX IF NOT EXISTS idx_outbox_event_type ON orders.outbox_events (event_type);
CREATE INDEX IF NOT EXISTS idx_outbox_pending ON orders.outbox_events (id) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_outbox_unpublished_aggregate
    ON orders.outbox_events (aggregate_type, aggregate_id, id) WHERE status <> 'PUBLISHED';

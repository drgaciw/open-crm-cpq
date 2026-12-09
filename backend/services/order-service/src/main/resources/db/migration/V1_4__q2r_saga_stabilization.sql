-- =====================================================
-- Flyway Migration V1_4: Q2R Saga Stabilization (DRG-1018)
-- =====================================================
-- Additive schema changes supporting five Q2R saga & order command-handler fixes (GH #1340):
--   1. orders.saga_instance.retry_ready_at + partial index for durable backoff enforcement
--      before dispatching retry attempts.
--   2. orders.order_cancellation_fences for atomic business-key cancellation fencing when
--      CancelOrder arrives before a delayed SubmitOrder.
--   3. orders.saga_held_replies for durable buffering of participant replies arriving while
--      a saga is ON_HOLD so releaseHold replays completed work instead of dropping it.
--
-- Rollback: db/rollback/V1_4__revert_q2r_saga_stabilization.sql (manual, non-CASCADE).
-- =====================================================

ALTER TABLE orders.saga_instance
    ADD COLUMN IF NOT EXISTS retry_ready_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_saga_instance_due_retries
    ON orders.saga_instance (retry_ready_at, id)
    WHERE state IN ('RUNNING', 'COMPENSATING') AND retry_ready_at IS NOT NULL;

CREATE TABLE IF NOT EXISTS orders.order_cancellation_fences (
    source_type         VARCHAR(32)  NOT NULL,
    source_id           VARCHAR(128) NOT NULL,
    source_amendment_no INTEGER      NOT NULL DEFAULT 0,
    tenant_id           VARCHAR(128),
    command_id          VARCHAR(128) NOT NULL,
    saga_id             VARCHAR(128),
    reason              TEXT,
    cancelled_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (source_type, source_id, source_amendment_no),
    CONSTRAINT ck_order_cancel_fences_source_type CHECK (source_type IN ('QUOTE', 'CONTRACT')),
    CONSTRAINT ck_order_cancel_fences_amendment_no CHECK (source_amendment_no >= 0)
);

CREATE INDEX IF NOT EXISTS idx_order_cancellation_fences_tenant
    ON orders.order_cancellation_fences (tenant_id, source_type, source_id);

COMMENT ON TABLE orders.order_cancellation_fences IS
    'DRG-1018: atomic business-key cancellation fence preventing late SubmitOrder from creating a zombie SUBMITTED order after CancelOrder.';

CREATE TABLE IF NOT EXISTS orders.saga_held_replies (
    id             UUID         PRIMARY KEY,
    saga_id        UUID         NOT NULL REFERENCES orders.saga_instance (id),
    tenant_id      VARCHAR(128),
    step_name      VARCHAR(64)  NOT NULL,
    direction      VARCHAR(16)  NOT NULL,
    attempt        INTEGER      NOT NULL,
    command_id     UUID,
    reply_status   VARCHAR(32)  NOT NULL,
    retryable      BOOLEAN      NOT NULL DEFAULT FALSE,
    error_message  TEXT,
    causation_id   VARCHAR(128),
    received_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_saga_held_replies_key UNIQUE (saga_id, direction, step_name, attempt),
    CONSTRAINT ck_saga_held_replies_direction CHECK (direction IN ('FORWARD', 'COMPENSATION')),
    CONSTRAINT ck_saga_held_replies_status CHECK (reply_status IN ('SUCCEEDED', 'REJECTED'))
);

CREATE INDEX IF NOT EXISTS idx_saga_held_replies_saga_received
    ON orders.saga_held_replies (saga_id, received_at, id);

COMMENT ON TABLE orders.saga_held_replies IS
    'DRG-1018: durable buffer of participant step replies received while a Q2R saga is ON_HOLD, drained and replayed on releaseHold.';

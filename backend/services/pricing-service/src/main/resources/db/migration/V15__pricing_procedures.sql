SET search_path TO pricing;

-- DRG-432 (BC-03-02) pricing procedures: an ordered stage list, versioned per key.
--
-- Follows V13 (cost basis) and V14 (guidance bands).
--
-- version_number is a local integer starting at 1 per procedure_key. BC-18 (cross-service
-- configuration/model versioning) is not landed, so it is not a promoted BC-18 revision.
-- stages is a comma-separated list; position is execution order.
CREATE TABLE pricing_procedures (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    procedure_key VARCHAR(100) NOT NULL,
    version_number INTEGER NOT NULL,
    name VARCHAR(255) NOT NULL,
    stages VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL,
    released_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT pricing_procedures_key_version UNIQUE (procedure_key, version_number),
    CONSTRAINT pricing_procedures_version_positive CHECK (version_number > 0),
    CONSTRAINT pricing_procedures_status CHECK (status IN ('DRAFT', 'RELEASED')),
    CONSTRAINT pricing_procedures_released_at CHECK ((status = 'RELEASED') = (released_at IS NOT NULL))
);

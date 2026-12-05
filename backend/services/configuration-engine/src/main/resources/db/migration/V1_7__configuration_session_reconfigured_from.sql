-- =====================================================
-- Flyway Migration V1_7: ReconfigureFrom (DRG-429, BC-02-06)
-- =====================================================
-- Description: links a session started by ReconfigureFrom(hash) to the frozen configuration it was
-- pre-loaded from. The frozen session itself is never modified, so its configuration_hash is retained.
-- Both columns are nullable: sessions started by StartSession have no source.
-- =====================================================

ALTER TABLE configuration_sessions
    ADD COLUMN reconfigured_from_hash VARCHAR(64),
    ADD COLUMN reconfigured_from_session_id BIGINT REFERENCES configuration_sessions(id);

CREATE INDEX idx_config_session_reconfigured_from_hash ON configuration_sessions(reconfigured_from_hash);

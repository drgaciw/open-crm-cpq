-- =====================================================
-- Flyway Migration V1_8: ApplyDefaults (DRG-427, BC-02-04)
-- =====================================================
-- Description: records which selections of a session were filled by a default rather than chosen by the seller.
-- A row exists only while the selection is still a default; the seller selecting or removing it deletes the row.
-- =====================================================

CREATE TABLE configuration_defaulted_selections (
    session_id BIGINT NOT NULL,
    option_key VARCHAR(255) NOT NULL,
    PRIMARY KEY (session_id, option_key),
    FOREIGN KEY (session_id) REFERENCES configuration_sessions(id) ON DELETE CASCADE
);

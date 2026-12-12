-- DATA-DESTRUCTIVE manual rollback for V30__mailbox_sync_and_autocapture.sql (DRG-521 / DRG-522).
-- Explicit dependency-ordered drops in a single transaction.

BEGIN;

DROP INDEX IF EXISTS idx_contact_capture_suggestions_conn_status;
DROP TABLE IF EXISTS contact_capture_suggestions;

DROP INDEX IF EXISTS uq_activities_mailbox_calendar_event;
DROP INDEX IF EXISTS uq_activities_mailbox_email_thread;
DROP INDEX IF EXISTS idx_activities_mailbox_connection;

ALTER TABLE activities
    DROP COLUMN IF EXISTS mailbox_connection_id,
    DROP COLUMN IF EXISTS body_shared,
    DROP COLUMN IF EXISTS owner_user_id;

DROP INDEX IF EXISTS idx_mailbox_connections_tenant_user;
DROP TABLE IF EXISTS mailbox_connections;

DELETE FROM flyway_schema_history WHERE version = '30';

COMMIT;

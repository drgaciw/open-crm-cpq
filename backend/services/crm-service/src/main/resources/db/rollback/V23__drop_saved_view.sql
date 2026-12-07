-- DATA-DESTRUCTIVE: DROP TABLE saved_view permanently deletes every saved list view.
-- Exact rollback of V23__saved_view. Not a Flyway migration.
-- db/rollback is outside classpath:db/migration.
-- Does not drop field_definition, field_option, field_value or any object from V1 through V22.
-- Run in the crm schema. This script does not change flyway_schema_history.

SET search_path TO crm;

DROP INDEX IF EXISTS idx_saved_view_tenant_entity_visibility;
DROP TABLE IF EXISTS saved_view;

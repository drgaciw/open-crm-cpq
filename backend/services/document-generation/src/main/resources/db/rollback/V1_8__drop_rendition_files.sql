-- Manual rollback for V1_8__create_rendition_files.sql.
-- Flyway Community does not run this script. Deploy the previous document-generation build first, apply this in the
-- document schema, then remove the 1.8 row from flyway_schema_history before a later redeploy of V1_8.
-- This destroys every stored rendition file and its hash. Export them first if any must be kept.

DROP TABLE IF EXISTS rendition_files;
DROP FUNCTION IF EXISTS reject_rendition_file_change();

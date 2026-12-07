-- DATA-DESTRUCTIVE: DROP TABLE contact_consent permanently deletes every recorded consent and revocation.
-- Running it is an owner data gate (G04). Exact rollback of V26__contact_consent. Not a Flyway migration.
-- db/rollback is outside classpath:db/migration.
-- Does not drop any object from V1 through V23.
-- Run in the crm schema. This script does not change flyway_schema_history.

SET search_path TO crm;

DROP TRIGGER IF EXISTS trg_contact_consent_no_delete ON contact_consent;
DROP TRIGGER IF EXISTS trg_contact_consent_no_update ON contact_consent;
DROP INDEX IF EXISTS idx_contact_consent_current;
DROP TABLE IF EXISTS contact_consent;
DROP FUNCTION IF EXISTS reject_contact_consent_mutation();

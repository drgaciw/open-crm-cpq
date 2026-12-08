-- DRG-556 / DEC-018: additive perpetual licence + maintenance linkage on contract_lines.
-- Enforces license_model domain, derived is_permanent invariant (A2 / OQ-556-2), required
-- related_perpetual_line_id for MAINTENANCE only (A3 / OQ-556-6), same-agreement active perpetual
-- target and equal-quantity match via trigger (A3 / A5 / OQ-556-3 / OQ-556-7).
-- No hardcoded SET search_path (matches V1_29..V1_32). Zero DRG-571 pricing formulas or 20% seeding.
-- Rollback: db/rollback/V1_33__revert_perpetual_maintenance_linkage.sql

ALTER TABLE contract_lines
    ADD COLUMN license_model varchar(32) NOT NULL DEFAULT 'SUBSCRIPTION',
    ADD COLUMN is_permanent boolean NOT NULL DEFAULT false,
    ADD COLUMN related_perpetual_line_id uuid REFERENCES contract_lines (id),
    ADD CONSTRAINT chk_contract_lines_license_model
        CHECK (license_model IN ('PERPETUAL', 'TERM_LICENSE', 'MAINTENANCE', 'SUBSCRIPTION')),
    ADD CONSTRAINT chk_contract_lines_is_permanent
        CHECK (is_permanent = (license_model = 'PERPETUAL')),
    ADD CONSTRAINT chk_contract_lines_maintenance_link
        CHECK ((license_model = 'MAINTENANCE' AND related_perpetual_line_id IS NOT NULL)
            OR (license_model <> 'MAINTENANCE' AND related_perpetual_line_id IS NULL)),
    ADD CONSTRAINT chk_contract_lines_no_self_link
        CHECK (related_perpetual_line_id IS NULL OR related_perpetual_line_id <> id);

CREATE INDEX idx_contract_lines_related_perpetual
    ON contract_lines (related_perpetual_line_id)
    WHERE related_perpetual_line_id IS NOT NULL;

CREATE OR REPLACE FUNCTION contract_lines_validate_perpetual_link()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    parent_row RECORD;
BEGIN
    IF NEW.license_model = 'MAINTENANCE' AND NEW.related_perpetual_line_id IS NOT NULL THEN
        SELECT id, tenant_id, contract_id, license_model, is_permanent, status, quantity
          INTO parent_row
          FROM contract_lines
         WHERE id = NEW.related_perpetual_line_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'MAINTENANCE line % references missing related_perpetual_line_id %',
                NEW.id, NEW.related_perpetual_line_id
                USING ERRCODE = '23503';
        END IF;

        IF parent_row.tenant_id <> NEW.tenant_id OR parent_row.contract_id <> NEW.contract_id THEN
            RAISE EXCEPTION 'MAINTENANCE line % related_perpetual_line_id % must belong to the same tenant and contract',
                NEW.id, NEW.related_perpetual_line_id
                USING ERRCODE = '23514';
        END IF;

        IF parent_row.license_model <> 'PERPETUAL' OR parent_row.is_permanent IS DISTINCT FROM true THEN
            RAISE EXCEPTION 'MAINTENANCE line % related_perpetual_line_id % must reference a PERPETUAL permanent line',
                NEW.id, NEW.related_perpetual_line_id
                USING ERRCODE = '23514';
        END IF;

        IF parent_row.status NOT IN ('PENDING', 'ACTIVE') THEN
            RAISE EXCEPTION 'MAINTENANCE line % related_perpetual_line_id % must be PENDING or ACTIVE (was %)',
                NEW.id, NEW.related_perpetual_line_id, parent_row.status
                USING ERRCODE = '23514';
        END IF;

        IF parent_row.quantity <> NEW.quantity THEN
            RAISE EXCEPTION 'MAINTENANCE line % quantity % must equal related perpetual line % quantity %',
                NEW.id, NEW.quantity, NEW.related_perpetual_line_id, parent_row.quantity
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_contract_lines_validate_perpetual_link
    BEFORE INSERT OR UPDATE OF license_model, related_perpetual_line_id, quantity, contract_id ON contract_lines
    FOR EACH ROW
    EXECUTE FUNCTION contract_lines_validate_perpetual_link();

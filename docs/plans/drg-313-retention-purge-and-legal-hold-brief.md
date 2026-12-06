# DRG-313 retention purge and legal hold: decision brief

**Status:** Proposed. Not accepted.
**Owner decision:** ______ (drg) on ______
**Story:** [DRG-313](https://linear.app/drgamtd-workspace/issue/DRG-313) [BC-20-05] Retention policy and legal hold.
**Relates to:** [ADR-033](../adr/ADR-033-crm-record-archive-purge-suppression.md) (archive, purge, suppression), [ADR-036](../adr/ADR-036-account-tenant-ownership.md) (Proposed), DRG-306 / BC-19-02 (tenancy), DRG-516 / BC-12-11 (archive, purge and suppression, blocked by this story), DRG-309 (audit trail).
**Does not authorize:** a purge executor, a scheduled job, a flag change, a gateway route or any change to existing data.

Every choice below is recommended and pending owner confirmation.

## What the DRG-313 pull request does

- **Retention windows (AC1).** These live in CRM Flyway V25 `retention_policy`, with one row per tenant and record type.
  - Record types are `CONTACT`, `ORGANIZATION`, `DEAL` and `LEAD`.
  - The window is 1 to 3650 days. A tenant without a row uses the ADR-033 D-02 default of 90 days, held in code.
  - The routes are `GET /api/v1/retention/policies` and `PUT /api/v1/retention/policies/{recordType}`.
- **Legal holds (AC2, AC3).** These live in V25 `legal_hold`.
  - `POST /api/v1/retention/legal-holds` places a hold. A new hold returns 201 and writes one `LegalHoldPlaced` v1 outbox event in the same transaction. If the record is already held, it returns 200 and writes no event.
  - `POST /api/v1/retention/legal-holds/{holdId}/release` releases a hold. The row stays, with who released it and why.
  - A trigger refuses `DELETE` on the table. It allows only one change to a row: releasing an active hold.
- **ApplyRetentionPolicy is evaluation only.**
  - `RetentionEvaluator` classifies candidate records as `PURGE_ELIGIBLE`, `RETAINED`, `LEGAL_HOLD` or `NOT_ARCHIVED`. A hold wins whatever the record's age.
  - `LegalHoldService.assertPurgeAllowed` returns 409 `LEGAL_HOLD_ACTIVE` for a held record.
  - Neither writes anything.
- **Tenant and role.**
  - The tenant is the verified JWT `tid`, as in the fact ledger. A `tenant` query value must match it. Another tenant's hold answers 404.
  - Every route needs ADR-016 `Admin`. Service tokens are refused.
- **Audit trail.** `audit_entries` is not a record type. Its append-only triggers are unchanged, and a request naming it returns 400.

## Decisions for the owner

| # | Question | Recommendation | Why |
| --- | --- | --- | --- |
| D1 | Purge executor | A later story (DRG-516) builds it with `opencrm.crm.retention.purge.enabled=false` as the default and no schedule. Turning it on is gate G03. Running it on real data is gate G04. | ADR-033 D-02 wants a purge task. This story only needs the rule and the hold. |
| D2 | Race between evaluation and delete | The executor deletes with `... WHERE NOT EXISTS (SELECT 1 FROM crm.legal_hold h WHERE h.tenant = :t AND h.record_type = :type AND h.record_id = r.uuid AND h.released_at IS NULL)` in the same transaction that calls `assertPurgeAllowed`. | A hold placed between the evaluation and the delete must still win. |
| D3 | Where `archivedAt` comes from | Add an `archived_at` column with the ADR-033 D-01 ARCHIVED state in DRG-516. Do not use `updated_at` as a proxy. | `is_deleted` has no timestamp. `updated_at` moves on any later edit, so a proxy would shorten or lengthen retention silently. |
| D4 | Tenant of CRM records | Purge cannot be scoped by tenant until DRG-306 / ADR-036 gives organizations, contacts, deals and leads a verified tenant. Until then a purge would act across every tenant in the deployment. | Today `tid` is one value per deployment (ADR-016). This is why no route lists or evaluates real CRM rows. |
| D5 | Should a hold also block archive (soft delete)? | No. Archive is restorable (ADR-033 D-01), and a hold is about destruction. | The PR leaves `softDelete()` paths unchanged. No hard delete of a covered type exists on `main` today. |
| D6 | Hold on a record id that does not exist | Allow it. The id must be a UUID. | A lookup would reveal records across tenants (no tenant column), and a hold on an unknown id blocks nothing. |
| D7 | `LegalHoldReleased` event | Not in this PR. Add it in its own registry change if a consumer needs it. | Only `LegalHoldPlaced` is in the acceptance criteria. This follows the same reasoning as DRG-311 D15. |
| D8 | Writing holds and releases to the hash-chained audit trail | A follow-up. The hold row already records who and when, and the table refuses delete. | This would be the first writer of `AuditTrailService.append`. It runs at SERIALIZABLE and has no retry yet (see its Javadoc), so wiring it is a separate change. |
| D9 | Window bounds | 1 to 3650 days. | This keeps one tenant from setting an unbounded or zero window. Legal requirements may need a higher maximum, so confirm it. |
| D10 | Gateway route | Add `/api/v1/retention/**` to the crm route predicates in a follow-up, with the contract-matrix row. | DRG-901 did the same for saved views. Until then the routes are reachable only on the service port. |
| D11 | Event payload | The reason is not on the wire. | A reason can name a matter or a party, and consumers only need the fact of the hold. |

## Gates

- G03: enabling any purge flag.
- G04: running a purge, or running the V25 rollback script on a database that holds real holds. The rollback drops every hold.
- G01: merge.

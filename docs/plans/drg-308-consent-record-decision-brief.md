# DRG-308 — Consent and privacy record (BC-19-04) — open decisions

**Status:** Proposed
**Story:** DRG-308 ([BC-19-04] Consent and privacy record). **Parent:** DRG-278 (BC-19). **Blocks:** DRG-521.
**Related:** DRG-306 (tenancy brief), ADR-036 (Proposed), ADR-030 D-06, ADR-033, BC-20-05, DRG-309 (audit trail).
**Owner decision:** ____ (words) at ____ (time)

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

## 1. What the draft PR builds

- CRM Flyway `V26__contact_consent.sql`: a new, append-only `contact_consent` table. Additive; no existing row is
  read, changed or backfilled.
- `POST /api/v1/contacts/{contactId}/consents` (RecordConsent), `POST .../consents/{purpose}/revoke`
  (RevokeConsent) and `GET .../consents` (history, newest first).
- `ConsentRecorded` v1 on `cpq.crm.contact.consent-recorded`, written to the outbox in the same transaction as
  the row. Payload has ids only, no name or email.
- `ContactConsentService.isGranted(contact, purpose, tenant)` for in-process gating.

## 2. Decisions for drg

| # | Decision | What the PR does now | Options |
|---|---|---|---|
| D1 | **Contact ownership across tenants.** Contacts have no tenant column (DRG-306 / ADR-036). | Consent rows carry `tenant_id` from the verified JWT `tid` (the DRG-632 interim, as `crm_fact`). Every read and revoke is scoped to it. Tenant B never sees or revokes A's rows, but B can record its own consent on the same contact id. No first-claim rule, so no second claim ledger beside `crm_fact`. | (a) keep this until BC-19-02b adds `contacts.tenant_id`; (b) add a shared first-claim check over `crm_fact` and `contact_consent`; (c) wait for ADR-036 |
| D2 | **Purpose vocabulary.** Legal and product taxonomy. | Lower-case keys (`^[a-z][a-z0-9_.-]{0,63}$`), not a closed list. | (a) keep open keys; (b) a closed enum (for example `marketing_email`, `profiling`, `mailbox_capture`); (c) a tenant-configured list |
| D3 | **Revocation event shape.** The story names only `ConsentRecorded`. | One contract; `status` is `GRANTED` or `REVOKED`. Consumers must stop processing on `REVOKED`. | (a) keep one contract; (b) add `ConsentRevoked` v1 |
| D4 | **"Audited".** | The consent table is its own audit trail: append-only, with principal, source, server time and status. A trigger rejects UPDATE and DELETE, as V20 does for `audit_entries`. `AuditTrailService.append` is **not** called. It runs SERIALIZABLE over one global hash chain. Inside the consent transaction that isolation is not applied, so concurrent appends could fork the chain. | (a) keep the ledger as the evidence; (b) also append to `audit_entries` once a retry and isolation design exists for a second writer |
| D5 | **Erasure vs append-only.** | The delete trigger also blocks a hard purge. The `contact_id` foreign key also blocks a hard delete of a contact that has consent rows. Today contacts are only soft-deleted (`ContactService.java:164`), and crm-service main code has no hard delete of contacts. | ADR-033 / BC-20-05 decide how consent evidence is erased or kept. A purge of these rows is G04 |
| D6 | **Who may record or revoke.** | Any authenticated caller with a `tid`, person or service (the same as the fact ledger). | Restrict to a role, or to persons only |
| D7 | **Capture time.** | `occurred_at` is the server time. A client cannot backdate it. | Add an optional client `capturedAt` (for example a form submit time) beside it |

No recommendation is made on D1, D2 or D5: they are owner product and legal choices.

## 3. Not done

- No change to `contacts`, no backfill, no flag, no deploy, no Kafka topic provisioning outside the registry.
- No consumer yet. DRG-521 (mailbox sync) should call `isGranted` or consume the event.
- No Angular UI.

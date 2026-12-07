# DRG-306 — Tenant provisioning and tenancy isolation (BC-19-02) — Decision brief

**Status:** Proposed
**Story:** DRG-306 ([BC-19-02] Provision tenant and enforce tenancy isolation). **Parent:** DRG-278 (BC-19). **Related:** DRG-299, DRG-630 / ADR-036, DRG-632.
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `976662c3`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Why this is a brief, not code

DRG-306 has three acceptance criteria:

1. Every aggregate carries `tenantId` and every repository query is tenant-scoped.
2. A cross-tenant read attempt fails a mandatory integration test.
3. `TenantProvisioned` is emitted (by a `ProvisionTenant` command).

AC3 needs a tenant authority. That authority is an open owner decision:

- [ADR-036](../adr/ADR-036-account-tenant-ownership.md) is **Proposed** and "authorizes no code". It says
  "No tenant service exists, because BC-19-02 / DRG-306 is in Backlog".
- ADR-036 open question 1, the tenant id format (a UUID we mint, or an external customer id), has
  "no recommendation".
- ADR-036 D-07 says moving tenant ownership to BC-19 "would require a later decision".
- [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md) trusts one tenant-specific Entra issuer
  per deployment. So the `tid` claim used today is one value per deployment, not one per customer.

Building `ProvisionTenant` now would mean choosing the owning service, the id format and the trust model
without an accepted ADR. That is implementing around G07, so this lane stops here.

AC1 is also far larger than its 5-point estimate. It touches 12 services, and adding a tenant to existing
rows is a backfill (G04).

## 2. What `main` already has (verified at `976662c3`)

### AC1: aggregates carry a tenant and queries are scoped — **not met**

Interim source everywhere: the caller's Entra `tid` (DRG-632, ratified 2026-10-23 as a deliberate interim).

| Service | Tenant on aggregates | Evidence |
|---|---|---|
| quote-service | `quotes.tenant_id`, **nullable** (null for service tokens, dev mode and older rows) | `V1_13__quote_tenant_id.sql:13-16`; `QuoteTenantResolver.java:7,16` |
| quote-service queries | Scoped finders exist, but unscoped ones remain and are still called from main code (e.g. `QuoteService`) | `QuoteRepository.java:21,23,25` (scoped) vs `:19,28,30` (`findByIdAndDeletedFalse`, `findByUuidAndDeletedFalse`, `findByQuoteNumberAndDeletedFalse`); `:44` documents the expiry sweep as deliberately cross-tenant |
| product-service | product tenant and catalog versions | `V1_9__product_tenant_and_effective_dates.sql`, `V1_10__catalog_versions.sql`; `ProductTenantResolver.java:7-20` |
| configuration-engine | configuration session tenant | `V1_5__configuration_session_catalog_tenant.sql`; `ConfigurationSessionTenantResolver.java:7,18` |
| approval-routing | approval requests, matrix, policy exceptions, decision records | `V1_13`–`V1_18` migrations |
| contract-asset-management | subscriptions, contract lines, documents, renewal policy, asset receipts | `V1_18__subscription_tenant_id.sql` and others |
| ai-service | agent tasks, ledger, selling profiles | `V3`, `V4`, `V5` migrations |
| crm-service | **only** `crm_fact`; leads, deals, contacts and organizations have no tenant | `V19__crm_fact.sql:11`; `FactTenantResolver.java:19-20` ("Until ADR-036 lands, contacts and organizations have no tenant column"); ADR-032 line 52 ("`crm-service` has no tenant") |
| pricing-service | audit entries only | `V16__audit_entries.sql` |
| document-generation | clause library only | `V1_5__create_clause_library.sql` |
| pricebook-service | **none** (no `tenant` reference in `src/main`) | grep |
| authorization-service | **none** (no `tenant` reference in `src/main`) | grep |

### AC2: cross-tenant read fails an integration test — **partial**

Cross-tenant negative tests exist where a tenant exists:

- approval-routing: `isolation/ApprovalIsolationTest`, `ApprovalMatrixSecurityTest`, `ApprovalMatrixServiceTest`,
  `ApprovalMatrixSubmissionIntegrationTest`, `ApprovalTenantMigrationIntegrationTest`.
- quote-service: `approval/ApprovalTenantIsolationTest`, `approval/isolation/QuoteApprovalIsolationTest`.
- contract-asset-management: `asset/AssetReadCrossTenantHttpTest`,
  `RenewalPolicyRecordRepositoryIntegrationTest`.
- product-service: `ProductTenantSkuUniquenessIntegrationTest`.

There is no platform-wide mandatory test, and none for crm-service, pricebook-service or pricing-service
aggregates.

`configuration-engine/ServiceSchemaIsolationIntegrationTest` is **not** tenant evidence. It checks
schema-per-service isolation (four service configurations in one database), not cross-tenant reads.

### AC3: `ProvisionTenant` / `TenantProvisioned` — **not met**

No `ProvisionTenant`, `TenantProvisioned` or tenant service exists anywhere in `backend/`, the event
registry or `docs/`.

## 3. Decisions for drg

| # | Decision | Options | Notes |
|---|---|---|---|
| D1 | Tenant authority and owning service | (a) a new BC-19 tenancy service; (b) an existing service (e.g. authorization-service); (c) keep the per-deployment `tid` interim and close AC3 as out of scope for now | ADR-036 D-07 keeps (a) open; it needs its own ADR |
| D2 | Tenant id format | Minted UUID, or external customer id | ADR-036 open question 1 |
| D3 | Interim scoping source until D1 lands | Keep `tid` (DRG-632) for new tenant columns, or freeze new tenant columns until D1 | Affects every per-service story below |
| D4 | Order relative to ADR-036 | Decide ADR-036 first, or decide BC-19 ownership first and amend ADR-036 | ADR-036 D-07 depends on BC-19 |
| D5 | Null tenants | Whether `quotes.tenant_id` (and peers) may stay nullable, and how old rows are handled | A backfill is G04 |
| D6 | Legitimate cross-tenant reads | Which system paths (e.g. the quote expiry sweep, service tokens) are allowed to read across tenants | Needed before unscoped finders can be removed |

No recommendation on D1 or D2 is made here: both are owner product choices.

## 4. Proposed split (once D1–D3 are decided)

DRG-306 is too large for one story. Suggested children, each with its own cross-tenant negative
integration test so DoD C17/P03 stays satisfiable per slice:

1. **BC-19-02a — ProvisionTenant / TenantProvisioned v1.** Command, aggregate, outbox event and registry
   entry in the service chosen in D1. Blocked by D1, D2 and an accepted ADR.
2. **BC-19-02b — crm-service tenant columns** for organizations, contacts, leads and deals, with scoped
   repositories. Overlaps ADR-036; blocked by D3 and D4. Backfill is G04.
3. **BC-19-02c — quote-service: retire unscoped finders** behind an allowlist of documented system
   paths (D6), with a test that fails on a new unscoped finder.
4. **BC-19-02d — pricebook-service and pricing-service tenant scoping.**
5. **BC-19-02e — platform fitness test:** an ArchUnit-style or repository-scan test that every
   tenant-owning repository method takes a tenant, with an explicit allowlist.

## 5. Not done in this lane

- No code, migration, event or flag change.
- No status or assignee change on DRG-306; drg decides.

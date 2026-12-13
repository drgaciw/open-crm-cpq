# PostgreSQL service boundaries

[ADR-008](../adr/ADR-008-postgres-schema-per-service.md) requires one shared database, one Flyway owner per schema and integration through service APIs or events. **The migration histories are isolated. The shared runtime role and two direct SQL dependencies leave service boundaries unenforced.** All observations below concern repository defaults and a clean disposable cluster. Existing standalone deployments retain their [explicit overrides](../database-schema-alignment.md).

## Reproduce

Run these commands from the repository root. The fast checks need only Python 3.10 or newer.

```bash
python3 scripts/architecture/database.py
python3 scripts/architecture/database-test.py
```

The live check uses JDK 25, unzip and the packaged pricing-service Spring Boot jar for the project's Flyway and PostgreSQL JDBC libraries. After a backend package or verify build, choose one command.

```bash
# Native, non-root with initdb, pg_ctl, psql and PostgreSQL contrib extensions installed
bash scripts/architecture/database-live.sh
# Docker with the PostgreSQL 16 test image
bash scripts/architecture/database-live.sh --docker
```

Each run creates its own temporary cluster, binds to loopback on an ephemeral port, uses a random administrator password and removes its own resources on exit. The harness pre-creates a non-login `opencrm_app` to avoid installing the development password, then runs the repository bootstrap grants unchanged. The migration connection is privileged. No existing database URL is accepted.

## Live evidence

Native PostgreSQL 18.7 and Flyway 11.14.1, 2026-12-13. All 208 SQL migrations across 11 owners applied and validated. Each immediate rerun applied zero migrations. No owner added or removed tables in another schema. The catalog contained no cross-schema foreign keys, cross-schema dependencies reported by `information_schema.view_table_usage`, or public tables. Table counts include each schema's Flyway history.

| Migration owner | Schema | SQL migrations | Tables | Tables readable by opencrm_app |
| --- | --- | ---: | ---: | ---: |
| ai-service | ai | 8 | 14 | 14 |
| approval-routing | approval | 21 | 18 | 18 |
| authorization-service | authorization | 6 | 7 | 0 |
| configuration-engine | configuration | 8 | 5 | 5 |
| contract-asset-management | contract | 48 | 50 | 50 |
| crm-service | crm | 30 | 39 | 39 |
| document-generation | document | 7 | 8 | 8 |
| order-service | orders | 8 | 15 | 0 |
| pricing-service | pricing | 25 | 25 | 25 |
| product-service | product | 19 | 40 | 40 |
| quote-service | quote | 28 | 25 | 25 |
| **Total** | | **208** | **246** | **224** |

Pricebook-service shares pricing with Flyway disabled. Gateway has no database. The bootstrap reserves cpq and communication. No tables had row security enabled.

Two business-data probes ran inside a rolled-back transaction.

- A synthetic usage record referenced a meter in tenant A. Moving the record to tenant B failed with a foreign key violation on `fk_usage_records_meter`. The original row remained under A and B had no rows.
- A synthetic contract line supplied tenant B for a parent contract owned by A. The database trigger stamped tenant A. This verifies parent-derived ownership and leaves caller authorization to the application.

## Findings and follow-up

1. **Runtime cross-schema access.** In contract-asset-management, `PersistedQuoteCatalogEvidence.java` directly reads `quote.quotes`, `quote.quote_line_items` and `product.products` for legal review. The native queries identify records by reference without explicit tenant predicates. Review tenant authorization at the caller and move evidence acquisition behind owner APIs with verified identity. The SQL alone cannot establish an end-to-end disclosure.
2. **Historical migration dependency.** Approval-routing's `V1_15__approval_request_tenant.sql` conditionally reads `quote.quotes` to backfill tenant and account data. On this fresh cluster approval migrated before quote, so the populated backfill branch remains untested. Preserve the applied migration checksum and use owner-supplied data for future backfills. The held same-schema approval read under ADR-005 is separate.
3. **Shared privileges.** With `SET LOCAL ROLE opencrm_app`, actual reads of both quote and product succeeded and reading `orders.orders` failed for insufficient privilege. Default grants make 224 tables readable across nine schemas. Review separate migration and runtime identities, resolve the dependencies above, then phase in least privilege with service-specific integration tests. This audit changes no deployed grants.
4. **Bootstrap omissions.** `backend/scripts/init-db.sql` omits authorization and orders. Their Flyway owners created these schemas with elevated permissions. Compose also omits these two services. Provision their schemas and intended roles explicitly before deploying with restricted credentials. Running the init script on new volumes cannot repair existing ones.

## Enforcement and limits

The fast check reads scalar paths in the repository's block-style YAML, including profile overrides and Compose defaults. It checks currentSchema or Hikari schema, Hibernate validation and default schema, migration ownership, Flyway settings, version collisions and bootstrap coverage. It scans production Java and SQL migrations for qualified references, search paths and schema annotations. Only the two exact file digests above are tolerated when flagged. Changed references require review. Additional bootstrap gaps and unregistered owners fail the check.

The scan cannot resolve arbitrary dynamic SQL, external environment overrides, all YAML constructs or unqualified ORM queries. The live gate additionally checks foreign table inventories, migration replay, catalog boundaries, access expansion into authorization or orders, and the two tenant controls. The evidence covers fresh installation and selected database invariants. Upgrade paths, authenticated service authorization, Hibernate startup and end-to-end tenant isolation require separate application tests. The native run did not exercise the Docker branch or the Compose PostgreSQL 19 image.

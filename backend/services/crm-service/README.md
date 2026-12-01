# CRM service module ownership

This guide follows [ADR-038](../../../docs/adr/ADR-038-account-service-extraction.md) (Account ownership), [ADR-030](../../../docs/adr/ADR-030-activity-timeline-and-mailbox-ingestion.md) (Activity ownership), and [ADR-008](../../../docs/adr/ADR-008-postgres-schema-per-service.md) (schema ownership). System-wide steering and holds are documented in [the project architecture](../../../docs/ARCHITECTURE.md).

## Single deployable

`crm-service` remains **one deployable, one JVM, and one PostgreSQL schema (`crm`)** with its existing HTTP routes, event contracts, authorization rules, and local transactions. Internal boundaries are enforced logically over existing packages without renaming or moving packages.

## Named modules

[`CrmModule`](src/test/java/com/opencrm/crm/architecture/CrmModule.java) defines package ownership for the architecture tests.

| Module | Role |
|--------|------|
| **Kernel** | Shared service configuration and API infrastructure; no CRM domain dependency |
| **Accounts** | Shared core for organizations/accounts ([ADR-038](../../../docs/adr/ADR-038-account-service-extraction.md)), contacts, hierarchy, account merge, territories, and duplicate detection |
| **Pipeline** | Leads, deals/opportunities, buying roles, FX conversion, and inbound `quote-accepted` handling |
| **Engagement** | Activity timeline (note/task slice landed; future mailbox/calendar ingestion seam per [ADR-030](../../../docs/adr/ADR-030-activity-timeline-and-mailbox-ingestion.md)) |
| **Guidance** | Playbooks, guided selling sessions (outbound REST call to `configuration-engine`), and local advisory recommendations |
| **Records** | Extensible custom fields, fact ledger, and CRM audit entries |
| *`outbox` (transitional slice, to dissolve)* | Not part of `Records`; currently holds `CrmDomainEvents` bridging `Accounts` and `Pipeline` entities until event mapping moves into each owning module |

## Boundary and in-process transaction rules

- **One-way dependency direction:** `Kernel` depends on nothing in CRM; `Accounts` may depend on `Kernel`; `Pipeline` may depend on `Accounts` and `Kernel`; `Engagement`, `Guidance`, and `Records` may each depend on `Accounts`, `Pipeline`, and `Kernel`, and not on each other. `outbox` is isolated as its own transitional slice until dissolved.
- **In-process seams join the caller's transaction:** cross-module calls go through narrow published in-process interfaces in the owning module whose methods **join the caller's existing local transaction** (no new transaction, no HTTP hop, no async event). Published lookups mirror the underlying repository call as pass-throughs (same query, same `Optional`, existing soft-delete behavior, no added active check or exception translation).
- **No foreign repositories:** a module neither uses another module's `*Repository` nor declares a repository over another module's entity.
- **No foreign entity setters:** callers do not invoke setters on another module's entity; reading entities across modules remains permitted so existing JPA associations stay intact.
- **Module-private internals:** controllers, mappers, request/response DTOs, and service implementations stay private to their owning module. The visibility check classifies types by stereotype and suffix. Name published seam interfaces for the capability they expose, avoiding the `Service`, `Mapper`, `Request`, `Response`, and `Dto` suffixes.
- **Module-owned events:** each module maps and publishes its own domain events; shared code imports no domain entities.

## Baselined boundary guard and legacy allowance scope

Boundaries are enforced by a **baselined ArchUnit guard** (`archunit-junit5`) driven by `CrmModule`: any *new* cross-module violation fails immediately, while recorded baseline crossings are retired incrementally.

Exact conceptual scope of named legacy allowances recorded at baseline:

1. **Account merge ↔ Pipeline bulk-repoint cycle:** `AccountMergeService` reads and mutates `Pipeline` (`Lead`/`Deal`) repositories and organization setters inside one locked local transaction (preserving lock order, repoint order, persistence context, cache evictions, DB triggers, and transactional outbox). Stays allowed until inverted behind a single Accounts-owned merge participant callback implemented by `Pipeline` under mandatory transaction propagation.
2. **Records → Accounts field writes:** `JpaRecordFieldAccess` invokes setters on `Accounts` entities (`Contact`/`Organization`) and saves via their repositories. This is a write crossing (not lookup-only) and stays allowed until replaced by a reviewed Accounts command seam.
3. **Guidance foreign-entity repository declaration:** `RecommendationEvidenceRepository` declares a repository over `Pipeline`'s `Deal` entity. Stays allowed until the query moves to a published `Pipeline` lookup seam.
4. **Transitional `outbox` bridge:** `CrmDomainEvents` imports `Accounts`/`Pipeline` entities and is called by both modules. Stays allowed until event mapping dissolves into each owning module.
5. **Legacy cross-module repository lookups:** existing direct repository reads from `Pipeline`, `Engagement`, `Guidance`, and `Records` into `Accounts`/`Pipeline` repositories. Frozen in the baseline and retired onto pass-through published lookup interfaces without changing behavior.

## Surface-preservation invariants

Modularity refactoring preserves the existing HTTP surface, event contracts, transaction boundaries, authorization checks, and Flyway migrations. The HTTP snapshot checks methods, paths, and their controller ownership. Entity-write checks cover direct setter calls. Review other mutations and programmatic authorization behavior with the affected module. Verify a clean `db/migration` diff for boundary-only changes.

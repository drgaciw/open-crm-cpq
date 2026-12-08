# ADR-041: Standalone opportunity-service, extract vs keep Opportunity (Deal) in crm-service

**Status:** Accepted on 2026-12-07 23:00 UTC (18:00 EST) by drg. Proposed on 2026-12-07.
**Date:** 2026-12-07
**Deciders:** Project owner (drg), accepted 2026-12-07 23:00 UTC.
**Owner decision:** Accepted (Option (a) across Q-01–Q-07 — keep Opportunity/Deal in crm-service, keep /api/v1/deals, preserve all 6 FKs and crm schema, mirror ADR-038) — drg at 2026-12-07 23:00 UTC
**Backlog:** [DRG-687](https://linear.app/drgamtd-workspace/issue/DRG-687) / BC-13-08, **scope item 1 (ADR) only** (per DEC-006). Parallel pattern to [ADR-038](ADR-038-account-service-extraction.md) (DRG-692 / BC-12-19).
**Base SHA:** `f1ab983a91f31b4a1696b567cbe99879e5d34fda`
**Relates to:**
- [ADR-004](ADR-004-csrf-edge-boundary.md) (CSRF edge-only at gateway; domain services `STATELESS` with CSRF disabled)
- [ADR-006](ADR-006-entities-never-at-api-boundary.md) (DTO-only API boundary; entities never exposed at `/api/v1/**`)
- [ADR-008](ADR-008-postgres-schema-per-service.md) (one PostgreSQL DB, schema-per-service; authorizes no new schema)
- [ADR-009](ADR-009-gateway-edge-only.md) (gateway edge-only; routing and alias rewrites only, no domain logic)
- [ADR-016](ADR-016-identity-authentication-service-trust.md) (per-service JWT, `tid`, RBAC, `/internal` service tokens)
- [ADR-017](ADR-017-synchronous-inter-service-communication.md) (D-01 synchronous inter-service edge allow-list)
- [ADR-018](ADR-018-event-delivery-guarantees-idempotency.md) (transactional outbox, inbox, `EventContractRegistry` D5/D8/D9)
- [ADR-030](ADR-030-activity-timeline-and-mailbox-ingestion.md) (`crm-service` owns `/api/v1/activities/**`)
- [ADR-031](ADR-031-extensible-field-registry-and-saved-views.md) (`crm-service` custom field registry and saved views)
- [ADR-032](ADR-032-multi-currency-pipeline-reporting.md) (frozen base-currency deal amounts and pipeline summary)
- [ADR-033](ADR-033-crm-record-archive-purge-suppression.md) (CRM retention policies and legal holds)
- [ADR-036](ADR-036-account-tenant-ownership.md) (Proposed; `crm-service` owns the account-to-tenant link)
- [ADR-038](ADR-038-account-service-extraction.md) (Accepted 2026-11-23; option (a) keeps Account in `crm-service` with no extraction)
- DRG-485 (BC-13-01 opportunity lifecycle & won guard), DRG-486 (BC-13-02 playbooks), DRG-487 (BC-13-03 guided selling), DRG-488 (advisory product recommendations), DRG-509 (BC-13-05 multi-currency), DRG-518 (BC-13-06 buying roles), DRG-520 (BC-12-06 activities), DRG-636 (deal term months), DRG-462 (BC-07-05 renewal opportunities), DRG-692 (BC-12-19 account-service ADR)

> **Owner Sign-Off (`2026-12-07 23:00 UTC` / `18:00 EST`, Project Owner `drg`):**
>
> > "i am the owner, i sign off on:
> > • DRG-337 / DRG-470 / DRG-471 / DRG-557 / DRG-569 (usage ingestion/rating/true-up — Proposed briefs awaiting owner words)
> > • DRG-687 (ADR-041 opportunity-service extraction — Proposed ADR awaiting acceptance)
> > • DRG-582 / DRG-625 (S4 rollout & DEF-582-1 — held behind OQ-582-* and AssetLifecycleReadiness)
> > proceed with the parallel implementation of these"

**No extraction change under Option (a) (mirrors [ADR-038](ADR-038-account-service-extraction.md)).** Accepted Option `(a)` across `Q-01` through `Q-07` (per `DEC-013`) keeps Opportunity (`Deal`) inside `crm-service` under `/api/v1/deals` and schema `crm`, preserving all six same-schema FKs and the `V11` merge trigger. Consequently, this Accepted ADR authorizes **zero** extraction Maven module, PostgreSQL schema, Flyway migration, Kafka topic, `EventContractRegistry` entry, or gateway route/alias changes. All unsigned-off standing holds remain strictly untouched: `approvals.legacy-local-read-enabled=true` (`ADR-005`), all `opencrm.jev.*.enabled=false` (`ADR-014`/`ADR-015`), `opencrm.pricing.ramp.enabled=false` & `opencrm.pricing.metrics.acv-version=legacy` (`ADR-023` D-03/D-06/D-09), `opencrm.saga.enabled=false` (G03), `opencrm.outbox.relay.enabled=false` (`ADR-025` D-07), `opencrm.crm.*.kafka.enabled=false`, `frontend/proxy.conf.json` (`:8080`), and zero NgRx.

---

## Context

DRG-687 (BC-13-08) asks for a decision on whether the sales Opportunity aggregate (`Deal`) moves out of `crm-service` into a standalone `opportunity-service`. The motivating arguments parallel DRG-692 (`ADR-038`): clearer BC-13 bounded-context ownership, independent evolution of opportunity/pipeline APIs apart from Accounts, Contacts, and Leads, and alignment between internal `Deal` naming and user-facing `Opportunity` terminology.

What exists on the repository at `f1ab983a91f31b4a1696b567cbe99879e5d34fda`:

- **Aggregate and domain logic.** Opportunity is `Deal` in `crm-service`, table `crm.deals`: `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/Deal.java:19-31`. It holds `@ManyToOne(fetch = FetchType.LAZY)` JPA associations to `Organization` (`organization_id`, `:36-38`) and `Contact` (`primary_contact_id`, `:40-42`), `DealStage` (`PROSPECTING` through `LOST`, `DealStage.java:6-14`), `DealType` (`NEW_BUSINESS`, `EXISTING_BUSINESS`, `RENEWAL`, `UPSELL`, `CROSS_SELL`, `DealType.java:11-17`), `termMonths` (DRG-636, `Deal.java:64-65`), `acceptedQuoteId` (DRG-485, `Deal.java:92-93`), and ADR-032 frozen base-currency FX fields (`baseAmount`, `baseCurrency`, `baseWeightedAmount`, `fxRate`, `fxRateAsOf`, `fxSource`, `Deal.java:120-137`).
- **Service and won-quote guard.** `DealService` (`backend/services/crm-service/src/main/java/com/opencrm/crm/deal/DealService.java:31-403`) resolves `ContactRepository` (`:34,51,167`) and `OrganizationRepository` (`:35,63,174`) in-process, computes ADR-032 base-currency pipeline summaries (`:354-374`; `DealRepository.java:81-87`), and enforces `OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE` in both `update()` (`:143-147`) and `win()` (`:302-306`) via `hasAcceptedQuote(deal)` (`:376-378`). `DealRepository` (`DealRepository.java:17-88`) uses `@EntityGraph(attributePaths = {"organization", "primaryContact"})` on read paths (`:22,28,31,39,45,51,57`), and `DealMapper` (`DealMapper.java:49-53`) hydrates `organizationId`, `organizationName`, `primaryContactId`, and `primaryContactName` into `DealDto` (`DealDto.java:21-63`) directly from those JPA links.
- **Public HTTP API.** `DealController` (`backend/services/crm-service/src/main/java/com/opencrm/crm/deal/DealController.java:20,30-156`) exposes `/api/v1/deals` (create, list with `stage`/`organizationId`, get, update, soft delete, `/search`, `/{id}/advance`, `/{id}/win`, `/{id}/lose`, `/pipeline`), strictly DTO-only (`ApiResponse<DealDto>`, `ApiResponse<List<DealDto>>`, `ApiResponse<List<PipelineSummaryDto>>`, per ADR-006). Two sibling controllers also sit under `/api/v1/deals/**`: `DealBuyingRoleController` at `/api/v1/deals/{dealId}/buying-roles` (`buyingrole/DealBuyingRoleController.java:25,32-52`) and `RecommendedProductsController` at `/api/v1/deals/{dealId}/recommended-products` (`recommendation/RecommendedProductsController.java:18,25-32`).
- **Same-schema neighbours and transactional coupling in `crm-service`.**
  - *Lead conversion:* `LeadService.convert()` (`lead/LeadService.java:255-296`) builds and saves a `Deal` directly through `DealRepository` (`:271-287`), emits `DealCreated`, and records `leads.converted_deal_id` (`lead/Lead.java:104`, FK `fk_leads_converted_deal` to `deals(id)` in `V1__create_crm_schema.sql:182-184`).
  - *Account merge:* `AccountMergeService.merge()` (`merge/AccountMergeService.java:92,143-150`) repoints every `deals.organization_id` (via `DealRepository.findAllByOrganization_Id`, `DealRepository.java:37`) in the same DB transaction; trigger `guard_deal_organization` (`V11__guard_organization_references.sql:21-22`) acquires `FOR SHARE` on `organizations` (`:10`) on every `deals` insert/update of `organization_id`.
  - *Buying roles (DRG-518 / BC-13-06):* `DealBuyingRole` (`buyingrole/DealBuyingRole.java:26-49`) maps `deal_buying_roles` with FKs to both `deals(id)` and `contacts(id)` (`V13__deal_buying_roles.sql:10-11,19`); `DealBuyingRoleService` (`buyingrole/DealBuyingRoleService.java:30-32,101-132`) validates active `Deal` and `Contact` rows and projects `contact.getFullName()`.
  - *Playbooks (DRG-486 / BC-13-02):* `/api/v1/playbooks` (`playbook/PlaybookController.java:30,77-89`, `V14__playbooks.sql:7-64`) stores stage-indexed steps constrained to `DealStage` names (`V14:35-43`), with no FK to `deals`.
  - *Guided selling (DRG-487 / BC-13-03):* `/api/v1/guided-sessions` (`guided/GuidedSellingController.java:23,30-64`, `V15__guided_selling_sessions.sql:7-73`) stores `deal_id BIGINT` deliberately without a FK to `deals` (`V15:3-4,10`; `guided/GuidedSellingSession.java:34,44`), calls `configuration-engine` over HTTP when configured (`guided/HttpConfigurationSessionStarter.java:22-50`), and emits `SOLUTION_DERIVED_V1` (`guided/GuidedSellingService.java:85-97`).
  - *Activities (DRG-520 / ADR-030):* `/api/v1/activities` (`activity/ActivityController.java:30,37-40`, `V18__activities.sql:15,33-37,56-58`) links notes/tasks to `organization_id`, `contact_id`, or `deal_id REFERENCES deals(id)`; `ActivityService.requireActiveParents()` (`activity/ActivityService.java:34,173-183`) checks `DealRepository.findById`.
  - *Advisory recommendations (DRG-488):* `RecommendedProductsService` (`recommendation/RecommendedProductsService.java:36-89`) reads `DealRepository`, `OrganizationRepository`, and `RecommendationEvidenceRepository` (won deals) in one read-only transaction.
  - *Custom fields, saved views, and retention (ADR-031, ADR-033):* `field_definition` and `field_value` (`V21__field_registry.sql:30,64,79,104-106`; `fields/JdbcFieldRegistryStore.java:61,267,303,376`) carry FK `fk_field_value_deal REFERENCES deals(id)`; `saved_view` (`V23__saved_view.sql:24`) allows `entity = 'deal'`; `retention_policy` and `legal_hold` (`V25__retention_policy_and_legal_hold.sql:17,36`) include `record_type = 'DEAL'` (keyed by record UUID, no FK) and emit `LEGAL_HOLD_PLACED_V1` (`retention/LegalHoldService.java:59-64`).
- **Migrations (`crm` schema).** Deal tables, columns, triggers, views, and referencing FKs span `V1` (`V1__create_crm_schema.sql:112-141,174-184,189-198`, including `deal_pipeline_summary`), `V6` (`V6__add_deal_base_currency_amounts.sql:4-45`, ADR-032 columns and `fx_rates`), `V11` (`:21-22`), `V12` (`V12__opportunity_accepted_quote.sql:5-6`), `V13` (`:7-28`), `V14`, `V15`, `V17` (`V17__add_deal_term_months.sql:5-9`), `V18` (`:15,56-58`), `V21` (`:30,64,79,104-106`), `V23` (`:24`), and `V25` (`:17,36`) under `backend/services/crm-service/src/main/resources/db/migration/`.
- **Events and messaging.**
  - *Published by `crm-service` via outbox (`EventContractRegistry.java`, `KafkaTopics.java`):* `DEAL_CREATED_V1` (`cpq.crm.deal.created`, `EventContractRegistry.java:268-269`, `KafkaTopics.java:86`, `outbox/CrmDomainEvents.java:45-56`), `DEAL_STAGE_CHANGED_V1` (`cpq.crm.deal.stage.changed`, `:258-259`, `KafkaTopics.java:83`, `CrmDomainEvents.java:86-97`), `DEAL_CLOSED_V1` (`cpq.crm.deal.closed`, `:261-262`, `KafkaTopics.java:84`, `CrmDomainEvents.java:99-111`), `SOLUTION_DERIVED_V1` (`cpq.crm.opportunity.solution-derived`, `:304-305`, `KafkaTopics.java:112`, `GuidedSellingService.java:85-97`), and `LEGAL_HOLD_PLACED_V1` (`cpq.crm.retention.legal-hold-placed`, `:311-312`, `KafkaTopics.java:115`, `LegalHoldService.java:59-64`). A repo scan of `backend/services/*/src/main` at `f1ab983a` finds **zero** backend services outside `crm-service` consuming any of these five contracts.
  - *Consumed by `crm-service`:* `QUOTE_ACCEPTED_V1` (`cpq.quote.status.accepted`, `EventContractRegistry.java:124-125`, `KafkaTopics.java:48`) arrives via ADR-018 D8 dual-channel listeners — `QuoteAcceptedKafkaListener` (`event/QuoteAcceptedKafkaListener.java:37-64`, flag `opencrm.crm.quote-accepted.kafka.enabled`, group `crm-service`) and legacy Redis Pub/Sub `QuoteAcceptedEventListener` (`event/QuoteAcceptedEventListener.java:24-49`) — both calling `QuoteAcceptedDealProcessor.applyWinFromQuote()` (`event/QuoteAcceptedDealProcessor.java:42-86`), which claims the dedupe key in `processed_events` (`KafkaInbox`), sets `acceptedQuoteId`, marks the deal `WON`, freezes FX, and emits `DealStageChanged` and `DealClosed`.
  - *Upcoming renewal producer (DRG-462 / BC-07-05):* `RENEWAL_OPPORTUNITY_CREATED_V1` (`cpq.contract.renewal-opportunity.created`, `EventContractRegistry.java:447-449`, `KafkaTopics.java:78`) is registered `RESERVED` owned by `contract-asset-management` (`contract/renewal/RenewalOpportunity.java:24-30`, `RenewalOpportunityController.java:40-50`, `RenewalOpportunityService.java:261`, currently logging via `LoggingRenewalOpportunityEventPort`). No CRM consumer exists yet.
- **Cross-service consumers (`quote-service`).** `quote-service` makes no synchronous HTTP calls to `crm-service` for deals. It stores `quotes.deal_external_id` (`backend/services/quote-service/src/main/java/com/opencrm/quote/quote/Quote.java:50-51`, `V1__create_quote_schema.sql:23,72`, `V1_19__quote_primary_flag.sql:7-8`), exposes `dealExternalId` on quote DTOs and comparison (`QuoteDto.java:28`, `QuoteCreateRequest.java:27`, `comparison/ComparisonController.java:18`), translates CRM `DealType` names via `CrmQuoteDealTypeMapping` (`quote/CrmQuoteDealTypeMapping.java:39-61`, invoked in `QuoteService.java:156-163` and pinned by `DealTypeTest`, `DealType.java:6-9`), and emits `DealSnapshot.dealExternalId` on `QuoteAcceptedEvent` (`QuoteAcceptedKafkaEventFactory.java:75-78`, `QuoteService.java:497`, plus legacy Redis `QuoteEventPublisher.java:14-20` / `QuoteAcceptedCrmMessageFactory.java:22,35`).
- **Gateway and topology.** One `crm-service` route in `gateway-service` carries `/api/v1/leads/**,/api/v1/deals/**,/api/v1/contacts/**,/api/v1/organizations/**,/api/v1/playbooks/**,/api/v1/guided-sessions/**,/api/v1/activities/**,/api/v1/audit-entries/**` (`backend/services/gateway-service/src/main/resources/application.yml:46-54` default and `:483-491` `dev` profile). No `/api/v1/opportunities/**` route or rewrite exists. Ports 8080–8090 are all assigned ([ARCHITECTURE.md](../ARCHITECTURE.md) §3–§4, lines 60–71 and 104–116). No `opportunity-service` Maven module exists, and ADR-008 authorizes no new schema.
- **Frontend and naming.** `frontend/libs/crm/deals` calls `/api/v1/deals` (`deal.service.ts:18,37`), declares `DEAL_ROUTES` (`deals.routes.ts:7-13`), and mounts at `path: 'deals'` (`frontend/apps/crm/src/app/app.routes.ts:31-34`). Per [UI-CRM-SLDS-design-contract.md](../design/UI-CRM-SLDS-design-contract.md) (lines 243, 275, 494), user-facing UI copy already uses **Opportunities** (`deal-list.component.ts:71,84,145,214`, `nav-items.ts:60`, `shell.component.ts:29,45`) while routes, Angular libs, DTOs, and backend APIs keep `deal`/`deals`.

---

## Questions to decide (DRG-687 scope item 1)

Each question below presents the viable options, concrete trade-offs grounded in the repository inventory above, the recommended Option `(a)`, and the recorded owner decision (`drg`, `2026-12-07 23:00 UTC`, per `DEC-013`).

### Q-01: Extract standalone `opportunity-service` vs keep `Deal`/Opportunity in `crm-service`

- **(a) Keep Opportunity (`Deal`) in `crm-service` *(Proposed recommendation)*.** Mirrors [ADR-038](ADR-038-account-service-extraction.md) Q-01 (Accepted 2026-11-23). Zero new Maven module, port, PostgreSQL schema, Flyway migration, or cutover risk. Preserves single-transaction ACID integrity across `LeadService.convert()` (`LeadService.java:255-296`), `AccountMergeService.repointDeals()` (`AccountMergeService.java:143-150`) and `V11` trigger, `DealBuyingRole` dual FKs (`V13`), `activities.deal_id` FK (`V18`), `field_value.deal_id` FK (`V21`), and `DealMapper` org/contact name hydration (`DealMapper.java:49-53`). Naming remains settled in UI copy ("Opportunities") and docs while code and APIs stay `Deal`/`/api/v1/deals`.
  - *Trade-off:* `crm-service` continues hosting both BC-12 (Account/Contact/Lead/Activity) and BC-13 (Opportunity/BuyingRole/Playbook/GuidedSelling) in one deployable unit; internal `Deal` vs `Opportunity` naming drift persists.
- **(b) Extract to standalone `opportunity-service`.** Gives BC-13 an independent deployable unit, Maven module, port (`8091+`), PostgreSQL schema (`opportunity`, amending ADR-008 as ADR-024 did for `orders`), and gateway route.
  - *Trade-off:* Breaks six same-schema FK relationships (`deals.organization_id`, `deals.primary_contact_id`, `leads.converted_deal_id`, `deal_buying_roles.deal_id`, `activities.deal_id`, `field_value.deal_id`) plus the `V11` merge trigger; forces cross-service coordination or local projections for Lead conversion, Account merge, `DealDto` org/contact name hydration, buying roles, activities, custom fields, and recommendations; adds runtime operational overhead despite zero external backend consumers of `Deal*` events today.

**Owner decision:** Accepted Option (a) — keep Opportunity (`Deal`) in `crm-service` (mirrors ADR-038; zero extraction module/schema/route) — drg at 2026-12-07 23:00 UTC.

### Q-02: Public API shape (`/api/v1/deals` compatibility vs `/api/v1/opportunities` alias, DTO-only ADR-006)

- **(a) Keep `/api/v1/deals` as the sole public path; settle "Opportunity" in product copy and docs only *(Proposed recommendation under Q-01(a))*.** Mirrors `ADR-038` Q-02 final ruling. Preserves backward compatibility with `frontend/libs/crm/deals` (`deal.service.ts:18`), `/api/v1/deals/{dealId}/buying-roles` (`DealBuyingRoleController.java:25`), `/api/v1/deals/{dealId}/recommended-products` (`RecommendedProductsController.java:18,25`), gateway routes (`application.yml:49,486`), and `CrmSecurityConfiguration` (`:65`). Retains the strict DTO-only `ApiResponse<DealDto>` contract (ADR-006). Revisit `/api/v1/opportunities` only with a future extraction or dedicated ADR.
  - *Trade-off:* REST URLs and JSON field names keep `deal` terminology while UI copy uses "Opportunities".
- **(b) Add `/api/v1/opportunities/**` as a gateway rewrite alias to `/api/v1/deals/**` (ADR-009 routing-only).** Exposes Opportunity-named URLs without moving code.
  - *Trade-off:* Duplicates routes, OpenAPI surface, CORS/rate-limit rules, and authorization test matrices for no functional gain — the exact alias overhead withdrawn in `ADR-038` Q-02.
- **(c) Expose `/api/v1/opportunities/**` as the canonical path on `opportunity-service`, keeping `/api/v1/deals/**` as a deprecated gateway rewrite alias during cutover *(applies only if Q-01(b) is chosen)*.** Requires a dated deprecation window, ADR-009 rewrite filter, strict ADR-006 DTO-only contracts, dual-path RBAC verification, and frontend migration off `deal.service.ts:18`.

**Owner decision:** Accepted Option (a) — keep `/api/v1/deals` as the sole public path; settle "Opportunity" in UI copy and docs only (mirrors ADR-038 Q-02) — drg at 2026-12-07 23:00 UTC.

### Q-03: Co-located sub-resources (`DealBuyingRole`, guided selling, playbooks, activities, quotes & won guard)

- **(a) Keep all opportunity sub-resources co-located in `crm-service` alongside `Deal` *(Proposed recommendation under Q-01(a))*.** `DealBuyingRole` (`buyingrole/`, `V13`), playbooks (`playbook/`, `V14`), guided selling (`guided/`, `V15`), activities (`activity/`, `V18`, ADR-030), advisory product recommendations (`recommendation/`), custom fields (`V21`), saved views (`V23`), and retention/legal hold (`V25`) remain in `crm-service` with existing FKs and zero new inter-service edges. Quotes stay in `quote-service`; the `OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE` guard (`DealService.java:143-147,302-306`, backed by `deals.accepted_quote_id`, `V12:5-6`) stays unchanged with no synchronous call to `quote-service`.
  - *Trade-off:* All BC-12 and BC-13 sub-resources share `crm-service`'s deployment lifecycle and Flyway sequence.
- **(b) Split sub-resources along bounded-context lines *(applies only if Q-01(b) is chosen)*.**
  - *Moves with `opportunity-service` (BC-13):* `Deal` + `OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE` guard (already FK-free with respect to `quote-service`, `V12:2`), `DealBuyingRole` (must drop `contacts(id)` FK in `V13:11` and replace `ContactRepository` / `contact.getFullName()` in `DealBuyingRoleService.java:32,129` with an event-fed contact projection or ADR-017 sync lookup), `playbook` (`V14`, already FK-free), `guided` (`V15`, already FK-free; requires amending ADR-017 D-01 to transfer the `configuration-engine` HTTP edge in `HttpConfigurationSessionStarter.java:22-50`), and `recommendation` (loses in-process `OrganizationRepository` read at `RecommendedProductsService.java:37,81-89`).
  - *Stays in `crm-service` (BC-12 / cross-cutting):* `activities` (ADR-030; must drop `activities.deal_id` FK in `V18:15` and decouple `ActivityService.requireActiveParents()`, `:180-182`), `field_value` (must drop `fk_field_value_deal` in `V21:79` or replicate the ADR-031 registry in `opportunity-service`), `saved_view` (`V23`), and `retention_policy`/`legal_hold` (`V25`).
  - *Stays in `quote-service` (BC-05):* Quotes and `CrmQuoteDealTypeMapping` (`Quote.java:50-51`, `CrmQuoteDealTypeMapping.java:39-61`).

**Owner decision:** Accepted Option (a) — keep all opportunity sub-resources co-located in `crm-service` alongside `Deal` — drg at 2026-12-07 23:00 UTC.

### Q-04: Data ownership, PostgreSQL schema split (ADR-008), FK decoupling, migration, dual-read & cutover

- **(a) Single writer in `crm-service`; `crm` schema unchanged *(Proposed recommendation under Q-01(a))*.** ADR-008 is not amended. No new schema, no data migration, no dual-write, no dual-read, and no cutover runbook. All six same-schema FKs, `V11` merge trigger, `deal_pipeline_summary` view (`V1:189-198`), and `fx_rates` (`V6:17-28`) stay intact under one writer.
  - *Trade-off:* `crm` schema retains both BC-12 and BC-13 tables; future extraction still requires a full decoupling migration later.
- **(b) New `opportunity` schema (amending ADR-008) with single-writer phased cutover *(applies only if Q-01(b) is chosen)*.** Requires:
  1. An accepted ADR-008 amendment authorizing schema `opportunity`.
  2. Decoupling `deals.organization_id`, `deals.primary_contact_id`, and `deals.source_lead_id` into opaque external UUIDs (replacing `DealMapper.java:49-53` JPA joins with local projections or BFF hydration).
  3. Dropping `leads.converted_deal_id` FK (`V1:182-184`), `activities.deal_id` FK (`V18:15`), `field_value.deal_id` FK (`V21:79`), and `V11` `guard_deal_organization` trigger (`V11:21-22`).
  4. Replacing `LeadService.convert()` direct `DealRepository.save()` (`LeadService.java:286`) with an ADR-026 command/event or allow-listed ADR-017 sync call, and replacing `AccountMergeService.repointDeals()` (`AccountMergeService.java:143-150`) with an idempotent `AccountsMerged` Kafka consumer in `opportunity-service`.
  5. Replicating or externalizing `fx_rates` (`V6:17-28`) for ADR-032 base-currency conversion.
  6. A written cutover runbook naming **one single writer at every step** (expand → backfill → verify → traffic flip → retire old tables): no silent dual-write and no long-lived dual-read without an explicit plan and sunset date (consistent with `ADR-005` and `ADR-038` Q-04).

**Owner decision:** Accepted Option (a) — single writer in `crm-service`, `crm` schema unchanged, all 6 FKs and `V11` trigger preserved, no ADR-008 amendment — drg at 2026-12-07 23:00 UTC.

### Q-05: Events (`Deal*`, `QuoteAccepted`, DRG-462 `RenewalOpportunityCreated`, `SolutionDerived`, `LegalHoldPlaced`, ADR-018)

- **(a) Keep current `crm-service` contracts and consumer ownership; wire DRG-462 consumer into `crm-service` inbox when promoted *(Proposed recommendation under Q-01(a))*.**
  - `DEAL_CREATED_V1`, `DEAL_STAGE_CHANGED_V1`, `DEAL_CLOSED_V1`, `SOLUTION_DERIVED_V1`, and `LEGAL_HOLD_PLACED_V1` stay owned by `crm-service` (`EventContractRegistry.java:258-269,304-312`) through `OutboxEventPublisher` (ADR-018 D9 single call site per contract). No rename to `Opportunity*` (per ADR-018, a rename is a new contract/version requiring a dated dual-emit window, unjustified with zero external consumers today).
  - `QuoteAcceptedKafkaListener` (`QuoteAcceptedKafkaListener.java:37-64`, group `crm-service`) and `QuoteAcceptedDealProcessor` (`QuoteAcceptedDealProcessor.java:42-86`, `processed_events` inbox) stay in `crm-service`; ADR-018 D8 step 3 (retiring legacy Redis `QuoteAcceptedEventListener`) proceeds independently.
  - When `contract-asset-management` promotes `RENEWAL_OPPORTUNITY_CREATED_V1` (`EventContractRegistry.java:447-449`, currently `RESERVED`) to `PUBLISHED`, `crm-service` adds an idempotent `KafkaInbox` consumer (ADR-018 D6) to create `DealType.RENEWAL` deals without a cross-service HTTP write.
  - *Trade-off:* Event names retain `Deal*` (`cpq.crm.deal.*`) while `SolutionDerived` uses `cpq.crm.opportunity.solution-derived` (`KafkaTopics.java:112`).
- **(b) Transfer `DEAL_*` and `SOLUTION_DERIVED_V1` ownership to `opportunity-service` and move consumers *(applies only if Q-01(b) is chosen)*.** Requires updating `EventContractRegistry` owner fields (keeping D9 single emitter), migrating `processed_events` inbox dedupe keys for `QuoteAccepted` before consumer-group cutover so accepted quotes are never re-applied, retiring Redis `quote:accepted` before cutover, adding `KafkaInbox` consumers in `opportunity-service` for `RENEWAL_OPPORTUNITY_CREATED_V1`, `ACCOUNTS_MERGED_V1` (to repoint deals), and `LEGAL_HOLD_PLACED_V1` (to guard future deal retention purges). Any `Opportunity*` event contract requires a new ADR-018 entry with a dated dual-emit sunset.

**Owner decision:** Accepted Option (a) — keep current `crm-service` event contracts and consumer ownership unchanged; wire DRG-462 consumer into `crm-service` inbox when promoted — drg at 2026-12-07 23:00 UTC.

### Q-06: Relation to `ADR-036` (tenant model) and `ADR-038` (account-service extraction sequencing)

- **(a) Follow `ADR-038` precedent (keep Opportunity alongside Account in `crm-service`) and leave `ADR-036` unchanged *(Proposed recommendation)*.** `ADR-038` (Accepted 2026-11-23) keeps `Organization` (Account), `Contact`, and `Lead` in `crm-service`. Keeping `Deal` in `crm-service` avoids splitting the tightly coupled CRM core (`Lead → Deal → Organization/Contact`) ahead of Account decoupling. `ADR-036` (Proposed) places `organization_tenant_assignments` and `AccountTenantAssigned` in `crm-service`; under (a), Opportunity sits beside that mapping and `ADR-036` stands as written with no amendment.
  - *Trade-off:* Future extraction of Opportunity remains coupled to revisiting CRM's overall decomposition alongside `ADR-038` option (b) and `ADR-036`.
- **(b) Extract `opportunity-service` independently while Account stays in `crm-service` *(applies only if Q-01(b) is chosen)*.** Introduces an asymmetric split where `crm-service` owns Account/Contact/Lead/Activity/Tenant-link and `opportunity-service` owns Deal. `opportunity-service` must then be added as a downstream consumer of `ADR-036` (D-04 local projection or revision-bound lookup, matching `quote-service`), requiring an `ADR-036` amendment before either ADR is accepted and requiring a deal tenant-provenance strategy before tenant-scoped operations are enabled.

**Owner decision:** Accepted Option (a) — follow ADR-038 precedent (keep Opportunity alongside Account in `crm-service`) and leave ADR-036 unchanged — drg at 2026-12-07 23:00 UTC.

### Q-07: Security (`ADR-004` gateway CSRF, `ADR-016` JWT `tid` & RBAC)

- **(a) Keep existing `crm-service` security chain and gateway CSRF boundary unchanged *(Proposed recommendation under Q-01(a))*.** `gateway-service` continues enforcing edge cookie CSRF (`CookieServerCsrfTokenRepository.withHttpOnlyFalse()`, `gateway/config/SecurityConfig.java:94`, ADR-004); `crm-service` remains `STATELESS` with `csrf.disable()` (`OpenCrmSecurityAutoConfiguration.java:84-85,128-129`). `CrmSecurityConfiguration` (`crm/config/CrmSecurityConfiguration.java:37,47-71`) continues restricting `/api/v1/deals/**`, `/api/v1/guided-sessions/**`, `/api/v1/activities/**`, and `GET /api/v1/playbooks/**` to commercial roles (`CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`) and playbook writes / retention to `Admin`, with JWT `tid` extracted by `SecurityUtils.java:140` (per-deployment issuer tenant per ADR-016). No new `/internal` service tokens or gateway RBAC parity tests are required.
  - *Trade-off:* Opportunity authorization continues to evolve inside `CrmSecurityConfiguration`.
- **(b) Provision full `ADR-004` and `ADR-016` security on `opportunity-service` *(applies only if Q-01(b) is chosen)*.** `opportunity-service` must inherit `OpenCrmSecurityAutoConfiguration` (`STATELESS`, `csrf.disable()` behind gateway CSRF), reproduce the exact commercial and `Admin` RBAC rules from `CrmSecurityConfiguration` in both `dev` and JWT modes with authorization parity tests, preserve `SecurityUtils` `tid` handling, and issue/verify ADR-016 D5 `/internal` service tokens for any synchronous CRM↔Opportunity calls (each also requiring an ADR-017 D-01 allow-list amendment).

**Owner decision:** Accepted Option (a) — keep existing `crm-service` security chain and gateway CSRF boundary unchanged — drg at 2026-12-07 23:00 UTC.

---

## Out of scope

- Moving Account/Organization (settled by [ADR-038](ADR-038-account-service-extraction.md), Accepted option (a)), Lead, Contact, or Activity ([ADR-030](ADR-030-activity-timeline-and-mailbox-ingestion.md)) out of `crm-service`.
- Partner/channel opportunities (BC-16) and tenant/identity provisioning (BC-19 / DRG-306).
- Lifting any existing repository hold, including `ADR-005` (`approvals.legacy-local-read-enabled`), `ADR-036` (account-to-tenant ownership), or `opencrm.jev.*.enabled` flags.
- Changing `quote-service` quote ownership, `quotes.deal_external_id`, or `CrmQuoteDealTypeMapping`.
- Implementing the DRG-462 `RenewalOpportunityCreated` consumer (tracked separately once CAM promotes `RENEWAL_OPPORTUNITY_CREATED_V1` from `RESERVED` to `PUBLISHED`).
- DRG-687 implementation scope items beyond scope item 1 (this ADR); they are covered only as consequences of `Q-01`.

---

## Consequences

### If Option (a) is accepted *(Proposed recommendation)*

- Opportunity (`Deal`) remains in `crm-service` under schema `crm` and path `/api/v1/deals`.
- No new Maven module, port, PostgreSQL schema, Flyway migration, dual-write, dual-read, cutover runbook, gateway route, or `/internal` service token is added.
- Single-transaction integrity is preserved for Lead→Deal conversion, Account Merge deal repointing (`V11` trigger), `DealBuyingRole` (`V13`), `activities` (`V18`), `field_value` (`V21`), and `DealMapper` org/contact name hydration.
- `DEAL_CREATED_V1`, `DEAL_STAGE_CHANGED_V1`, `DEAL_CLOSED_V1`, `SOLUTION_DERIVED_V1`, `LEGAL_HOLD_PLACED_V1`, and `QuoteAccepted` consumption stay unchanged in `crm-service`; `ADR-036` stands as written.
- Internal `Deal` vs user-facing `Opportunity` naming drift persists in backend packages, DTOs, REST paths, and event names; user-facing copy remains "Opportunities" per the SLDS design contract.

### If Option (b) is accepted

- BC-13 gains an independent deployable `opportunity-service`, `opportunity` schema (amending ADR-008), and dedicated port (`8091+`).
- Before any extraction code merges, prerequisite amendments and designs must be accepted: ADR-008 schema amendment, ADR-017 D-01 edge amendments (for `configuration-engine` guided-selling handoff and any CRM↔Opportunity sync calls), ADR-036 downstream-consumer amendment, a single-writer migration and cutover runbook (no silent dual-write), FK-decoupling plan for all six `deals` FKs + `V11` trigger, inbox dedupe migration for `QuoteAccepted`, and `AccountsMerged` / `LegalHoldPlaced` / `RenewalOpportunityCreated` consumer contracts.
- Operational footprint grows by one Spring Boot service, one Flyway schema, one gateway route + CircuitBreaker + fallback, and cross-service eventual consistency on Lead conversion, Account merge, and org/contact display names.

---

## Acceptance criteria (adopted 2026-12-07 23:00 UTC)

Adopted by project owner `drg` on `2026-12-07 23:00 UTC` under **Option (a)**:

1. **Satisfied:** The project owner (`drg`) signed off on ADR-041, adopting Option `(a)` across `Q-01` through `Q-07` and updating the header `Status` and `Owner decision` (`2026-12-07 23:00 UTC`).
2. **Active (Option (a) accepted):** The DRG-687 extraction hold is resolved with **zero** extraction code, Maven module, PostgreSQL schema, Flyway migration, Kafka topic, `EventContractRegistry` entry, gateway alias, or event rename (mirroring [ADR-038](ADR-038-account-service-extraction.md)); any remaining DRG-687 follow-up is limited to documentation/product-copy alignment.
3. **Not applicable (Option (b) not selected):** Should a future ADR revisit extraction, no extraction PR may open until the required amendments (ADR-008, ADR-017 if applicable, ADR-036), port allocation in `docs/ARCHITECTURE.md`, and single-writer cutover runbook are accepted.

---

## References

- Linear [DRG-687](https://linear.app/drgamtd-workspace/issue/DRG-687) (BC-13-08; ADR-first hold: *"do not start extract until ADR is decided"*).
- [ADR-038](ADR-038-account-service-extraction.md) (Accepted 2026-11-23; parallel decision for `account-service` / DRG-692).
- [ADR-004](ADR-004-csrf-edge-boundary.md), [ADR-006](ADR-006-entities-never-at-api-boundary.md), [ADR-008](ADR-008-postgres-schema-per-service.md), [ADR-009](ADR-009-gateway-edge-only.md), [ADR-016](ADR-016-identity-authentication-service-trust.md), [ADR-017](ADR-017-synchronous-inter-service-communication.md), [ADR-018](ADR-018-event-delivery-guarantees-idempotency.md), [ADR-030](ADR-030-activity-timeline-and-mailbox-ingestion.md), [ADR-031](ADR-031-extensible-field-registry-and-saved-views.md), [ADR-032](ADR-032-multi-currency-pipeline-reporting.md), [ADR-033](ADR-033-crm-record-archive-purge-suppression.md), [ADR-036](ADR-036-account-tenant-ownership.md).
- [ARCHITECTURE.md](../ARCHITECTURE.md) §3–§4 (runtime topology, path ownership, ports 8080–8090).
- [UI-CRM-SLDS-design-contract.md](../design/UI-CRM-SLDS-design-contract.md) (Opportunities UI copy vs `/deals` routes).
- Repository files cited above, verified at commit `f1ab983a91f31b4a1696b567cbe99879e5d34fda`.

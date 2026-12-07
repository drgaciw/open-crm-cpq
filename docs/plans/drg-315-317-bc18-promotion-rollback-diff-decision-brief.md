# DRG-315, DRG-316, DRG-317 — BC-18 promotion, rollback, diff and history — Decision brief

**Status:** Accepted
**Stories:** DRG-315 (BC-18-02 sandbox environments and promotion workflow), DRG-316 (BC-18-03 rollback of a promoted
release), DRG-317 (BC-18-04 version diff and promotion history). **Parent:** DRG-280 (EPIC BC-18).
**Depends on:** DRG-314 (BC-18-01 model version aggregate). See section 1.
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `35352cdd`. No code changes in this brief.

> **Decisions:** F1 (d): Admin proposes; DealDesk, SalesVP or CFO give the verdict; the proposer never gives the verdict on their own proposal. F2–F8 as recommended. Order 314 → 315 → 316 → 317, one shared promotion-history table. Linear DRG-315 comment 29d32779.

> Filed by a Claude Code session at drg's request. Status changed to **Accepted** under drg's delegation; see the
> owner decision above. drg can override.

---

## 1. Dependency on DRG-314

All three stories build on the ModelVersion aggregate of DRG-314: promotion moves a version between environments,
rollback restores the prior active version, and diff/history read versions and their activations.

- Linear shows DRG-314 as Done. On `main` only its decision brief (`docs/plans/drg-314-model-version-aggregate-decision-brief.md`,
  PR #1226) has merged. A search of `backend/` finds no `ModelVersion`, `VersionTag`, `GetActiveVersion`, aggregate,
  table, endpoint or event.
- Its forks P1 to P9 are still undecided (owner slot blank). These briefs inherit them, mainly P1 (home service),
  P1b (event-driven or push), P5 (ChangeSet) and P6 (environment key and activation).
- **Verdict: DRG-315, DRG-316 and DRG-317 are blocked on DRG-314 acceptance (G07).** No buildable slice of 316 or 317
  independent of DRG-314 was found: both need the aggregate and the activation/promotion-history table. Part of 315
  (the PromotionVerdict rule) is a decision, not code, and cannot start before its home service is chosen.

## 2. Acceptance criteria vs `main`

All checked on `35352cdd` by text search of `backend/`. The GitNexus index is stale.

| Story | AC | State on main | Evidence |
| --- | --- | --- | --- |
| 315 | Promotion sandbox to production needs a PromotionVerdict from an authorized role | Not met. No `PromotionVerdict`, sandbox or environment concept anywhere. | zero hits for `PromotionVerdict` |
| 315 | `ReleasePromoted` carries from/to environment and version | Not met. No contract, topic or emitter. | zero hits for `ReleasePromoted`; `EventContractRegistry.java` and `KafkaTopics.java` have no such entry |
| 315 | Consumers reload the active version on `ReleasePromoted` | Not met. Nothing consumes a version-activation event. Closest: `RuleSetPublished` is only **reserved** with no payload class (`EventContractRegistry.java:231-232`, topic `KafkaTopics.java:43`). | same |
| 316 | Rollback restores prior active version, no data migration | Not met. No active-version pointer to roll back. | no `RollbackRelease` |
| 316 | `ReleaseRolledBack` emitted | Not met. | zero hits for `ReleaseRolledBack` |
| 316 | In-flight quotes keep the version they were priced with | Not met as a BC-18 guarantee. Pricing traces record a version stand-in but a published procedure/price-book version does not exist yet: `TraceVersions.java:18` "BC-18 is not landed". A catalog version id exists as a pin value (`CatalogVersion.java:17-18`, DRG-421) but this search found no BC-18 pin on quotes. Quote-service has only a local `pricebook_version` text column on change lines (`V1_14__lifecycle_changes.sql:80`, `ChangeLine.java:109-110`), not a BC-18 version id. | see F6 below |
| 317 | Diff shows added, removed and changed rules/prices | Not met. `QuoteVersionDiffer.java:17` is the **unrelated** quote-snapshot diff (quote lines), not a model-version diff. | `QuoteVersionDiffer.java:17,74` |
| 317 | History lists who promoted what and when | Not met. No promotion-history table. | no table or endpoint |

Local version integers stand in for BC-18 and must not be read as promoted revisions: `PricingProcedure.java:22-23`,
`V15__pricing_procedures.sql:7-8`, `CommercialPolicy.java:32`, `PricingProcedureReleasedEvent.java:16`.

## 3. Shared files and ordering

These touch files that AGENT.md:187 (PR stacking) lists as shared: `EventContractRegistry`, `KafkaTopics`,
`EventContractRegistryTest`, and the host service's Flyway migration sequence. Such PRs must not be stacked; each
starts its own stack off `main` or is serialized.

| Story | Flyway (in the DRG-314 P1 host) | Event contracts |
| --- | --- | --- |
| 315 | environment/promotion tables; the activation table from DRG-314 gains `from`/`to` columns or a promotion row per move | `ReleasePromoted` v1 (new constant, entry, topic); `EventContractRegistryTest` pin |
| 316 | no new table if rollback appends a promotion-history row (recommended); else one column | `ReleaseRolledBack` v1 (same three files) |
| 317 | none if history is a read of the 315 table; read endpoints only | none |

- **Proposed order, for drg to confirm: DRG-314, then 315, then 316, then 317.** Each would be a separate serialized PR off `main`, never
  stacked, because 315 and 316 both edit the registry and the migration sequence.
- 315, 316 and 317 share **one** promotion-history table (insert-only: version, environment, from/to, actor,
  timestamp, kind PROMOTE or ROLLBACK). Define it once in 315 so 316 and 317 add no schema.
- The next free migration number is whatever the host has on `main` when the PR starts. Do not reserve one now.

## 4. Gates

- **G07 (ADR acceptance)**: BC-18 placement needs its own ADR, as ADR-024 did for a new context. ADR-008 says one
  service owns one schema and does not authorize new ones (`ADR-008:6,24`); ADR-017 D-01 makes the sync call graph an
  allow-list, so any new service-to-service edge needs an amendment (`ADR-017:43`). The DRG-314 brief can be that
  ADR's draft.
- **G02 (deploy)** only if the owner picks a new `model-governance` service (DRG-314 P1(a)): new module, schema,
  gateway route, deploy.
- **G03 (flag enable)** if consumers' reload-on-promotion is introduced behind a flag; enabling stays drg's.
- **G04 (data)**: none expected. Rollback restores a pointer, not data (AC1 of 316). Seeding `production` is a
  migration, not a backfill.

## 5. Forks for the owner

| Fork | Options | Recommended | Why |
| --- | --- | --- | --- |
| F1 "Authorized role" for PromotionVerdict | (a) `Admin` only; (b) the approval roles `DealDesk`, `SalesVP`, `CFO`; (c) a new role, for example `ModelPromoter`; (d) Admin proposes, DealDesk/SalesVP/CFO give the verdict | Recommend **(d)**, which drg decides: promoting would be an Admin action, the verdict an approval-role decision, and the proposer would not give the verdict for their own promotion. | ADR-016 role set is `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin` (`ADR-016:70`). ADR-016 says Admin "decides nothing" in approvals (`ADR-016:392`), and quote review excludes Admin and the creator (`ADR-016:481-482`, `ReviewAuthority.java`); (d) follows that precedent by analogy. Roles-only access model applies (no per-account scoping). A new role needs an Entra app-role change, which is drg's call. |
| F2 Reuse approval-routing for the verdict | (a) reuse its approval flow; (b) a verdict call on the aggregate itself | **(b)** | (a) adds a pricing/model to approval-routing edge, an ADR-017 D-01 amendment, and approval-routing today models discount tiers, not releases. Revisit if release approvals need multi-step chains. |
| F3 Environment | open key; fixed enum | **Open key**, seeded with `production`; `sandbox` is created by CreateSandbox. Same column as DRG-314 P6, so no change when 315 lands. Names `[a-z0-9-]{1,32}`. | Keeps DRG-314 P6 compatible. A fixed enum needs a migration per new environment. |
| F4 `ReleasePromoted` v1 payload | minimal; full | `versionId`, `artefactType`, `artefactKey`, `contentHash`, `fromEnvironment`, `toEnvironment`, `promotedBy`, `promotedAt`, `verdictBy`. Topic `cpq.model-version.promoted`, PUBLISHED, outbox (ADR-018). | Meets "from/to environment and version" (315 AC2). Consumers reload by id. Follows DRG-314 P7 naming. |
| F5 `ReleaseRolledBack` v1 payload | same as F4; add reason | Same fields plus `rolledBackVersionId`, `restoredVersionId`, `reason`. Topic `cpq.model-version.rolled-back`. | Consumers use the same reload path. |
| F6 In-flight quotes | pin by version id at pricing time; re-price on rollback | **Pin**: the pricing trace and quote record the version id captured when priced; a promotion or rollback never rewrites it. | 316 AC3. Needs a version id source, so it depends on DRG-314 P9 (wiring owners). `TraceVersions` is the natural home in pricing-service. Quote-service today has only the local `pricebook_version` column on change lines (`V1_14__lifecycle_changes.sql:80`, `ChangeLine.java:109-110`), also `policy_version` and `pricing_trace_id` (`V1_14:77-78`); it has no BC-18 version id, so F6 would add one or reuse the trace id. |
| F7 Diff output | free text; structured | **Structured ADDED/CHANGED/REMOVED per `itemId`**, computed from the two versions' DRG-314 P5 ChangeSet lists (no content access needed). | Matches 317 AC1. Do not reuse `QuoteVersionDiffer`: different domain. A diff of price values (not just ids) needs the owners' content, so it would use their read APIs and a D-01 edge; defer. |
| F8 History fields | minimal; full | `versionId`, `artefactType`, `artefactKey`, `fromEnvironment`, `toEnvironment`, `kind`, `actor`, `verdictBy`, `occurredAt`, `reason`. Admin read only, paged. | Meets "who promoted what and when" (317 AC2). |

## 6. Open for the owner

1. Accept DRG-314 P1 to P9 (or amend), as an ADR (G07). Nothing below can start before that.
2. F1: the authorized-role rule for PromotionVerdict (recommended: Admin proposes, DealDesk/SalesVP/CFO decide, never the same actor).
3. F2: verdict on the aggregate itself (recommended) or through approval-routing.
4. F3: open environment key seeded with `production` (recommended) or a fixed enum.
5. F4/F5: topic names and payloads.
6. F6: confirm in-flight quotes pin by version id at pricing time.
7. F7: structured ADDED/CHANGED/REMOVED diff per `itemId` from the ChangeSet (recommended); defer price-value diffs.
8. F8: promotion-history fields and Admin-only read.
9. Confirm the proposed order 315, 316, 317 with one shared promotion-history table.

## 7. Not verified

- GitNexus index is stale; "no implementation" comes from a text search of `backend/` on `35352cdd`.
- No quote-side BC-18 pin was found, but the search was by name only.
- DRG-314 Done state was read from Linear; the repo has only its brief.
- No Jev review was run for this docs-only brief.

# DRG-1013 — Merge Controls, Runtime Containment & Rollback Audit (Base `42e97690`)

- **Date:** 2026-12-09
- **Base Commit Audited:** `42e97690` (`42e97690e610d0323a22cac2545477619c612ce8`, `origin/main`)
- **Governance:** Sprint 2 Loop 1 — Wave 27 Task `W27.3` (`DEC-028`, strictly read-only audit; **zero** edits to `.github/**`, GitHub rulesets, `application*.yml`, `Jenkinsfile`, `docs/ci-contract.yaml`, or `scripts/ci/**`)
- **Scope:**
  1. Live GitHub branch protection ruleset `15678208` (`Protect main branch`) & `.github/CODEOWNERS` audit.
  2. Exhaustive committed runtime hold-flag & fail-closed containment audit across `backend/services/*/src/main/resources/application*.yml` and core guard classes.
  3. Complete database rollback script inventory across `backend/services/*/src/main/resources/db/rollback/*.sql`.
  4. Honest audit boundaries & prioritized, owner-authorized remediation recommendations.

---

## 1. Live Branch Protection Ruleset (`15678208`) & `.github/CODEOWNERS` Audit

### 1.1 Live GitHub Ruleset `15678208` ("Protect main branch")
Grounded in the live GitHub API read of `https://api.github.com/repos/drgaciw/open-crm-cpq/rulesets/15678208` (updated `2026-11-11T16:54:53.918-05:00`, recorded in Sprint 2 intake):

| Ruleset Parameter | Live Value (`15678208`) | Containment Assessment |
|---|---|---|
| `enforcement` | **`active`** (`~DEFAULT_BRANCH`) | Enforced on `main` |
| `bypass_actors` / `current_user_can_bypass` | **`[]`** / **`"never"`** | Strong: no bypass actors configured |
| `deletion` / `non_fast_forward` / `required_linear_history` | **Enabled** (all 3 rules active) | Strong: protects commit history & prevents force-push/deletion |
| `pull_request.required_approving_review_count` | **`0`** | **Containment Gap (High):** PRs outside `CODEOWNERS` paths can merge with 0 human approvals once required checks are green |
| `pull_request.dismiss_stale_reviews_on_push` | **`true`** | Good: invalidates approvals after new pushes |
| `pull_request.require_code_owner_review` | **`true`** | Good for sensitive paths covered by `.github/CODEOWNERS` (6 path rules only) |
| `pull_request.require_last_push_approval` | **`false`** | Moderate gap when combined with `required_approving_review_count: 0` |
| `pull_request.required_review_thread_resolution` | **`false`** | **Containment Gap (High):** Unresolved Codex/reviewer P1/P2 review threads (such as GH `#1332`, `#1336`, `#1341`, `#1342`, `#1346`, `#1347` findings) do NOT block merge |
| `pull_request.require_extra_approval_for_unattributed_changes` | **`true`** | Good: guards unattributed commits |
| `pull_request.allowed_merge_methods` | `["merge", "squash", "rebase"]` | Standard |
| `required_status_checks.strict_required_status_checks_policy` | **`true`** | Good: requires up-to-date branch before merge |
| `required_status_checks.required_status_checks` (3 contexts, GitHub Actions `integration_id: 15368`) | `Backend Unit (PR gate)` (`.github/workflows/pr-check.yml:24-25`), `Frontend (PR gate)` (`.github/workflows/pr-check.yml:53-54`), `Frontend npm audit (PR gate)` (`.github/workflows/pr-check.yml:69-70`) | **Containment Gap (High):** Neither `flyway-order` (`.github/workflows/pr-check.yml:86-88`, hosted on every PR) nor any Docker PostgreSQL `Backend Integration` gate is required before merge |

### 1.2 Committed `.github/CODEOWNERS` Entries (`42e97690`)
Exact contents verified at `.github/CODEOWNERS:1-8`:

| Line (`42e97690`) | Protected Pattern | Owner | Gap Observation |
|---|---|---|---|
| `.github/CODEOWNERS:3` | `/.github/` | `@drgamtd0` | Protects GitHub workflows & CODEOWNERS itself |
| `.github/CODEOWNERS:4` | `/Jenkinsfile` | `@drgamtd0` | Protects Jenkins pipeline |
| `.github/CODEOWNERS:5` | `/infra/jenkins/` | `@drgamtd0` | Protects Jenkins infra |
| `.github/CODEOWNERS:6` | `**/db/migration/` | `@drgamtd0` | Protects Flyway migrations (note: `**/db/rollback/` and `**/application*.yml` are **not** listed) |
| `.github/CODEOWNERS:7` | `/docs/ci-contract.yaml` | `@drgamtd0` | Protects CI contract |
| `.github/CODEOWNERS:8` | `/docs/adr/` | `@drgamtd0` | Protects ADRs |

**Key Finding:** Because `required_approving_review_count` is `0` and `**/application*.yml`, `frontend/proxy.conf.json`, and `**/security/**` are NOT in `.github/CODEOWNERS`, a PR that flips a runtime hold flag in `application.yml` without touching a migration or workflow would not automatically trigger a `CODEOWNERS` review unless caught by unit/fitness tests or manual review.

---

## 2. Committed Runtime Hold Flags & Fail-Closed Containment Matrix (`42e97690`)

Every standing runtime hold flag across all backend services and shared libraries was verified on `42e97690`. **100% of committed runtime holds remain safely in their held / default-off state:**

| Hold / Runtime Switch | Committed Default (`42e97690`) | Exact Verified Citation (`path:line` on `42e97690`) | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005 dual-read hold) | **`true`** | `backend/services/quote-service/src/main/resources/application.yml:95`; `backend/services/quote-service/src/main/resources/application-test.yml:30`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` | **HELD / SAFE** |
| `opencrm.saga.enabled` (Q2R saga listener & sweeper) | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38`; `backend/services/order-service/src/main/java/com/opencrm/order/saga/config/SagaProperties.java:21-25` | **HELD / OFF** |
| `opencrm.outbox.relay.enabled` (ADR-018 outbox relay) | **`false`** (opt-in auto-config) | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14,25` | **HELD / OFF** |
| `opencrm.amendment.s4.enabled` (`DRG-625` S4 apply gate) | **`false`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-88`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37` | **HELD / OFF** |
| `opencrm.amendment.routing.document-path-tenants` (`LEGACY` routing) | **`""`** (empty allow-list) | `backend/services/contract-asset-management/src/main/resources/application.yml:90`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:36` | **HELD / EMPTY** |
| `#749` `AssetLifecycleReadiness` default | **`false`** (fail-closed) | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:30-38,44,57-59` | **HELD / FALSE** |
| `opencrm.pricing.ramp.enabled` (ADR-023 D-06 Ramp hold) | **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:115-117`; `backend/services/quote-service/src/main/resources/application.yml:121-122` | **HELD / OFF** |
| `opencrm.pricing.metrics.acv-version` (ADR-023 D-03 ACV formula) | **`legacy`** | `backend/services/pricing-service/src/main/resources/application.yml:108-110`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/AcvVersionProperties.java:16-19` | **HELD / LEGACY** |
| `opencrm.pricing.line-rules.enabled` | **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:111-114` | **HELD / OFF** |
| `opencrm.pricing.margin.source` (`DRG-438`) | **`placeholder`** | `backend/services/pricing-service/src/main/resources/application.yml:119-123` | **HELD / PLACEHOLDER** |
| `opencrm.crm.quote-accepted.kafka.enabled` & `renewal-opportunity.kafka.enabled` | **`false`** / **`false`** | `backend/services/crm-service/src/main/resources/application.yml:140-146` | **HELD / OFF** |
| `opencrm.crm.amendment-reforecast.enabled` (`DRG-600`) | **`false`** (code default) | `backend/services/crm-service/src/main/java/com/opencrm/crm/reforecast/AmendmentReforecastService.java:40,69-73` | **HELD / OFF** |
| CAM `V1_34` `auto_renew_enabled` / `auto_kickoff_enabled` | **`false`** / **`false`** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_34__add_amendment_modes_and_renewal_settings.sql:20-21` | **HELD / OFF** |
| `opencrm.jev.*.enabled` (ADR-015 Jev advisory across all services) | **`false`** (`transport: noop`, empty `api-key`) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,54`; `backend/services/approval-routing/src/main/resources/application.yml:72-82`; `backend/services/crm-service/src/main/resources/application.yml:109-123`; `backend/services/quote-service/src/main/resources/application.yml:107-117` | **HELD / OFF** |

---

## 3. Database Rollback Script Inventory (`42e97690`)

A repository-wide scan of `backend/services/*/src/main/resources/db/rollback/*.sql` on `42e97690` confirms **49** rollback scripts across **8** backend services:

| Service | Rollback Scripts | Version Range | Non-`CASCADE` Count | `CASCADE` Findings (Pre-Existing) |
|---|---:|---|---:|---|
| `approval-routing` | **7** | `V1_12` – `V1_18` | 7 / 7 | None |
| `contract-asset-management` | **26** | `V1_11` – `V1_40` (excl. `V1_15`, `V1_18`, `V1_23`, `V1_24`) | 26 / 26 | None — all Loop 2–4 rollbacks (`V1_34`..`V1_40`) verified non-`CASCADE` + PG16 `.target(...)` tested |
| `crm-service` | **5** | `V21`, `V23`, `V25` – `V27` | 5 / 5 | None |
| `document-generation` | **2** | `V1_7` – `V1_8` | 2 / 2 | None |
| `order-service` | **3** | `V1_1` – `V1_3` | 1 / 3 | `backend/services/order-service/src/main/resources/db/rollback/V1_1__drop_orders_schema.sql:1-10` and `backend/services/order-service/src/main/resources/db/rollback/V1_3__drop_order_tables.sql:1-9` contain `CASCADE` |
| `pricing-service` | **4** | `V18` – `V21` | 3 / 4 | `backend/services/pricing-service/src/main/resources/db/rollback/V20__drop_rate_tier_schedules.sql:1-19` contains `CASCADE`; `V21` (`backend/services/pricing-service/src/main/resources/db/rollback/V21__revert_commercial_decision_snapshots.sql:1-17`) is non-`CASCADE` + PG16 `.target("21")` tested |
| `product-service` | **1** | `V1_16` | 1 / 1 | None (`V1_16` non-`CASCADE` + PG16 tested) |
| `quote-service` | **1** | `V1_29` | 1 / 1 | None (`V1_29` non-`CASCADE` + PG16 tested) |
| **Total** | **49** | — | **46 / 49** | **3 legacy scripts contain `CASCADE`; 0 recent Loop 1–5 scripts use `CASCADE`** |

---

## 4. Honest Audit Gaps & External Visibility Boundaries

1. **Deployed Production / Staging Environments Not Accessible:** This audit inspected committed repository configuration on `42e97690` and the live GitHub ruleset API snapshot (`15678208`). Deployed environment variables (`OPENCRM_SAGA_ENABLED`, `OPENCRM_AMENDMENT_S4_ENABLED`, `JEV_ENABLED`, `APPROVALS_LEGACY_LOCAL_READ`, etc.) in live clusters, Kubernetes secrets, or cloud vaults cannot be verified from this workspace.
2. **Graphite UI / Merge-Queue Settings Not Accessible:** Graphite workspace automerge / stack-merge configuration is outside the GitHub ruleset API and repository files and must be confirmed directly in the Graphite UI by the repo owner.
3. **Notion MCP Unauthorized (`401`):** Notion documentation pages could not be queried or reconciled in this session (`401` unauthorized).
4. **GitNexus (`GITNEXUS_ABSENT` in `w03`):** `.gitnexus/` is not present in the isolated worker worktree; this audit is strictly read-only on repo files and modified zero symbols.

---

## 5. Prioritized Owner-Authorized Remediation Recommendations (Read-Only — Not Applied)

No ruleset, workflow, or `CODEOWNERS` edits were made by `W27.3`. Recommended follow-up actions for owner `drg` approval:

1. **P0 — Enable `required_review_thread_resolution: true` on Ruleset `15678208`:** Prevents PRs with unresolved P1/P2 automated or human review threads (such as the Codex findings tracked in Sprint 2) from merging before disposition.
2. **P0 — Add `flyway-order` and a Docker PostgreSQL `Backend Integration` Gate to Ruleset `15678208`:** `flyway-order` already executes on every PR (`.github/workflows/pr-check.yml:87-112`) and can be promoted immediately; promoting a targeted or full Docker PostgreSQL 16 `Backend Integration` check closes the gap where schema/concurrency/trigger bugs bypass PR gates.
3. **P1 — Extend `.github/CODEOWNERS` to Runtime Hold & Security Surfaces:** Add `**/src/main/resources/application*.yml`, `**/db/rollback/`, and `/frontend/proxy.conf.json` to `.github/CODEOWNERS` so accidental runtime hold flips or rollback `CASCADE` additions always require `@drgamtd0` approval even while `required_approving_review_count` stays `0` for low-risk PRs.
4. **P1 — Enforce `required_approving_review_count >= 1` (or Scoped Team Review) + Verify Graphite Auto-Merge Policy:** Confirm in Graphite UI that auto-merge respects `required_review_thread_resolution` and does not bypass unresolved bot findings.
5. **P2 — Replace `CASCADE` in 3 Legacy Rollback Scripts:** Refactor `order-service` `V1_1`/`V1_3` and `pricing-service` `V20` rollback scripts to explicit dependency-ordered `DROP` statements matching the Loop 1–5 non-`CASCADE` standard.

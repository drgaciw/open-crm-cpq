# Loop 5 Ramp Residuals Verification Report (`DRG-633`, `DRG-634` & `DRG-627` Brief Sign-Off)

- **Date:** 2026-12-08
- **Base Integration SHA:** `c78e6def` (`c78e6defecd62bdcb6273a85c35187ea90b61857`, `factory/20261207-123040/integration`, byte-identical tree to `PR #1347` `618057b3` on `origin/main` `1e427f9a`)
- **Governance:** Owner `drg` sign-off (`2026-12-08 21:19 UTC` / `16:19 EST`, `"proceed i confirm"`) & `DEC-026` (Loop 5 / Wave 25 Task `W25.3`, strictly docs-only)
- **Scope:**
  1. Non-destructive additive `DEC-026` owner sign-off headers prepended to `docs/renewals-amendments/prereq/story-drg-633-ramp-percent-decision-brief.md` (adopting Recommended `OQ-633-1..12`), `docs/renewals-amendments/prereq/story-drg-634-ramp-short-period-decision-brief.md` (adopting Recommended `OQ-634-1..13`), and `docs/renewals-amendments/prereq/story-drg-627-blocked-unit-recovery-contract.md` (adopting Recommended `OQ1..OQ9` Option A while preserving all 6 Hard Refusals & `#749` `ASSET_LIFECYCLE_HOLD`).
  2. Fresh live verification on `c78e6def` of landed `#750` ramp authoring delivery for `DRG-633` & `DRG-634` across `quote-service` unit tests (**79/79 PASS**), `quote-service` Docker PostgreSQL 16 ITs (**26/26 PASS**), and frontend `cpq-quotes` Vitest ramp editor spec (**57/57 PASS**) — **162/162** fresh tests passing with **0** failures, **0** errors, **0** skipped.
  3. Zero product code edits, zero Flyway migrations, and strict preservation of all standing runtime holds.
- **Base-SHA Honesty:** Every `path:line` citation below is programmatically verified against Base SHA **`c78e6def`** (`0` broken citations), with **zero** references to in-flight sibling `W25.1` (`DRG-627` CAM code) or `W25.2` (`DRG-622`/`DRG-623` docs) files.

---

## 1. Per-Issue Verification Matrix (`c78e6def`)

| Issue | Domain / Service | Loop 5 Disposition (`DEC-026`) | Verified Landed Evidence (`path:line` on `c78e6def`) | Fresh Executed Proof (`W25.3`) | Status |
|---|---|---|---|---|---|
| **`DRG-633`** | Ramp non-compounding percent option (`quote-service` `V1_16` + `ramp/**`, `frontend/libs/cpq/quotes`) | **Verify-only + owner sign-off** (`OQ-633-1..12` adopted; `0` new Flyway, `0` code edits; Ramp hold `opencrm.pricing.ramp.enabled=false` & `acv-version=legacy` preserved; `#803 OQ2–OQ7` untouched) | `backend/services/quote-service/src/main/resources/db/migration/V1_16__ramp_escalator_compounding.sql:1-3`; `backend/services/quote-service/src/main/java/com/opencrm/quote/lineitem/QuoteLineItem.java:136-137`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorDto.java:19-28`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorExpander.java:46-64,77-87,146-160,172-180`; `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.ts:436,898-899,944-945`; `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.html:213-214`; `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.spec.ts:505,524` | `quote-service` ramp unit (**79/79 PASS**, incl. `RampEscalatorExpanderTest` `23/23`, `RampEscalatorMetadataTest` `4/4`) + PG16 ITs (**26/26 PASS**, incl. `RampCompoundingMigrationIntegrationTest` `1/1`, `RampSchedulePersistenceIntegrationTest` `16/16`, `RampHttpConcurrencyIntegrationTest` `9/9`) + Vitest `quote-ramp-editor.component.spec.ts` (**57/57 PASS**) | **VERIFIED** |
| **`DRG-634`** | Ramp short final period when term does not divide evenly (`quote-service` `ramp/**`, `frontend/libs/cpq/quotes`) | **Verify-only + owner sign-off** (`OQ-634-1..13` adopted; `0` new Flyway, `0` code edits; D-04 renewal lock refusal `RAMP_TERM_MISMATCH` not rewritten by citation; Ramp hold preserved; `#803 OQ2–OQ7` untouched) | `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorExpander.java:27-57,77-161` (ceil count `:42-45`, short final months `Math.min(...)` `:53`, contiguous `extend` & `TOO_MANY_PERIODS` ceiling `:131-159`); `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.ts:233-237,535,569,917`; `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.html:171`; `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.spec.ts:434,505,587` | `quote-service` ramp unit (**79/79 PASS**, incl. `RampEscalatorExpanderTest` `23/23`, `RampScheduleValidatorTest` `13/13`, `RampScheduleQueryServiceTest` `10/10`, `QuoteLineItemServiceRampTest` `11/11`, `QuoteServiceRampTest` `17/17`) + PG16 ITs (**26/26 PASS**) + Vitest `quote-ramp-editor.component.spec.ts` (**57/57 PASS**) | **VERIFIED** |
| **`DRG-627`** | S4 blocked-unit recovery contract (`docs/` sign-off only in `W25.3`; CAM implementation executes concurrently in `W25.1`) | **Brief owner sign-off** (`OQ1..OQ9` Option A adopted; all **6 Hard Refusals** & `#749` `ASSET_LIFECYCLE_HOLD` preserved; `0` Flyway; `DocumentApplyOrchestrator.java` untouched) | `docs/renewals-amendments/prereq/story-drg-627-blocked-unit-recovery-contract.md:59-68,81-95,103-206` (Hard Refusals `:63-68`, `OQ1..OQ9` table `:87-95`, fork details `:103-206`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37` | Non-destructive `DEC-026` sign-off header prepended preserving historical Proposal header verbatim; `W25.1` code verified independently in Wave 25 review & Wave 26 closure | **BRIEF SIGNED OFF** |

---

## 2. Detailed Landed Implementation Verification (`DRG-633` & `DRG-634` on `c78e6def`)

### 2.1 `DRG-633` — Non-Compounding Percent Ramp Option
- **Additive Schema (`V1_16`):** `backend/services/quote-service/src/main/resources/db/migration/V1_16__ramp_escalator_compounding.sql:1-3` adds nullable `ramp_escalator_compounding BOOLEAN` to `quote.quote_line_items` (mapped at `backend/services/quote-service/src/main/java/com/opencrm/quote/lineitem/QuoteLineItem.java:136-137`) where `NULL` preserves legacy compound growth with zero backfill required.
- **DTO & Arithmetic:** `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorDto.java:26-27` exposes optional `Boolean compounding` (`null`/omitted = compound, `false` = non-compounding). `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorExpander.java:59-62,147-150,172-180` computes non-compounding percent increments via `base + baseIncrement * (index + 1)` rounded `HALF_UP` at `UNIT_SCALE = 4` (avoiding cumulative rounding drift) across both `expand` and `extend`, while leaving `AMOUNT` mode non-compounding and preserving authored steps unchanged on `extend`.
- **Frontend Authoring UI:** `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.ts:436,898-899,944-945` defaults `compounding` to `true`, omits `compounding` on the wire when compound, sends `{ compounding: false }` only on explicit non-compounding opt-in, and restores saved schedules faithfully (`frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.html:213-214`).

### 2.2 `DRG-634` — Short Final Period When Term Does Not Divide Evenly
- **Backend Expander & Ceilings:** `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampEscalatorExpander.java:42-57` computes period count via integer ceiling `((long) durationInMonths + everyMonths - 1) / everyMonths`, enforces `count > maxPeriods` (`TOO_MANY_PERIODS`), and assigns the final period `Math.min(everyMonths, durationInMonths - (index * everyMonths))` months at the unprorated absolute unit price for that step index. `RampEscalatorExpander.java:77-161` preserves existing authored steps (including existing short tails) on `extend`, enforces contiguity (`GAP`/`OVERLAP`) and `countLong + existing.size() > maxPeriods` (`TOO_MANY_PERIODS`), and emits any remainder as a final short period.
- **Frontend Short-Tail Support:** `frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.ts:233-237,535,569,917` allows positive terms that do not divide evenly by `everyMonths`, displays explicit UI guidance (`frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.html:171`: `"A short final period covers any remaining months."`), and covers generation, non-compounding short tails, and atomic extension in `quote-ramp-editor.component.spec.ts:434,505,587`.

---

## 3. Fresh Live Verification Results on `c78e6def` (`W25.3`)

All backend commands executed with `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25` and `SPRING_PROFILES_ACTIVE=test`. **`mvnw install` was NOT executed.**

| # | Suite & Scope | Exact Command Executed | Result | Observed Fresh Counts |
|---|---|---|---|---|
| 1 | `quote-service` Ramp Unit Tests (7 classes) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/quote-service -Dtest='RampEscalatorExpanderTest,RampEscalatorMetadataTest,RampScheduleQueryServiceTest,RampScheduleValidatorTest,RampPricingYamlTest,QuoteLineItemServiceRampTest,QuoteServiceRampTest'` | **PASS** | **79/79** (`RampEscalatorExpanderTest` `23`, `QuoteServiceRampTest` `17`, `RampScheduleValidatorTest` `13`, `QuoteLineItemServiceRampTest` `11`, `RampScheduleQueryServiceTest` `10`, `RampEscalatorMetadataTest` `4`, `RampPricingYamlTest` `1`; `0` fail, `0` err, `0` skip in `8.61 s`) |
| 2 | `quote-service` Ramp Docker PostgreSQL 16 ITs (3 classes) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/quote-service -Dgroups=integration -DexcludedGroups='' -Dtest='RampSchedulePersistenceIntegrationTest,RampCompoundingMigrationIntegrationTest,RampHttpConcurrencyIntegrationTest'` | **PASS** | **26/26** on Docker PostgreSQL 16 (`RampSchedulePersistenceIntegrationTest` `16`, `RampHttpConcurrencyIntegrationTest` `9`, `RampCompoundingMigrationIntegrationTest` `1`; `0` fail, `0` err, `0` skip in `44.26 s`) |
| 3 | Frontend `cpq-quotes` Ramp Editor Vitest Spec | `cd frontend && CI=true NX_DAEMON=false NX_TUI=false npx nx test cpq-quotes -- run quote-ramp-editor.component.spec.ts </dev/null` | **PASS** | **57/57** (`1` test file passed, `57` tests passed, `0` failed in `1.77 s` Vitest / `4.5 s` Nx). *Note:* Vitest v5 CLI rejects `--testFile=...` (`CACError: Unknown option '--testFile'`); running with Vitest's positional `run quote-ramp-editor.component.spec.ts` executed the exact spec file (`frontend/libs/cpq/quotes/src/lib/quote-ramp-editor/quote-ramp-editor.component.spec.ts:1-1326`). |

**Combined Fresh Verification Total (`W25.3` on `c78e6def`):** **162/162 PASS** (`79` unit + `26` Docker PG16 IT + `57` Vitest; `0` failures, `0` errors, `0` skipped).

---

## 4. `DEC-026` Owner Sign-Off Inventory (3 Briefs Owned by `W25.3`)

All 3 owned brief files carry non-destructive additive `DEC-026` owner `drg` (`2026-12-08 21:19 UTC` / `16:19 EST`) Accepted sign-off headers prepended immediately beneath the H1 heading while preserving every historical Proposal line verbatim:

| Issue | Brief Path (Base `c78e6def` verified) | Adopted Forks (`DEC-026`) |
|---|---|---|
| `DRG-633` | `docs/renewals-amendments/prereq/story-drg-633-ramp-percent-decision-brief.md:1-15,92-103` | Recommended `OQ-633-1..12` (verify-only residual closure; `0` Flyway; Ramp hold intact) |
| `DRG-634` | `docs/renewals-amendments/prereq/story-drg-634-ramp-short-period-decision-brief.md:1-15,89-101` | Recommended `OQ-634-1..13` (verify-only residual closure; `0` Flyway; Ramp hold intact) |
| `DRG-627` | `docs/renewals-amendments/prereq/story-drg-627-blocked-unit-recovery-contract.md:1-15,59-68,87-95` | Recommended `OQ1..OQ9` Option A preserving all 6 Hard Refusals & `#749` hold (authorizing `W25.1` internal-only recovery tooling; `0` Flyway) |

---

## 5. Standing Runtime Holds Verification (`c78e6def`)

All standing ramp, ACV, S4, dual-read, Kafka/outbox/saga, and Jev holds remain strictly default-off / untouched on `c78e6def`:

| Hold / Property | Committed Default on `c78e6def` | Exact Verified Citation (`c78e6def`) |
|---|---|---|
| `opencrm.pricing.ramp.enabled` (`quote-service` & `pricing-service`) | **`false`** (Ramp hold; verified by `RampPricingYamlTest` `1/1`) | `backend/services/quote-service/src/main/resources/application.yml:121-122`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampPricingProperties.java:9-13`; `backend/services/quote-service/src/test/java/com/opencrm/quote/ramp/RampPricingYamlTest.java:1-34`; `backend/services/pricing-service/src/main/resources/application.yml:111-113` |
| `opencrm.pricing.metrics.acv-version` | **`legacy`** (separate from ramp flag per ADR-023 D-03) | `backend/services/pricing-service/src/main/resources/application.yml:110`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/AcvVersionProperties.java:16-19` |
| `approvals.legacy-local-read-enabled` | **`true`** (dual-read hold) | `backend/services/quote-service/src/main/resources/application.yml:95` |
| `#749` `AssetLifecycleReadiness` & `opencrm.amendment.s4.enabled` | **`false`** / **`false`** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37`; `backend/services/contract-asset-management/src/main/resources/application.yml:86-90` |
| `opencrm.jev.*.enabled` | **`false`** | `backend/services/quote-service/src/main/resources/application.yml:108,117`; `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,48-54` |

---

## 6. Honest Disclosures & Known Gaps

1. **`DRG-339` Remains In Progress:** Schedule/step application on accept (`DRG-339`) remains **In Progress**; passing authoring tests here do **not** justify enabling `opencrm.pricing.ramp.enabled`. The Ramp hold stays strictly `false`.
2. **`#803` (`DRG-534`) Open `OQ2–OQ7` Untouched:** Nothing in `W25.3` adopts or closes open `OQ2–OQ7` from `#803` (`DRG-534`), accepts `specs/ramp-amendments.md`, or enables percent regeneration on amendments.
3. **`DRG-635` Scored Separately:** Sibling `DRG-635` (persist extended term on the same `#750` PR head) is scored independently and is not closed by `DRG-633` or `DRG-634`.
4. **Original `#750` Pre-Implementation RED Not Retroactively Claimed:** As noted in `story-drg-633-ramp-percent-decision-brief.md` and `story-drg-634-ramp-short-period-decision-brief.md` (historical PRE-PASS 82 hygiene comments), no original pre-implementation failing-first commit exists for `#750`'s initial arithmetic slice, and none is retroactively fabricated here. Residual closure rests transparently on owner `drg` `DEC-026` sign-off plus fresh verification of all **162/162** tests on `c78e6def`.
5. **Test Scope & `GITNEXUS_ABSENT`:** `W25.3` is strictly docs-only (`4` files under `docs/**`, `0` code/SQL/YAML/script edits); full 19-module backend CI, full frontend CI (`scripts/ci/frontend.sh`), and repository-wide GitNexus re-index + `detect-changes` execute after Wave 25 merges (`W25.1` + `W25.2` + `W25.3`) at Wave 26 Loop 5 closure.

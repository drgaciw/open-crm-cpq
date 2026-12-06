# DRG-614 Ramp R1 rollout readiness: evidence and decision brief

**Status:** Proposed. Evidence and decisions only. Nothing here enables a flag, deploys, changes a secret or touches data.
**Issue:** DRG-614 (parent DRG-283; related DRG-336, DRG-339, DRG-539).
**Verified against:** `origin/main` at `f09e2e22`, 2026-12-06.
**Decision owner:** _blank (drg to fill)_ **Decision date:** _blank_

This brief applies to gates G02 (deploy), G03 (flag enable) and G05 (secrets). Each item below says what is ready, what is missing and what drg must supply. No item is decided here.

## Verdict per scope item

| # | Item | Ready on main | Missing | Verdict |
|---|------|---------------|---------|---------|
| 1 | Non-prod enablement (`acv-version=term-years`, then ramp flag) | Both switches exist and default off | No environment, no recorded enablement | Blocked on G02, G03 |
| 2 | Real Entra login | Runbook, manifest and `tid` handling exist | Never exercised; harness fixture lacks `tid` | Blocked on G02, G05 |
| 3 | Rollback fault injection | Flag-off behaviour is unit and harness tested | No mid-flight flag toggle run; no stored-ramp-quote flag-off check | Not started; needs 1 |
| 4 | Broad UAT and chaos | Scripts exist (not in CI) | No ramp coverage in the chaos script; no run recorded | Not started; needs 1 |
| 5 | Spreadsheet reconciliation | AC-01/AC-02 expected figures are fixed | No spreadsheet, no sample, no real deals | Not started; needs G04 inputs |

## 1. Non-prod enablement

Ready:
- `opencrm.pricing.metrics.acv-version` defaults to `legacy` (`backend/services/pricing-service/src/main/resources/application.yml:107-110`).
- `opencrm.pricing.ramp.enabled` defaults to `false` in pricing-service (`application.yml:111-114`) and in quote-service (`backend/services/quote-service/src/main/resources/application.yml:120-123`). Both services bind the same prefix (`RampPricingProperties.java:9` in each).
- Pricing-service refuses to start with the ramp flag on and ACV not `term-years` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/RampPricingStartup.java:22-27`). This matches the issue text.
- ADR-023 is Accepted and states that turning the flag on is not part of Acceptance (`docs/adr/ADR-023-price-ramp-schedule-model.md:3`).

Missing:
- No committed environment overlay sets either property (`grep` of `infra/` and the services' YAML found none). Setting them means an environment-variable or config change in a named environment.
- The owner sign-off of 2026-10-15 is cited by the issue. This lane did not find it in the repo; it is unverified here.
- Two services must agree: if pricing is on and quote is off (or the reverse), schedule authoring and calculation diverge. The brief treats "enable both together" as a drg decision (Q2).

Needs from drg: name the non-prod environment (G02), approve the flag change and its window (G03), and say who applies it.

## 2. Real Entra login

Ready:
- Go-live runbook with app registrations, role assignments, per-service environment and a verify checklist (`docs/runbooks/identity-go-live.md`, sections 1 to 7 at lines 17, 32, 49, 87, 102, 108, 118). It also has a rollback exercise table to fill in (line 138).
- `infra/entra/opencrm-identity.json` is the declared Entra configuration, kept in step with code by `SecurityBaselineFitnessTest`.
- The 2026-10-10 evidence used a synthetic RSA JWT and JWKS and says no Entra authorization-code/PKCE/session login was exercised (`docs/plans/ramp-lifecycle-20261010-evidence.md:3, 107`).

Missing:
- No real tenant run is recorded. The runbook needs a tenant, an AKS cluster with workload identity, a host with TLS and Redis (runbook lines 9-15). Whether non-prod has these is unknown to this lane.
- A distinct seller and approver test identity. The earlier Linear request (comment on DRG-614, 2026-11-24, `scope.production-sso-erp-delivery`) asks for the same and is still unanswered there.

**Known item, harness fixture needs a `tid` claim.** Quote routes now return 403 `TENANT_REQUIRED` for a token without `tid` (`backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalAccess.java:35-42`; also `QuotePolicyExceptionService.java:95`, `ComparisonService.java:72`, `LifecycleChangeService.java:532`). The synthetic tokens in `scripts/verification/ramp-lifecycle-acceptance.mjs:43-44` carry `sub`, `oid`, `scp` and `roles` but no `tid`, and the file has no `tid` anywhere. Expected effect: the harness's quote-service steps would fail on current main. This lane has not run the harness (it needs the Windows launcher, Docker and a database password), so the failure is inferred from the code, not observed. A real Entra access token carries `tid` natively, so the gap is in the fixture only. Fix is one added claim on both fixture identities, in a separate code PR. Not made here, so this brief stays docs-only.

Needs from drg: tenant and environment (G02), the secure channel for credentials (G05), and test identities. No secret is requested in this PR.

## 3. Rollback fault injection

Ready:
- AC-08 flag-off in pricing: `PricingRampEngineTest.java:142` (`ac08FlagOff`) expects 422 `RAMP_NOT_SUPPORTED` (thrown at `PricingExecutionService.java:326`).
- Quote-service maps that to a 422 and persists no totals: `QuoteServiceRampTest.java:401` (`calculateFlagOffIsNotSupported`); mapping at `QuoteService.java:1008`.
- Harness group 9: flag-off rejects ramp authoring with no line written, and flat quote calculation still succeeds (`scripts/verification/ramp-lifecycle-acceptance.mjs:595-601`). That used a separate process start with the flag off, not a toggle mid-flight (evidence file line 26 and 108).

Missing:
- A run that turns the flag off while quotes are open, then checks flat quotes and stored ramp quotes together.
- What should happen to a stored ramp quote when the flag is off is not stated in a test this lane found. The AC-08 text covers a request carrying a schedule, not a read of an already-stored quote. This is an open question for drg (Q4); the brief does not assume an answer.

Depends on item 1.

## 4. Broad UAT and chaos

Ready:
- `frontend/e2e/chaos-crm.mjs`, `uat-full.mjs`, `uat-ramp-extend-term.mjs`, and the ramp browser scripts under `scripts/verification/` (`ramp-browser-acceptance.mjs`, `ramp-followups-browser-acceptance.mjs`). None is wired into CI (CLAUDE.md; evidence file line 109).
- `chaos-crm.mjs` and `uat-full.mjs` contain no `ramp` reference, so ramp authoring is not in the chaos or full-UAT scope today. Extending them is a code change and a separate story.

Missing: any recorded run against a non-prod stack with ramp on. Needs item 1, and a decision on who runs it and on which data (G04 if real data).

## 5. Spreadsheet reconciliation

Ready:
- Requirement: reconcile TCV, ACV and exit ARR for a sample of real or synthetic deals against an independent spreadsheet, owner sets sample size (`docs/backlog/REQ-price-ramping.md:202`).
- Reference figures to seed it: AC-01 TCV 81,000, ACV 27,000, ARR 24,000, exit ARR 30,000; AC-02 TCV 135,600, ACV 45,200, exit ARR 66,960 (`REQ-price-ramping.md:130-131`).

Missing: the spreadsheet, the sample size, and the deal source. Real deals are a data decision (G04). Synthetic deals can start now without a gate, but the issue says "real deals before production".

## Acceptance evidence still outstanding for "done"

The issue is done when each item has recorded evidence and drg decides on production. Today: item 1 none; item 2 none; item 3 none; item 4 none; item 5 none. Prior evidence (2026-10-10 runs) covers local synthetic only and is the baseline, not a substitute.

Unverified by this lane: the 2026-10-15 owner sign-off; whether any non-prod environment is ready; the harness result on current main; the retained evidence files (they live in a Windows worktree outside this repo).

## Questions for drg

1. Which non-prod environment, and who applies the two property changes (G02, G03)? Proposed default: enable `acv-version=term-years` first, observe, then the ramp flag in pricing and quote together.
2. Enable pricing and quote flags together, or stage them? Proposed default: together, one window.
3. Real Entra tenant and test identities for seller and approver, and the secure channel for credentials (G05)?
4. With the flag off, what should a stored ramp quote do on read and on re-calculate? Proposed default: reads work, calculate returns 422 `RAMP_NOT_SUPPORTED`, matching AC-08 for requests; confirm.
5. Reconciliation: sample size, and synthetic only or real deals (G04)? Proposed default: start with synthetic deals including AC-01 and AC-02, real deals later.
6. May a separate small code PR add `tid` to the harness fixture, and should chaos/UAT scripts gain ramp coverage under this issue or a new one?
7. Is production enablement a later, separate decision (as the issue states)? Proposed default: yes.

## Gates

| Gate | Needed for | Held by |
|------|-----------|---------|
| G02 deploy | Items 1, 2, 3, 4 | drg |
| G03 flag enable | Items 1, 3, 4 | drg |
| G04 data | Item 5 with real deals | drg |
| G05 secrets | Item 2 | drg |

Decisions: _blank_

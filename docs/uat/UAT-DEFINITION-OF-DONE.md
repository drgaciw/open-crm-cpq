# UAT definition of done for Open CRM/CPQ

**GO requires every required case to pass, zero open critical or high defects, and dated business acceptance for the named build and scope.** A blocked required case keeps the decision open. A CRM-only sign-off covers only the CRM cases listed in that run.

Use this checklist for a feature or release. TypeSafe Jev 1.14 selected the eight policies below on 2026-12-16. The project examples and reporting instructions translate those choices into checks. This document records no test results.

## Acceptance checklist

- [ ] **1. Agree on scope.** Before execution, list the build SHA, environment, browser, roles, tester and business owner. Map each in-scope page, field, workflow and dependency to a case ID, expected result, priority and required or optional status. All P0 cases are required. Record exclusions and reasons up front. Keep the original case list when a dependency fails.
- [ ] **2. Verify readiness.** Use an isolated nonproduction target and synthetic records with a unique run ID. Check the UI origin, gateway, identity and representative service requests for each role. A required service outage or unexpected fallback blocks dependent cases. Preserve [project holds](../../AGENT.md). An expected denial can pass its own negative test while the positive workflow stays unverified.
- [ ] **3. Prove each business result.** Run deterministic Playwright checks through the gateway with the required services. After each save, reopen the record in a fresh session and compare an independent API read with the expected IDs, relationships, status and exact amounts. Use API assertions for API-only behavior. Keep mock results separate from live-service evidence.
- [ ] **4. Check failure paths.** For affected surfaces, test required fields and boundaries, cancel, unauthorized roles, keyboard navigation and focus, loading, true empty state, error and retry. Verify rejected actions leave business data unchanged and a retry produces one intended change. Investigate unexpected console errors and failed requests.
- [ ] **5. Resolve defects.** Link failures to reproduction steps, severity, impact, evidence and owner. Close critical and high defects and every required failure with a passing retest. Only optional, lower-risk exceptions may remain, with documented impact, workaround, owner, due date and explicit business approval.
- [ ] **6. Reproduce and clean up.** Repeat P0 journeys, fixed cases and affected regressions on the candidate build with a fresh seed and browser session. Retain both attempts. Investigate inconsistent results. Verify cleanup of run-owned data and restore test settings. For protected records such as accepted quotes, document retained IDs, isolation and the owner's approved disposal plan.
- [ ] **7. Report Jev separately.** If evaluating the browser agent, agree on tasks, attempt count and completion target before running. Report completed versus attempted, blocked prerequisites, confidence stops, provider failures and unauthorized actions. Require the agreed target and zero unauthorized actions for agent acceptance. Count confidence stops as incomplete. Record any confirmed application defect in the product results too.
- [ ] **8. Reconcile and sign.** Account for every planned ID once in the final tally. Retain redacted traces or screenshots, API observations, run reports and defect links. Record the tester's recommendation and the business owner's dated decision. Keep evidence free of credentials, session cookies and customer data.

## P0 examples for a full CRM/CPQ run

| Case | Test | Expected evidence |
| --- | --- | --- |
| CRM-01 | Create an organization, contact and linked Opportunity. Edit the Opportunity, then cancel a second edit. | List, detail and API agree on relationships and the saved amount. The canceled change is absent. |
| QUOTE-01 | Add a priced item and calculate a quote. With a fixed price of $25.00 and no adjustments, change quantity from 2 to 3. | Line and quote totals move from $50.00 to $75.00 after recalculation. Reload preserves $75.00. A separate control quote stays unchanged. |
| APPROVAL-01 | Submit a quote that requires review. Try an unauthorized decision, then approve as the assigned reviewer and retry. | Denial preserves pending status. Inbox, history and quote agree on one decision. Retry creates no duplicate. |
| WON-01 | Attempt to mark an otherwise eligible Opportunity WON before and after acceptance of its linked quote. | First attempt returns `OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE` and preserves the original stage. After acceptance, WON persists. If quote-service is unavailable, record the dependency blocker. |

These examples are starting points. Add cases for all other in-scope acceptance criteria, including paths outside the automated suites.

## How to judge a run

From `frontend/`, set `UAT_BASE_URL` to the verified test UI for the candidate build. Use a distinct report name per attempt. The [full runner](../../frontend/e2e/uat-full.mjs) supports this deterministic invocation.

```sh
npm run e2e:uat -- --no-jev --strict --name uat-candidate-01
```

Inspect `frontend/.ci-tmp/uat-full/uat-candidate-01.json` against the planned IDs. Strict mode counts known failures. The [reporter](../../frontend/e2e/lib/report.mjs) can still return exit code zero with blocked or inconclusive cases. Record missing checks as **NOT RUN**. Ignore informational rows when counting cases. Keep CI, mock, chaos and [live Jev](../../frontend/e2e/uat-jev-local.mjs) evidence labeled separately.

**Decide application acceptance using only application cases.** When all application gates pass and an optional Jev run stops for low confidence, record application **GO** and agent **INCOMPLETE**. If the agent exposes a product defect, reproduce it deterministically and apply the rules below.

| Application decision | Apply the first matching rule |
| --- | --- |
| **NO-GO** | Any required case has FAIL or EXPECTED_FAIL, any critical or high defect remains open, or the owner rejects acceptance. |
| **BLOCKED** | A required case is BLOCKED, INCONCLUSIVE, GAP, skipped, missing or lacks evidence. Also use this when any required checklist item, exception approval or signature is outstanding. |
| **GO** | All required cases pass with evidence, all applicable checklist items are complete, optional exceptions are accepted and the business owner signs for this build and scope. |

For example, 49 required passes and one required case blocked by a 503 yield **BLOCKED**, even if the process exits zero. A verified application error on an otherwise ready service is a failure. Record the failed step and mark dependent steps blocked.

## Copy into the run record

| Build / scope / date | Environment / browser / roles | Tester | Business owner |
| --- | --- | --- | --- |
| | | | |

| ID / priority / required? | Steps and fixture | Expected | Observed | Verdict | Redacted evidence / defect |
| --- | --- | --- | --- | --- | --- |
| | | | | | |

- Required passed ___ of ___ · failed ___ · incomplete ___
- Optional results and approved exceptions ___
- Open critical/high defects ___ · rerun evidence ___ · cleanup evidence ___
- Agent result and benchmark evidence, or out of scope ___
- Application decision ___ · reason or next action and owner ___
- Tester and date ___ · business owner decision and date ___

Reference the [UAT plan](COMPREHENSIVE-JEV-PLAYWRIGHT-UAT-PLAN.md) for journey ideas and the [remediation runbook](main-remediation-runbook.md) for dependencies and held cases. Confirm current scope against the candidate build.

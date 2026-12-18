# CRM and CPQ acceptance plan with test-driven fixes

The [definition of done](UAT-DEFINITION-OF-DONE.md) at `30eddd73` governs the decision. The [case ledger](uat-case-ledger.csv) proposes **41 required application cases** (26 P0 and 15 P1) and one separate optional Jev benchmark. All start **NOT RUN**. This plan covers released behavior on the application baseline `cf5b607f`. Reconcile the inventory with the actual candidate before starting.

## Prepare the run

1. Copy the ledger into a private evidence directory per candidate. Record the SHA for each deployed service and UI, configuration, run ID, browser version, dates, tester, business owner, roles and tenant aliases. Name the acceptance scope and any approved exclusions before execution. Use the [remediation runbook](main-remediation-runbook.md) to cross-reference older cases by behavior.
2. Expand each row into individually identified checks for applicable routes, dialogs, fields, actors and variants. For example, split APPROVAL-01 into submission, denial, authorized decision and retry. Map each child to an existing assertion or a new automated or scripted manual check. Freeze the child IDs. A parent passes only when every required child passes. Preserve old IDs for changed tests. Count parents and children separately.
3. Compare [app routes](../../frontend/apps/crm/src/app/app.routes.ts), child routes, page controls and service contracts with this inventory. For each field record required, default, boundary, invalid, normalized, cleared and persisted values as applicable. For each list check populated, empty, loading, error, retry, search, sort, paging, detail and Back. For forms check keyboard submission, cancel and duplicate clicks. Attach reasons for inapplicable variants.
4. Provision a run-owned worktree, isolated database, Redis, broker and test storage. Use Java 25, the locked frontend dependencies and Playwright Chromium. Check available RAM and port ownership before startup. Use a dedicated UI origin and gateway. Leave the shared UI on port 4200, the committed proxy and other workers' processes untouched. Start Pricing before Price Book. Verify migrations, event delivery, document jobs and test-only delivery sinks before dependent journeys.
5. Prepare synthetic seller, distinct assigned approver, pricing and catalog editors, CAM reader, restricted user, operator and another tenant. Verify actual grants and distinct gateway sessions. Keep session files and keys outside the repository. Use unique run-prefixed records, fixed business dates, independent expected prices and an unchanged control record. Disable external delivery through the test environment. Use no customer records or production writes.
6. Verify ENV-01 and ENV-02 before broad mutations. Confirm populated gateway responses and a real scoped write. A preflight result of `up` can include a validation 4xx. Run valid business requests too. An unavailable dependency blocks only its dependent checks. Continue independent work.

## Run in waves

| Wave | Required cases | What must be demonstrated |
| --- | ---: | --- |
| 0 · Readiness | 2 | Candidate identity, real services, roles, fixture isolation and verified cleanup |
| 1 · CRM | 12 | Navigation and accessibility, dashboard reconciliation, linked record CRUD, lead conversion, Opportunities and Kanban, activities and CRM wizard |
| 2 · Commercial setup | 9 | Catalog and versions, bundles, configuration, price books, customer eligibility, rule activation, single and bulk pricing |
| 3 · Quote to outcome | 10 | Draft, edit, clone, wizard resume, pricing, approvals, pending delete, lifecycle, WON, documents and ramp policy |
| 4 · Access and holds | 4 | Populated read-only Contracts and Assets, denied actions, cross-tenant isolation and saga observability |
| 5 · Recovery and UX | 3 | Real configuration outage, browser fault injection and responsive keyboard access |
| 6 · Final cleanup | 1 | All created records accounted for and run-owned settings restored |

Run one continuous journey in addition to isolated checks. Convert a lead, link its Opportunity to the correct organization and contact, configure an item, select the eligible price, calculate, submit, approve, send to a sink and accept. Trace the same identifiers through the quote, event and CRM read-back. Verify the unrelated control is unchanged. Preserve the DoD's exact USD 50.00 to USD 75.00 calculation separately with no adjustments. A seeded downstream record cannot prove the upstream handoff.

### Commands and evidence

From `frontend/` in PowerShell, set `UAT_BASE_URL` to the verified run-owned loopback UI. Set the isolation flag only after verifying the entire backend and data stores belong to the run. Use a unique name per attempt and archive the reports and shared evidence folder before the next attempt.

```powershell
if (-not $env:UAT_BASE_URL -or -not ([uri]$env:UAT_BASE_URL).IsLoopback) { throw 'Set an isolated loopback UI origin first' }
$env:UAT_ISOLATED_FIXTURES = '1'
$attempt = 'uat-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
npm run e2e:test
npm run e2e:smoke
npm run e2e:uat -- --no-jev --strict --name $attempt
```

Record each exit status independently. Archive `frontend/.ci-tmp/uat-full/<attempt>.json` and its evidence before rerunning. The [full runner](../../frontend/e2e/uat-full.mjs) discovers 11 deterministic suites and skips four Jev suites with this invocation. Reconcile raw check IDs, manually executed steps and any missing assertions against the frozen ledger. An exit code of zero can coexist with blocked checks. Retain all attempts and redact credentials, session data and personal data before sharing.

| Coverage to supplement | Execution and evidence |
| --- | --- |
| CRM, navigation and layout | Run `node e2e/uat-cdk-ux.mjs` and `node --test e2e/uat-mobile-detail.mjs`. Check desktop and 390 × 844, zoom, focus, keyboard and dialog recovery. Add live CRM wizard, activities, dashboard totals and saga checks. |
| Bundles, pricing customers and rule sets | Inspect existing page specs and standalone tests first. Add missing live journeys with fixed expected amounts and an unaffected customer. Test invalid rule activation and changes to effective dates. |
| Simulator | Capture calls for Simulate, explicit Execute and Bulk independently. Check the candidate's distinct action handlers, audit contract, duplicate suppression and stale results. Keep `uat-simulator-acceptance.mjs --mock`, `uat-simulator-bulk-mock.mjs` and `uat-rule-library.mjs` as mock evidence only. Use a separate static listener for single-simulator mock tests. |
| Wizard, approvals and WON | Run `node e2e/uat-cpq-wizard.mjs --mode=live --base-url=$env:UAT_BASE_URL` and `node e2e/uat-pending-delete.mjs` with [distinct authenticated sessions](../../frontend/e2e/uat/pending-delete.md). Trace quote acceptance to CRM via the real consumer. The Jev Opportunity suite ends at Negotiation. |
| CAM and rollout controls | Check [signed CAM reads](../../frontend/e2e/uat-signed-cam.mjs) with independently seeded fixtures. Include the four Docker integration tests named in the remediation runbook. Verify default ramp behavior. If the release includes enabled ramp, require the authorized fixture and `uat-ramp-extend-term.mjs`. A missing prerequisite blocks that positive claim. |
| Recovery | Run `npm run e2e:chaos` separately. For RECOVERY-01 prepare a valid draft, stop only the run-owned configuration instance and rerun the outage check with fresh preflight. Verify refusal and persisted DRAFT, restore in a finally block and retry the same ID exactly once. Preserve both the healthy and outage reports. Recheck service readiness before continuing. |

Respect [current holds](../../AGENT.md). Keep Jev runtime flags off, approvals dual-read unchanged and CAM writes, amendment rollout, publication and external delivery subject to their existing gates. Record held positives separately with owners and prerequisites. Preserve denial checks. A visible route or a successful mock cannot establish an enabled end-to-end flow.

## TDD loop for each finding

1. **Reproduce and classify.** Record the case, seed, actor, exact steps, expected versus observed result, failing request, sanitized trace and independent read-back. Verify against the current requirement. Classify product defect, missing implementation, missing test, harness defect, unavailable dependency, held behavior or false positive. Leave false positives untouched.
2. **Red.** Run GitNexus upstream impact before editing each existing symbol. Report callers, processes and risk, warn on high or critical findings and investigate unknown results. Add the smallest test that reproduces the business failure and observe it fail for the intended reason. Use Angular TestBed and Vitest for UI, Node tests for runner logic, JUnit for domain behavior, and Docker integration tests for persistence, transactions or event delivery. Retain the failing output.
3. **Green.** Make the smallest change that satisfies the agreed requirement. For a coverage gap, add the missing assertion and demonstrate it detects a controlled bad outcome. If current behavior already passes, keep the test and leave product code alone. For a harness issue, test the harness itself. Never weaken the assertion, broaden error tolerances or enable held features to make a run green.
4. **Refactor and retest.** Re-run the exact test, affected project or module, adjacent negative cases and the original browser scenario with fresh data. Record failing and passing evidence and the fixing SHA. Assign independent work by file ownership in separate worktrees. Run GitNexus change analysis before each commit. Integrate fixes into one candidate before sign-off.

For example, if a second approval creates a duplicate history entry, first reproduce with two authenticated decisions against one pending request. Write a failing transaction test proving more than one effective decision. After the fix, require one terminal decision, consistent history and inbox state, and unchanged results on replay. This example is hypothetical.

## Final decision

- Run `bash scripts/ci/run-core.sh frontend`, `bash scripts/ci/run-core.sh backend-unit` and `bash scripts/ci/run-core.sh backend-integration` from the repository root. Verify the all-project build, lint, typecheck and tests, backend modules and actual Docker test counts. Record missing Docker coverage. The dedicated `frontend-uat` stage covers CDK UX. Capture full UAT, smoke and chaos separately.
- On the integrated candidate, run all required checks and repeat P0, fixed cases and affected regressions with fresh fixtures and sessions. Keep both attempts. Reconcile duplicates, raw GAP and EXPECTED_FAIL rows, omissions and contradictions by ID. Confirm every write with fresh UI and API evidence. Keep blocked dependencies visible. Clean only run-owned data and record retained IDs and approved disposal. Avoid the broad `--sweep` option.
- For optional Jev evaluation, agree on the benchmark and cost before use. For a proposed pilot, run five attempts each of `jev-lead-lifecycle`, `jev-deal-won` and `jev-injection`. Require all 15 tasks to meet their individual assertions and zero unauthorized actions. Record confidence stops as incomplete, outages separately and page sanity as INFO. Report `uat-jev-local.mjs` separately. Reproduce suspected product defects deterministically.
- Apply the DoD in order. **NO-GO** for a required failure including EXPECTED_FAIL, open critical or high defect, or owner rejection. **BLOCKED** for missing required proof, unresolved prerequisites or missing acceptance. **GO** only when every required case passes, checklist obligations are met, optional exceptions are accepted and the named owner signs the specific candidate. Record application and agent verdicts separately using the DoD template.

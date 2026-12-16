# CRM and CPQ UAT results for 16 December 2026

**Application decision — BLOCKED.** Ten of 41 required cases passed. No required case has a confirmed unresolved failure in the exercised paths. The other 31 lack sufficient evidence. The [definition of done](UAT-DEFINITION-OF-DONE.md) requires every required case to pass, all checklist obligations to be met and a dated business owner decision for the candidate.

| Required | Passed | Blocked | Coverage gap | Not run | Failed | Total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| P0 | 7 | 7 | 10 | 2 | 0 | 26 |
| P1 | 3 | 0 | 10 | 2 | 0 | 15 |
| All | 10 | 7 | 20 | 4 | 0 | 41 |

The [completed case ledger](uat-results-2026-12-16.csv) preserves all [planned cases](uat-case-ledger.csv). GAP means partial evidence. BLOCKED means a prerequisite prevented a required check. The original template is unchanged. These are functional results in a local development environment. Distinct production-like role evidence remains a separate gate.

**Agent decision — NOT RUN.** No optional live Jev benchmark, external evaluation or runtime enablement. No approved exceptions. Business owner, acceptance date and signature remain outstanding.

## Run record

- Codex ran `dod-1612` on 16 December 2026, America/Chicago, from `docs/uat-definition-of-done` at `30eddd73` plus local changes. Application baseline was `cf5b607f`. This was a development verification run across revisions. A complete rerun against one immutable candidate is outstanding.
- Playwright used Chromium on Windows, including 159.0.8154.6 for the final journey. A local Angular build on 14171 proxied to the isolated gateway on 18080. Java 25 services ran on 18080–18089 against disposable PostgreSQL and Redis. Synthetic records used a development identity. Named seller, approver, CAM reader, operator and second-tenant sessions were unavailable.
- Initial backend jars were copied from a clean sibling checkout at the baseline revision. Their exact build provenance is unverified. The corrected quote service was packaged here and retested. Its SHA-256 was `DE4D4E56FB800367187B39D0E64AC81FE9ADAF34B0DBCF02B3A426F8A1FEC300`. Kafka was unavailable. The observed Opportunity status change used the development stack with Redis. No broker-level exactly-once guarantee or external delivery is inferred.
- Local raw evidence is under `frontend/.ci-tmp/uat-full/<attempt>.json` and `frontend/.ci-tmp/dod-run/<name>.log` with separate JSON outage records and a deployed jar hash manifest. The ledger uses attempt names, check IDs and log stems. Raw traces and session material stay out of version control.

## Findings and retests

### Approval submission bypassed configuration validation

**High impact, fixed and verified locally.** With the isolated configuration engine stopped, the approval endpoint accepted priced draft 15 with HTTP 201 and advanced it to pending approval. The review endpoint already checked configuration. Four Java regression tests failed on the ordinary and matrix approval paths for unavailable or invalid configuration. Both paths now use the same validation as quote review before new submissions. All 41 focused tests passed.

On corrected quote 36 the user saw a retryable configuration error with HTTP 502. An independent read showed DRAFT, and Submit remained enabled. After restoring the engine one retry returned 201 and PENDING_APPROVAL. A read of the routing database found one pending request. The submitting session showed zero matching inbox entries. Approver visibility remains blocked pending the right identity. See `outage.json`, `outage-fixed.json`, `backend-red-confirm` and `backend-green`.

The initial automated outage check incorrectly accepted HTTP 409 STALE_PRICE. The test now calculates first and requires 502, the configuration error code, actionable banner and snackbar. A negative test reproduced the false pass. `dod-outage-verified` passed during a second real outage. Disregard the original `dod-outage` pass.

### Commercial setup, pricing and CRM handoff

- `dod-commercial2` passed 60 checks across pricing customers, product bundles and rule sets. Live metadata and item edits closed H-CPQ-P-010 and H-CPQ-P-011. Invalid item changes remain unverified.
- `dod-quote-retest` passed 38 checks, including recalculation from USD 50 to USD 75 with a USD 50 control, status transitions, rejection recovery, expiration and guarded WON. An isolated browser context reopened both priced records.
- The new `lead-to-won` suite verified conversion, refused replay, a single linked search result, organization and primary contact, refusal before acceptance and unchanged control. The review API produced a USD 50 accepted quote. The linked Opportunity reached WON in the API, detail view and one board card. `dod-handoff` linked lead 27, Opportunity 59 and quote 57, with control 58. `dod-handoff-repeat` linked 28, 61 and 58, with control 60. This uses one development identity and a simple priced item. Separate authorization, complex option selection and delivery verification remain open.

## Test evidence

| Check | Observed outcome |
| --- | --- |
| Strict deterministic baseline | 598 PASS, 14 BLOCKED, 3 GAP, 1 FAIL and 17 INFO. Assets navigation passed in `dod-assets` after opening the More menu. Renewal from assets remains untested. Focused retests do not replace the baseline. |
| Smoke and fault injection | 25/25 with eligible draft 59. One unseeded run skipped the advisory panel. Chaos passed 43/43 including offline retry with one persisted record. |
| Other browser coverage | CDK 10/10, mobile 5/5. CPQ wizard readiness and rendering 2/2. Rule library and simulation mock checks are supplementary. |
| Frontend | All-project Nx build, lint, typecheck and tests passed. Tests covered 21 projects. Final Node run passed 224/224. |
| Backend | Maven unit profile verify succeeded across 19 reactor entries. Summed reports show 7,928 tests including two skipped in PriceBookInternalResolutionServiceTest. Docker integration tests were not run. The Windows Docker endpoint was unavailable, and the WSL Docker environment lacked Java. |

The normal PR checks do not establish this browser coverage. The full CI matrix includes CDK. Smoke, full UAT, chaos and optional live Jev require separate evidence.

## Cleanup and next run

Protected records such as accepted quotes remained after normal API teardown. The run-owned UI, gateway and services stopped. Both disposable containers and the PostgreSQL data volume were removed. No listener remained on 14171, 18080–18089, 25432 or 26379. No shared sweep was used. See `cleanup.log`.

1. Provision two authenticated approval sessions, a restricted identity, a second tenant, signed CAM fixtures and an operator workflow. Exercise pending deletion, concurrent decisions, authorization and populated read paths without changing rollout holds.
2. Run the Docker integration stage with Java 25 and Docker reachable in the same environment. Confirm the four remediation tests, persistence and event behavior. Nine null-start unit checks passed separately.
3. Complete the missing CRM, commercial, wizard, document, recovery and accessibility checks in the ledger. Verify the delivery sink and the complete configured-item journey. Run the entire matrix on one identified build, repeat P0 and fixed cases, and collect dated business acceptance.

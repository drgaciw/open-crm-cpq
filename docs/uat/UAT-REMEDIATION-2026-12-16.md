# UAT blocker retest on 16 December 2026

**Application decision — NO-GO.** Four of the seven previously blocked P0 cases passed, two remain blocked and CAM-01 failed its written acceptance criterion. The [DoD](UAT-DEFINITION-OF-DONE.md) requires a passing retest for every required failure. Business acceptance is outstanding.

The [updated ledger](uat-remediation-2026-12-16.csv) retains the [original results](UAT-RESULTS-2026-12-16.md) for cases outside this retest. Counts combine evidence from two development runs. They do not represent a full run on a single release build.

| Required | Pass | Fail | Blocked | Gap | Not run | Total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| P0 | 11 | 1 | 2 | 10 | 2 | 26 |
| P1 | 3 | 0 | 0 | 10 | 2 | 15 |
| All | 14 | 1 | 2 | 20 | 4 | 41 |

**Agent decision — NOT RUN.** Optional live Jev evaluation remains separate. No runtime flags, dual-read setting or rollout holds changed. No exceptions were granted.

## What changed

Codex ran `uat-0b6d7e4e` on Windows with Playwright Chromium 159, the development Angular build, Java 25 and disposable PostgreSQL and Redis. The worktree was based on `0b6d7e4e` with local fixes. The UI on 14181 used the gateway on 18100. A temporary loopback OpenID Connect issuer supplied synthetic users through the gateway's login flow. The browser checks used independent sessions and the APIs validated signed tokens. Production Entra login and external delivery remain unverified.

- **APPROVAL-01 passed.** The seller could not create catalog fixtures. A separate admin now prepares them. Calculation precedes submission so the current version is sent. A subsequent 502 exposed that configuration evaluation used a service identity unable to see tenant products. The new user evaluation client relays authenticated user context directly to the configuration engine. Machine calls retain the internal route. A refused user call never retries as a service. DealDesk received 403, the server-selected CFO approved, replay returned 409 and history retained one grant.
- **APPROVAL-02 passed.** Cancelling preserved pending status. Rejecting with a reason restored an editable draft. Competing CFO decisions initially produced one decision but intermittently returned 500 to the loser. Both controller regression cases reproduced the error. Approval routing now returns 409 with `APPROVAL_CONFLICT` for optimistic locking failures. Three fresh races on quotes 14, 17 and 20 each produced one success and one conflict. Each history had one event matching the winner, the quote was approved and the request left the inbox. Two races exercised the new handler. A separate matrix test now gives the previous route an explicit historical timestamp so the replacement follows the rejection even on coarse clocks. The rejection rule is unchanged.
- **APPROVAL-03 passed.** The seller's confirmed browser delete received 409 with `QUOTE_APPROVAL_PENDING`. Quote 21 and request 19 were unchanged. A different CFO opened the linked quote from the pending inbox. See the [runner instructions](../../frontend/e2e/uat/pending-delete.md).
- **HOLD-01 passed for the named holds.** Direct amendment navigation exposed an enabled Start action after a failed lookup. An Angular regression reproduced it. Loading or failed lookups now block the control and handler. The seller, reader and second tenant all saw the disabled action after failure and retry. The contract lacked a linked header and offered no amendment navigation. Docker tests verified document application, null-start replay, asset write holds and history replay. No held operation was enabled.

## Remaining decisions and prerequisites

**CAM-01 failed as written (P0).** Open `/assets` and `/contracts/1` as the signed reader with an active linked subscription. The reader saw two assets, one active as of the test date, the expected history, renewal and churn. The seller received 403 with a role message. A missing detail returned 404. The second tenant saw empty lists and 404 for the known detail. The criterion also requires all mutation controls disabled. Suspend and Terminate were enabled. No subscription change was attempted.

The [asset list](../../frontend/libs/cpq/contracts/src/lib/asset-list/asset-list.component.ts) and [contract detail](../../frontend/libs/cpq/contracts/src/lib/contract-detail/contract-detail.component.ts) explicitly implement subscription actions under DRG-904. The per-asset hold under DRG-903 is separate. The business owner must resolve whether this reader may act on subscriptions. Preserve the failure until the approved scope and implementation agree and the reader and seller are retested. The owner and due date remain unassigned.

- **ENV-01** still needs a named release candidate, operator session and remaining dependencies including document generation and delivery. The isolated stack covered nine Java services.
- **ACCESS-01** verified cross-tenant 404 responses for quote, approval, history and CAM details, plus restricted approval denial and unchanged pending state. CRM ownership needs a supported tenant fixture under [ADR-036](../adr/ADR-036-account-tenant-ownership.md). No new authorization policy was assumed.
- Complete the other 20 partial cases and four unrun required cases, repeat all P0 and corrected scenarios on one immutable build, then obtain dated business sign-off. No release owner or tester acceptance was supplied.

## Verification and disposal

The final targeted runs passed 1,185 quote and 371 approval Java unit tests, 37 CAM and 31 quote/approval Docker integration tests, 226 Node tests and 84 Angular contracts tests. Contracts lint, typecheck and the CRM development build passed. These runs cover selected modules and scenarios. Full CI, all integration classes and the remaining browser and chaos matrix are outstanding.

Ignored local evidence lives in `frontend/.ci-tmp/dod-remediation/`. The ledger identifies attempts. Additional logs include `tenant-red`, `quote-unit-green`, `race-red`, `race-green` (matrix timing failure), `approval-unit-final`, `approval-final`, `cam-docker`, `node-final` and `contracts-lint`. The signed CAM runner passed four checks directly and through the gateway after a Windows path correction. The final service manifest is `final-hashes.csv`.

| Rebuilt service | Deployed SHA-256 |
| --- | --- |
| quote-service | `A6A5CA4474F403CDFE625E4532300403F3EAA8E18F1F4BDB0B083E26200DC025` |
| approval-routing | `06E6FB173649FFDF6FB82BD760FE4E58D1082D697D3DCA96BA65562F18F248E7` |

The run-owned UI, issuer and nine services were stopped. The two disposable databases, volumes, private signing material and session files were removed. No shared environment or application data was swept.

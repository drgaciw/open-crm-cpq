# DRG-506 / DRG-507 — Saga compensation harness (SAGA-02) and saga observability (SAGA-03) — Decision brief

**Status:** Accepted
**Stories:** DRG-506 ([SAGA-02] compensation test harness), DRG-507 ([SAGA-03] saga observability dashboard).
**Parent:** DRG-289 (EPIC SAGA). **Sibling:** DRG-505 ([SAGA-01], see
[its brief](drg-505-saga-01-q2r-process-manager-decision-brief.md)). Related: DRG-464 ([BC-08-01]).
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `35352cdd`. No code changes in this brief.

> **Decisions:** §9 defaults all accepted. SAGA-01a is not filed; the reopened DRG-505 is the build story, behind scaffold DRG-994. Linear DRG-505 comment f1bbe3e6.

> Filed by a Claude Code session at drg's request. Status changed to **Accepted** under drg's delegation; see the
> owner decision above. drg can override.

---

## 1. Why both stories are blocked

Both stories test or observe a saga engine that does not exist. Verified on `main` at `35352cdd`:

- No `order-service` module and no `orders` schema. No `saga_instance` or `saga_step_log` anywhere in the code (text
  search over the tree; they appear only in ADR-025).
- [ADR-025](../adr/ADR-025-saga-process-manager.md) D-02 places the Quote-to-Revenue saga in an `order-service` with its
  own tables. ADRs 024 to 027 each state that they authorize no code. Creating that service is a G02 call (deploy and
  compose wiring), and turning any saga on is G03 (the flag defaults to false).
- Linear shows DRG-505 and DRG-464 as Done, but only the **Proposed** decision briefs merged
  ([DRG-505](drg-505-saga-01-q2r-process-manager-decision-brief.md), [DRG-464](drg-464-submit-order-decision-brief.md)).
  The owner decision slot in the DRG-505 brief is blank. The engine that DRG-506 and DRG-507 depend on is not built.
- The Kafka holds (agent Kafka #241, S2B-9) and the ADR-025 D-07 rule ("no saga runs in an environment until the outbox
  relay runs there and its backlog is triaged") also apply to anything that exercises command topics end to end.

There is nothing to fault-inject (DRG-506) and no state to alert on or resume (DRG-507). Writing either against an
imagined engine would invent the engine's schema and state model, which is DRG-505's decision.

## 2. Dependencies, in order

1. **Owner acceptance of the DRG-505 and DRG-464 briefs** (option A′ or B for DRG-505; DRG-464 relation). Blank today.
2. **Order-service placement under ADR-025 D-02**, and authorization to create the module and `orders` schema. This is
   drg's G02 (deploy wiring) call; the saga flag default (false) is G03.
3. **DRG-994** ("[BC-08-00] order-service scaffold: empty module and orders schema baseline", Backlog): empty
   `order-service`, baseline migration, compose and CI wiring; the new deploy unit, G02. Needed under option A′.
4. **DRG-505 (reopened as the SAGA-01 build story)**: the build work that DRG-505 only shipped as a brief (section 6). State machine, `saga_instance`, `saga_step_log`, step classes,
   deadline sweeper.
5. **DRG-464, then DRG-465**: order-domain stories that sit behind the engine. DRG-465's AC3 (the unmapped-product
   hold) is owned by DRG-464 under ADR-024:78, so DRG-464 goes first. This track is parallel to DRG-506 and DRG-507
   and is not ordered against them.
6. **DRG-506** (harness), then **DRG-507** (observability), because the harness proves the step and park states that
   the observability story displays and acts on.

Order: DRG-994, then DRG-505 (reopened as the SAGA-01 build story), then two tracks that are not ordered against each other: DRG-464 then DRG-465, and DRG-506 then DRG-507.

ADR-025 O-1 and O-2 (retention; whether `saga_step_log` is the BC-20 audit trail) are G07 questions that gate DRG-507.

## 3. Per-AC verdict

| Issue | AC (Linear text) | Verdict on `main` | Notes |
| --- | --- | --- | --- |
| DRG-506 | AC1: "Failing each step in CI triggers the expected compensations" | **Not met, blocked** | No steps, no engine. Also needs rewording (section 4): not every step compensates. |
| DRG-506 | AC2: "No orphaned contracts, subscriptions or schedules remain" | **Not met, blocked and superseded** | ADR-027 D-07 redefines it. Its fitness functions (`ADR-027:91-95`) are unmet: no step-class test, no fault-injection test, no audit-record test. |
| DRG-507 | AC1: "Stuck sagas alert after configurable time" | **Not met, blocked** | Needs saga state, a deadline and a sweeper per the ADR-025 model. No such code. Alert rules are infrastructure (section 7). |
| DRG-507 | AC2: "Manual resume/compensate actions are audited in BC-20" | **Not met, blocked, open ADR question** | A reusable audit lib exists (`backend/libs/audit`, `AuditTrailService`), but ADR-025 O-2 is open: is `saga_step_log` the BC-20 audit trail, or does it feed it. BC-20 has no code of its own. No manual actions exist to audit. |

All four ACs are unmet, and none can be built honestly before the dependencies in section 2.

## 4. Conflict between the Linear ACs and ADR-027 D-07

ADR-027 D-07 (`docs/adr/ADR-027-compensation-and-point-of-no-return.md:70-76`) already says SAGA-02's "no orphaned
contracts, subscriptions or schedules remain", and the matching exit criteria on DRG-289 and DRG-290, are replaced.
Reason: some steps are irreversible (an emailed licence key, a shipped item, a real ERP posting), so
"all-or-nothing" cannot hold. The Linear ACs still carry the old wording. A lane that builds to the Linear text would
either fail on irreversible steps or hide them behind compensations that cannot work.

Proposed rewording (for drg to adopt or change; this brief does not edit Linear):

**DRG-506**
- AC1: Every compensatable step is proven, by fault injection in CI, to be undone (in reverse order, idempotently)
  when a later step fails before the pivot.
- AC2: Every pivot and retriable step is proven to park the saga in `NEEDS_ATTENTION` with no automatic rollback.
- AC3: No saga ends in a state that is neither completed, compensated nor parked (orphan assertion over contract,
  subscription and schedule records, scoped to the tenant under test).
- AC4: A saga-definition test fails on any step without a class, and on a compensatable step without a compensation
  command (ADR-027 fitness function).

**DRG-507**
- AC1: A saga that is parked, or past its deadline without progress, raises an alert after a configurable age. The
  default age is an owner question (section 9).
- AC2: A manual resume or compensate action on a parked saga requires an authorized role, records actor and reason, and
  writes an audit record. A test fails if such an action writes no audit record with an actor (ADR-027 fitness
  function). Whether the record lives in `saga_step_log`, the `libs/audit` trail, or both follows ADR-025 O-2.
- AC3 (from ADR-027 D-04): a parked saga is visible in an in-flight view, and one older than the configured age alerts.

ADR-027 D-06 also applies: an `ON_HOLD` order is not a failure. It does not consume retries, move deadlines or
compensate, so neither the harness nor the alert may treat holds as stuck.

## 5. What each story needs from the DRG-505 build

| Needed by | Artifact |
| --- | --- |
| DRG-506 | Step definitions with a class (compensatable, pivot, retriable), compensation commands, a fault seam per step, idempotent step handlers |
| DRG-506 | Saga states including compensating, compensated, `NEEDS_ATTENTION`, completed |
| DRG-507 | A deadline on the saga instance, a sweeper, a step log with actor and reason for manual actions |
| DRG-507 | Decisions on ADR-025 O-2 and O-1 (retention) |

## 6. DRG-505 (reopened as the SAGA-01 build story)

DRG-505 shipped only as a decision brief, so it is reopened as the SAGA-01 build story rather than a new story being
filed. Its status is drg's to change. Scope sketch for the owner to accept or edit:

- Module `order-service` (from DRG-994) with the `orders` schema and a Flyway migration for `saga_instance`
  (id, type, correlation id, state, current step, attempt, version, deadline, timestamps) and `saga_step_log`
  (step, command id, attempt, outcome, error, actor, reason), as ADR-025 describes them.
- Step model with ADR-027 classes; compensation as commands with replies (ADR-025, ADR-026); idempotent handlers.
- Deadline sweeper; park on pivot failure; hold handling per ADR-027 D-06.
- Fitness tests from ADR-025 and ADR-027, including "no saga tables outside the `orders` schema".
- Flag default `false` (G03). No command topics until the ADR-026 `COMMAND` registry kind is decided (DRG-505 brief,
  question 3).

## 7. DRG-507 once unblocked: code versus infrastructure

**Code (in a code PR, behind the flag):**
- Micrometer gauges and counters for saga state counts, parked count, oldest parked age, compensations started and
  failed. Reuse the existing pattern: `OutboxMetrics` and `DeadLetterMetrics` in `backend/libs/common` (both
  `MeterBinder`s with auto-configuration), and the actuator-based management chain in `backend/libs/security`. Whether
  a Prometheus registry endpoint is exposed per service is to be verified in the implementation PR.
- The stuck-saga sweeper and a tenant-scoped read API for in-flight, stuck and compensating sagas.
- Manual resume and compensate endpoints: role gated, audited through `AuditTrailService` or the step log (per O-2),
  with cross-tenant and refused-caller negative tests.
- Optionally a read-only operations screen; its scope is a separate owner call.

**Infrastructure (proposed only; no lane changes these):**
- Grafana dashboards, Prometheus alert rules and routing, the on-call target, metric retention.
- Any compose, Jenkins or deploy change (G02).

## 8. Test plan sketch for DRG-506 (when unblocked)

1. **Fault injector per step.** A test seam that fails step N (error, timeout, and "reply never arrives") for each step
   of a saga definition. One parameterised test per step, generated from the definition so a new step gets coverage
   automatically.
2. **Reverse-order compensation.** After failure at step N before the pivot, compensations run for steps N-1 down to 1,
   in that order, each once. Assert via the step log.
3. **Idempotent no-op if the step never applied.** Compensating a step that never applied (or compensating twice) is a
   no-op and does not error.
4. **Timeout compensation.** A step that exceeds its deadline triggers compensation (compensatable) or parking (pivot
   or retriable) through the sweeper, using a controllable clock.
5. **Pivot parking.** Failure at or after the pivot parks the saga in `NEEDS_ATTENTION` and runs no automatic rollback.
   A compensation that cannot complete also parks (ADR-027 D-04, D-05).
6. **Orphan assertions.** After each scenario, queries over contract, subscription and schedule records find none that
   is neither final, compensated, nor linked to a parked saga.
7. **Tenant negative test.** Saga and orphan queries are tenant scoped: a saga for tenant A is invisible to, and
   unaffected by, a fault injected for tenant B.
8. **Definition test.** Fails on a step with no class, or a compensatable step with no compensation.

Docker-dependent pieces run as `*IntegrationTest` classes under Testcontainers in the existing integration job.

## 9. Open questions for drg, with recommended defaults

| # | Question | Recommended default |
| --- | --- | --- |
| 1 | DRG-505 brief: option A′ (DRG-994 scaffold first), B, C or D? | A′ |
| 2 | Authorize creating `order-service` and the `orders` schema (G02)? | Yes, via DRG-994; saga flag default false (G03) |
| 3 | Reopen DRG-505 as the SAGA-01 build story (section 6)? | Yes; drg changes the status, not a lane |
| 4 | Adopt the reworded ACs in section 4 for DRG-506 and DRG-507? | Yes |
| 5 | ADR-025 O-2: is `saga_step_log` the BC-20 audit trail, or does it feed it? | The step log is the saga-local record and manual actions also write through `AuditTrailService`, in one transaction |
| 6 | ADR-025 O-1: retention of completed sagas and step logs | Keep forever for the skeleton |
| 7 | ADR-027 O-1: exception queue owner, alert age, and whether a dedicated operations role replaces `Admin` for manual actions | Existing `Admin` role (no new role); alert at 24 hours parked; owner names the queue owner |
| 8 | Is an operations screen part of DRG-507, or only metrics and API? | Metrics and API first; the screen is a separate story |
| 9 | Who owns dashboards and alert rules? | The infrastructure owner; proposed in a runbook, not built by a lane |

## 10. What this brief does not do

No code, schema, migration, topic, registry entry, flag, deploy, dashboard, alert rule or Linear status change. It does
not reopen DRG-505. drg decides and changes status.

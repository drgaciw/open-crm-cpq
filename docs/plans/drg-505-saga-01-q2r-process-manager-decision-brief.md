# DRG-505 — Quote-to-Revenue process manager skeleton (SAGA-01) — Decision brief

**Status:** Accepted
**Story:** DRG-505 ([SAGA-01]). **Parent:** DRG-289 (EPIC SAGA). **Siblings:** DRG-506 (SAGA-02), DRG-507 (SAGA-03).
**Needs first:** an `order-service` with an `orders` schema (ADR-025 D-02, `ADR-025-saga-process-manager.md:47`). No
Linear story creates them today. **Unblocks:** DRG-464 ([BC-08-01]), which is "SubmitOrder(contract) via the Q2R saga"
and so needs this saga. Linear links the two only as `relatedTo`.
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `976662c3`. No code changes in this brief.

> **Decisions:**
> - Q1: option A′. Scaffold story DRG-994, then DRG-505, then DRG-464.
> - Q2: `order-service` and `orders` are authorized through DRG-994. drg applies the G02/G06 wiring.
> - Q3: the COMMAND kind waits for SubmitOrder.
> - Q4: completed sagas and step logs are kept forever for the skeleton.
>
> Saga flag default false; enabling it (G03) is drg's. Linear DRG-505 comment f1bbe3e6.

---

## 1. Why this is a brief, not code

The saga design is accepted: [ADR-025](../adr/ADR-025-saga-process-manager.md) (mechanism),
[ADR-026](../adr/ADR-026-command-messages.md) (commands), [ADR-027](../adr/ADR-027-compensation-and-point-of-no-return.md)
(compensation) and [ADR-024](../adr/ADR-024-order-orchestration-context.md) (order context), all Accepted 2026-10-17.
But each of them says, in its header, that it **does not authorize** code:

- ADR-024: "Does not authorize: any code, schema, service, topic or gateway route. Each needs its own PR after this ADR is accepted."
- ADR-025: "Does not authorize: any code, schema, dependency or topic." The ADR index repeats: "authorizes no code, migration, flag or deploy".
- ADR-026: "Does not authorize: any code, topic or registry entry."

And SAGA-01 cannot be built where ADR-025 places it, because that place does not exist yet:

| Prerequisite in the ADRs | State on `main` at `976662c3` |
| --- | --- |
| ADR-025 D-02: the Quote-to-Revenue saga "run[s] in order-service, in separate tables". | No `order-service` module: `backend/services/` holds ai-service, approval-routing, authorization-service, configuration-engine, contract-asset-management, crm-service, document-generation, gateway-service, pricebook-service, pricing-service, product-service, quote-service. |
| ADR-025 fitness function: "A test fails if `saga_instance` or `saga_step_log` appears outside the `orders` schema." ADR-024 amends ADR-008 by adding that schema. | No `orders` schema or migration. No `saga_instance` / `saga_step_log` anywhere in `backend/`. |
| ADR-026: commands are a new `COMMAND` kind in the event registry, with registered replies. | No command kind or command topic in the registry. |
| ADR-025 D-07: "No saga runs in an environment until the outbox relay runs there and its backlog is triaged." | Relay is off by default: it registers only when `opencrm.outbox.relay.enabled` has the value `"true"` (`@ConditionalOnProperty(..., havingValue = "true")`, `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxRelayAutoConfiguration.java:45`; property name at `:50`; health detail at `OutboxHealthIndicator.java:14`). |
| Some story must create `order-service` and the `orders` schema. | **No story does.** DRG-464 ([BC-08-01]) is "SubmitOrder(contract) via the Q2R saga". Its ACs (OrderItems 1:1 to ContractLines, `OrderSubmitted` emitted, idempotent on contractId) create neither, and it needs this saga. ADR-025 D-02 (`:47`) does not name BC-08-01, and ADR-024 (`:22`, `:60`) replaces BC-08-01's "from contract, never from a quote" wording. |

So writing SAGA-01 now means first creating a new service and a new schema (a new deploy unit, which also touches
compose, Jenkins and CI matrices), or hosting the saga somewhere the accepted ADR says it must not live. Both are owner
calls, not loop-lane calls.

## 2. What `main` already gives a saga (verified, `976662c3`)

| Building block (ADR-018) | Evidence |
| --- | --- |
| Claim-once inbox, with an arbitrary key for (saga id, step, attempt) replies | `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaInbox.java:28`, `claimKey` at `:54` |
| Correlation and causation propagation | `backend/libs/common/src/main/java/com/opencrm/common/event/EventCorrelation.java`, `EventCorrelationRecordInterceptor.java` |
| `QuoteAccepted` carries the quote id (the ADR-025 D-04 correlation key) | `backend/libs/common/src/main/java/com/opencrm/common/event/dto/QuoteAcceptedEvent.java:52` |
| Transactional outbox and relay (off by default) | `OutboxRelayAutoConfiguration.java:50` |

Nothing saga-specific exists: no state machine, step log, deadline sweeper or compensation registry.

## 3. Acceptance criteria against `main`

| AC | Verdict | Note |
| --- | --- | --- |
| Saga state machine is persisted and resumable after restart | **Not met** | No `saga_instance` table, no engine. |
| Each step has a timeout and a compensation | **Not met** | No step model, sweeper or ADR-027 compensation classes. |
| Correlation by quoteId | **Not met** (input ready) | `QuoteAcceptedEvent.quoteId` exists; nothing consumes it for a saga. |

## 4. Options

| Option | What gets built | For | Against |
| --- | --- | --- | --- |
| **A′. Scaffold story, then SAGA-01, then DRG-464 (recommended)** | drg authorizes a new scaffold story: an empty `order-service` (module, `orders` schema with a baseline Flyway migration, compose/CI wiring, no endpoints, no consumers). DRG-505 then adds, in that service: `saga_instance` and `saga_step_log`, a state machine with optimistic `version`, a `FOR UPDATE SKIP LOCKED` deadline sweeper, a declared compensation class per step (ADR-027), a `QuoteAccepted` consumer keyed by `quoteId`, all behind a flag that defaults to `false`. DRG-464 then adds `SubmitOrder` as a saga step. | Matches ADR-024/025 placement and fitness functions. The service is created once, by a story whose only job is that, and the order follows the real dependency (DRG-464 needs the saga). | Adds one story. Needs owner authorization for the new service and schema. |
| B. SAGA-01 creates a minimal `order-service` itself | As A′, but the scaffold is part of DRG-505's PR. No order aggregate, no command topics. | One fewer story. This is the honest form of "build the saga first". | A larger PR mixing a new deploy unit with saga logic. Needs the same owner authorization as A′. |
| C. Engine-only skeleton with no host | Saga state machine, step/compensation model and sweeper as plain Java with in-memory tests only, inside a test-scoped or new non-deployed module; no tables, no consumer. | No new service or schema. Gives SAGA-02 something to test. | Does not meet AC 1 (persisted, resumable) or AC 3 (consumer). Risks a second design once tables exist. Placing it in `backend/libs` is in tension with ADR-011 (libs carry no business logic). |
| D. Host in quote-service | Saga tables in the quote schema. | Fastest. | Possible **only through an amendment to ADR-025**. D-02 places the saga in order-service (`ADR-025-saga-process-manager.md:47`), and the fitness function fails any `saga_instance` or `saga_step_log` outside the `orders` schema (`:104`). |

**Deadlock to avoid.** An earlier draft of this brief recommended "wait for DRG-464". That runs the dependency
backwards. DRG-464 needs the saga, so if each story waits for the other, neither starts, and no story creates
`order-service`. A′ and B both break the cycle. Under either one, DRG-464 should be marked as blocked by DRG-505 in
Linear. drg sets that relation.

Under every option, command topics and the `COMMAND` registry kind (ADR-026) are a separate decision, and no saga
runs in an environment until D-07 holds (relay on and backlog triaged). Enabling the saga flag is G03.

## 5. Questions for drg

1. Option A′, B, C or D? (Recommended: A′.)
2. If A′ or B: is creating `order-service` and the `orders` schema authorized, and by a new scaffold story (A′) or by DRG-505 (B)?
3. Should SAGA-01 also add the ADR-026 `COMMAND` registry kind, or does that wait for the first real command (`SubmitOrder`)?
4. ADR-025 O-1 (retention of completed sagas and step logs) — default to "keep forever" for the skeleton?

## 6. What this brief does not do

No code, schema, migration, topic, registry entry, flag, deploy or Linear status change. drg decides and changes status.

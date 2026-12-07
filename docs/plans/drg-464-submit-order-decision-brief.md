# DRG-464 [BC-08-01] Submit order: decision brief

**Status:** Accepted
**Story:** DRG-464 ([BC-08-01] "Submit order from contract"). **Parent:** DRG-290 (EPIC BC-08). **Related:** DRG-505 ([SAGA-01], brief in PR #1225).
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `84e4ed31`. No code changes in this brief.

> **Decisions:**
> - Q1: the §3 replacement ACs are accepted.
> - Q2: option (b). Build DRG-464 as a SubmitOrder saga command handler after DRG-505.
> - Q3: the scaffold is its own story, DRG-994.
>
> Linear DRG-464 comment a0afcd45.

## 1. Why this is a brief and not code

DRG-464 would be the first code in BC-08. The service it needs does not exist yet, and its acceptance criteria (ACs) contradict the accepted ADR-024.

- **No authorization to create the service.** ADR-024 D-01 fixes the shape: `order-service`, port 8091, schema `orders` (`docs/adr/ADR-024-order-orchestration-context.md:31`). But the ADR says it "Does not authorize: any code, schema, service, topic or gateway route. Each needs its own PR" (`:8`). ADR-025 says the same: "Does not authorize: any code, schema, dependency or topic" (`docs/adr/ADR-025-saga-process-manager.md:8`).
- **The question is already open.** Whether creating `order-service` is authorized, and by which story, is in the DRG-505 brief (PR #1225, §5 question 2, recommending option A′: a scaffold story, then SAGA-01, then DRG-464). This brief does not restate those options. It adds the DRG-464 part: the ACs need rewording before anyone can build to them.
- **Not on `main` (`84e4ed31`):**
  - no `backend/services/order-service`;
  - no `orders` schema;
  - no `Order*` contract in `EventContractRegistry`;
  - no `saga_instance` table.

## 2. The three ACs conflict with accepted ADR-024

| DRG-464 AC (as imported from Notion) | Accepted ADR-024 | Conflict |
| --- | --- | --- |
| Story: "SubmitOrder(contract) … fulfillment starts from a contract, never from a quote" | D-03: two sources, accepted quote on standard terms and activated contract. "Until BC-07 exists, only the first source exists" (`:58`). "This replaces BC-08-01's 'never from a quote' and the DRG-290 exit criterion" (`:60`). Rollout step 3: "SubmitOrder and decomposition from `QuoteAccepted`, with holds; no dispatch yet" (`:119`). | The ADR has replaced the story's premise. The first source is the quote. |
| "OrderItems map 1:1 to ContractLines" | D-01 renames `OrderItem` to **`OrderLine`**, matching `QuoteLineItem` and `lineItems` (`:33-35`). D-04: decomposition reads `QuoteAccepted.lineItems` and makes no synchronous read (`:64`). | The name is wrong, and so is the source. See the note below on `ContractLine`. |
| "Idempotent on contractId" | D-06: "It is not keyed on contract id alone, which would reject the second order an amendment raises on the same contract" (`:88`). Keys: (QUOTE, quote UUID) or (CONTRACT, contract id, amendment number) (`:55-56`). | Following the AC literally would break amendments. |
| "OrderSubmitted event is emitted" | Fitness function: every order event is registered in `EventContractRegistry` with owner `order-service` (`:111`). | No conflict, but this needs a registry entry. ADR-024 rollout step 2 registers it as RESERVED first (`:118`). |

**Note on `ContractLine`.** A `ContractLine` entity does exist, in contract-asset-management:

- `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/domain/documents/ContractLine.java:34`, added by DRG-665;
- it sits under a thin `ContractHeader` that is backfilled one per subscription (`ContractHeaderBackfill.java`, DRG-585: "No documents, events, outbox rows");
- `ContractStatus` is `ACTIVE | EXPIRED | TERMINATED`, with no signing lifecycle.

Nothing publishes a contract-activation event. ADR-024 D-03 says the contract source listens to a BC-07 event "to be defined when BC-07 is built", and not to `ContractExecuted` (`:59`). So the contract source has no trigger on `main`. A 1:1 mapping to these rows would also make order-service read another service's data, which D-04 and ADR-017 rule out.

## 3. Proposed replacement ACs (owner to accept, amend or reject)

These follow ADR-024 rollout step 3. They assume `order-service` and `orders` already exist, created by the scaffold story or by DRG-505, per PR #1225.

1. **SubmitOrder from an accepted quote.** order-service consumes `QuoteAccepted` v1 and creates an `Order` in `SUBMITTED` state.
   - Each `QuoteAccepted.lineItems` entry becomes one `OrderLine` in `PENDING` state.
   - The input is in `backend/libs/common/src/main/java/com/opencrm/common/event/dto/QuoteAcceptedEvent.java:65`, merged in PR #575.
2. **Hold on missing lines.** A payload with no `lineItems` creates the order `ON_HOLD` with reason missing source data. It is never fulfilled empty (D-04).
3. **Idempotent on (QUOTE, quote UUID).** A redelivered `QuoteAccepted` creates nothing twice, through `KafkaInbox` plus a unique key in `orders`.
   - The contract key (CONTRACT, contract id, amendment number) is reserved in the schema but not reachable until BC-07 defines its event.
4. **`OrderSubmitted` v1.** It is registered in `EventContractRegistry` with owner `order-service` and written to the outbox in the same transaction as the order. A replay or redelivery test proves exactly one event per order (DoD P05–P07).
5. **Tenant isolation.** `tenantId` comes from the event envelope. An `orders` migration carries tenant columns, and a read endpoint, if one is added, has a cross-tenant negative test.
6. **Migration.** The `orders` Flyway migration has a documented rollback (DoD P02).
7. **Out of scope:**
   - the contract source, until BC-07 defines its event;
   - the Q2R saga step, which belongs to DRG-505;
   - dispatch (BC-08-03);
   - the `opencrm.contract.subscription-source` switch (D-02).

Open point for the owner: the story text says "via the Q2R saga". Under ADR-025 D-02 the saga sends a `SubmitOrder` command (ADR-026). The replacement ACs above use a direct `QuoteAccepted` consumer, which is the simplest slice before any saga exists. The other order is DRG-505 first, then DRG-464 as a saga step, which PR #1225 recommends. Pick one:

- **(a)** direct consumer now; the saga takes over submission later, with an ADR-024 rollout note;
- **(b)** wait for DRG-505 and build DRG-464 as a `SubmitOrder` command handler (recommended; it matches ADR-025 D-01 orchestration and avoids a consumer that is replaced later).

## 4. Dependency chain

Service and schema scaffold (new story, or DRG-505 option B) → DRG-505 (SAGA-01) → DRG-464 (this story).

drg sets the Linear "blocked by" relation; this lane did not change status or relations.

## 5. Owner gates

| Gate | What |
| --- | --- |
| Owner decision | Whether to create `order-service` and `orders`, and by which story. Already open in PR #1225, question 2. |
| Owner decision | Rewording DRG-464's ACs (§3). Option (a) or (b) in §3. |
| G06 | Once the service exists: `docker-compose`, Jenkinsfile, `.github/workflows/*` matrices and `scripts/ci/*` need a new module entry. Agent lanes do not edit workflow files. |
| G03 | Any order-service consumer or saga flag enablement beyond local. |
| ADR-025 D-07 | No saga runs in an environment until the outbox relay runs there (`OutboxRelayAutoConfiguration.java:45`, off by default) and its backlog is triaged. |

## 6. Questions for the owner

1. Do you accept the replacement ACs in §3, amend them, or keep the Notion ACs? Keeping them would need an ADR-024 amendment.
2. Option (a) or (b) in §3?
3. Should the scaffold be its own story (PR #1225 A′) or part of DRG-505 (B)?

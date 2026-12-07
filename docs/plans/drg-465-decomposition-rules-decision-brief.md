# DRG-465 [BC-08-02] Product decomposition rules: decision brief

**Status:** Accepted
**Story:** DRG-465 ([BC-08-02] "Product decomposition rules"). **Parent:** DRG-290 (EPIC BC-08). **Related:** DRG-464 (BC-08-01 brief, PR #1235), DRG-505 (SAGA-01 brief, PR #1225), DRG-994 (order-service scaffold), DRG-314 (BC-18 model version brief, PR #1226).
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `35352cdd`. No code changes in this brief.

> **Decisions:** Q1: reword accepted (an unmapped product puts the order `ON_HOLD` with reason `UNMAPPED_PRODUCT`, per ADR-024). Q2: wait for BC-18; no interim local rule version. Q3: stays blocked until DRG-994, DRG-505, DRG-464 and DRG-314 land. Linear DRG-465 comment f8fa9fe5.

## 1. Why this is a brief and not code

DRG-465 would put `DecompositionRule` and the `OrderDecomposed` event into a service that does not exist yet. Two of its three acceptance criteria (ACs) also depend on work that is not on `main`.

Not on `main` (`35352cdd`):

- no `backend/services/order-service`, no `orders` schema, no `Order*` or `OrderDecomposed` contract in `EventContractRegistry`;
- no `DecompositionRule` or decomposition code anywhere under `backend/` or `frontend/` (the only hits are ADR text and a Javadoc mention in `QuoteAcceptedEvent.java:27`);
- no BC-18 release or version code. DRG-314 is a decision brief only (`docs/plans/drg-314-model-version-aggregate-decision-brief.md`).

ADR-024 fixes the shape (`order-service`, schema `orders`, `DecompositionRule` owned by that service) but says it "Does not authorize: any code, schema, service, topic or gateway route. Each needs its own PR" (`docs/adr/ADR-024-order-orchestration-context.md:8`). The service is tracked by DRG-994 (scaffold), followed by DRG-505 (reopened as the build story); the DRG-505 and DRG-464 briefs cover the open points. This story is last in that chain, so building it now would either create the service without authorization or build rules with no home.

## 2. AC status against `main`

| AC | Status | Evidence / blocker |
| --- | --- | --- |
| Rules are versioned via BC-18 | Not met, blocked | BC-18 has no code on `main`. Its aggregate placement is itself a pending owner decision (DRG-314 brief). |
| `OrderDecomposed` event lists resulting items | Not met, blocked | No `orders` contract or registry entry. A new event is order/outbox territory (ADR-018, ADR-025) and needs the service first. |
| Unmapped products block the order with a clear error | Not met, blocked | ADR-024 `:78` already defines "unmapped product (BC-08-02)" as a closed hold reason on the order header. The header, holds and `ON_HOLD` state do not exist yet (DRG-464 scope). |

## 3. Points to settle before build

1. **Input.** Decomposition reads `QuoteAccepted.lineItems` and makes no synchronous call (ADR-024 D-04, `:64`; `QuoteAcceptedEvent.java:27`).
2. **Error versus hold.** The AC says "block the order with a clear error". ADR-024 models this as a hold (`ON_HOLD`, reason unmapped product, released to the prior state), not a rejected message. Proposed rewording: an unmapped line puts the order on hold with reason `UNMAPPED_PRODUCT` and the list of unmapped product identifiers in the hold detail; nothing is dispatched.
3. **Versioning.** "Versioned via BC-18" cannot be built until DRG-314 settles where the version aggregate lives. Until then the only buildable option is a rule version column local to `orders` (not BC-18), which would need migrating later. The owner should say whether to wait or accept an interim local version.
4. **Rule shape.** One product maps to many fulfillment items. A minimal shape is (tenant, product id, rule version, ordered list of item type and quantity factor). Condition expressions are out of scope (the full SpEL hold in `AGENT.md` applies; no second rules engine).
5. **Event contract.** `OrderDecomposed` v1 lists resulting items per order line, registered in `EventContractRegistry` with owner `order-service` (RESERVED first per ADR-024 rollout step 2), written to the outbox in the same transaction as the state change. Kafka topic work stays subject to the Kafka holds in `AGENT.md`.
6. **Tenant isolation.** Rules are tenant scoped; any read or admin endpoint needs a cross-tenant negative test.
7. **Admin UI** ("fulfillment admin" in the story) is out of scope for the first slice.

## 4. Dependency chain

DRG-994 (order-service scaffold; needs G02) → DRG-505 (reopened as the build story) → DRG-464 (submit, holds) → **DRG-465 (this story)**. BC-18 (DRG-314 and its successors) is a separate prerequisite for the versioning AC only.

drg sets the Linear "blocked by" relations; this lane did not change status or relations.

## 5. Owner gates

| Gate | What |
| --- | --- |
| Owner decision | Creation of `order-service` and `orders`, and by which story (open in PR #1225, question 2). |
| Owner decision | Rewording of ACs 1 and 3 (sections 2 and 3 above). Interim local versioning or wait for BC-18. |
| G02 | Creating the new deploy unit `order-service` (compose, Jenkins and deploy wiring). G06 applies only if a workflow file changes; agent lanes do not edit workflow files. |
| G03 | Any order-service consumer or flag enablement beyond local. |
| Holds | Kafka holds in `AGENT.md`; no Activities API, no second rules engine, no full SpEL. |

## 6. Questions for the owner

1. Do you accept the reworded ACs (hold with reason instead of error; section 3.2)?
2. Wait for BC-18, or accept an interim local rule version in `orders`?
3. Confirm this stays blocked until DRG-994, DRG-505 and DRG-464 land.

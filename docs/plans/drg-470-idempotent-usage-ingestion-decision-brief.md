# DRG-470 — [BC-09-02] Idempotent usage ingestion — Decision brief

**Status:** Accepted — Owner sign-off by `drg` at `2026-12-07 23:00 UTC` (`18:00 EST`) per `DEC-013`.
**Story:** DRG-470 (BC-09-02, `IngestUsage` · `UsageIngested`). Related: DRG-557, DRG-570, DRG-569, DRG-471, DRG-584.
**Owner decision:** Accepted (recommended `OQ-470-1..4` defaults adopted per `DEC-013`) — `drg` at `2026-12-07 23:00 UTC` (`18:00 EST`).
**Base:** `main` at `156b1e44`.

> **Owner Sign-Off (`2026-12-07 23:00 UTC` / `18:00 EST`, Project Owner `drg`):**
>
> > "i am the owner, i sign off on:
> > • DRG-337 / DRG-470 / DRG-471 / DRG-557 / DRG-569 (usage ingestion/rating/true-up — Proposed briefs awaiting owner words)
> > • DRG-687 (ADR-041 opportunity-service extraction — Proposed ADR awaiting acceptance)
> > • DRG-582 / DRG-625 (S4 rollout & DEF-582-1 — held behind OQ-582-* and AssetLifecycleReadiness)
> > proceed with the parallel implementation of these"
>
> **Adopted `OQ-470-*` Defaults (`DEC-013`, Waves 08–10):** Recommended `OQ-470-1..4` defaults are adopted for Waves 08–10 parallel implementation: aligned with `DRG-557` commitment-line metric & reading body (`OQ-470-1`); hosted in `contract-asset-management` via strictly additive Wave 09 `V1_30__create_usage_meter_tables.sql` (+ manual rollback, leaving `V1_1..V1_29` immutable, `OQ-470-2`); `USAGE_INGESTED_V1` (`cpq.contract.usage.ingested`) staged as `RESERVED` in `backend/libs/common` in Wave 08 and promoted to `PUBLISHED` atomically with CAM's single outbox emitter in Wave 10, strictly separate from S6 / `DRG-584` (`OQ-470-3`); unique `(tenantId, idempotencyKey)` with identical-body replay no-op, different-body `409 IDEMPOTENCY_CONFLICT`, and late-arriving readings stored with their own measurement window (`OQ-470-4`).
>
> **Unsigned-off standing holds remain untouched:** `approvals.legacy-local-read-enabled=true` (`ADR-005`), all `opencrm.jev.*.enabled=false` (`ADR-014`/`ADR-015`), `opencrm.pricing.ramp.enabled=false` & `opencrm.pricing.metrics.acv-version=legacy` (`ADR-023` D-03/D-06/D-09), `opencrm.saga.enabled=false` (G03), `opencrm.outbox.relay.enabled=false` (`ADR-025` D-07), `opencrm.crm.*.kafka.enabled=false`, `frontend/proxy.conf.json` (`:8080`), and zero NgRx.

> *Historical filing note:* Filed by a Claude Code session at drg's request as `Proposed` prior to the `2026-12-07 23:00 UTC` owner sign-off recorded above.

---

## 1. Summary

DRG-470 asks for `IngestUsage(idempotencyKey)`, which accepts meter readings from external systems. It has three
acceptance criteria:

1. AC1: the same key sent twice is a no-op.
2. AC2: a `UsageIngested` event is emitted.
3. AC3: usage that arrives late is attributed to the correct period.

**None of the three ACs is met on `main`, and none can be built yet without going around a recorded gate.**
A loop lane checked each AC against `main` and stopped before writing code. This brief explains why and
lists the decisions that would unblock the story.

**Proposed default:** keep DRG-470 in Backlog until DRG-557 closes its OQ-557-* forks and drg authorizes the
meter-reading store (OQ-470-1 to OQ-470-3 below). Then build it as one additive slice: store, idempotent
endpoint, and an outbox event registered in `EventContractRegistry`.

---

## 2. What `main` has today (verified, `156b1e44`)

| AC | Status on `main` | Evidence |
| --- | --- | --- |
| AC1 idempotent ingest | **Not met.** No usage or meter-reading entity, table, endpoint or service exists. | A search of `backend/`, `frontend/` and `docs/` for `MeterReading`, `UsageIngest`, `IngestUsage`, `UsageRecord` and `meter_reading` finds only renewals and amendments docs. It finds no Java, TypeScript or SQL. |
| AC2 `UsageIngested` event | **Not met.** No usage topic or contract exists. | `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java` and `EventContractRegistry.java` contain no `usage` or `meter` entry. |
| AC3 late usage to correct period | **Not met.** Nothing stores the reading windows. | The only `metric` column is the free-text `amendment_document_lines.metric varchar(64)` (`contract-asset-management/.../V1_7__contract_documents.sql:231`). DRG-557 OQ-557-1 says this column is not the finished metric model. |

The idempotency patterns that a later slice could reuse already exist:

- `contract-asset-management/.../documents/AmendmentOperationReceipt.java:14` — operation receipts with a
  request digest. Same key with the same content returns the original receipt. Same key with different
  content returns `IDEMPOTENCY_CONFLICT` (D-IDEMPOTENCY,
  `delegated-renewals-amendments-decisions-2026-10-17.md`).
- `approval-routing/.../service/IdempotentApprovalSubmission.java:24` — `Idempotency-Key` header handling.
- `quote-service/.../lifecycle/LifecycleChange.java` with `V1_14__lifecycle_changes.sql` — a stored idempotency key.
- ADR-018 (Accepted) — idempotent consumers, and outbox delivery for events.

---

## 3. Why the lane stopped (the gates)

| Gate | Source on `main` | Effect on DRG-470 |
| --- | --- | --- |
| DRG-557 NO-GO: "No product Java/TypeScript for … MeterReading persistence" and no meter table until OQ-557-1..6 close | `docs/renewals-amendments/prereq/story-drg-557-capacity-meter-decision-brief.md:164`; it lists "Starting DRG-470 ingestion" as out of scope at `:201` | An ingest endpoint has nothing to write into until the reading store is authorized. DRG-557 is **In Review** in Linear, and its owner slots are blank. |
| Cluster C G-section: accepting it "authorizes no ingestion endpoint, no table" | `cluster-c-trueup-and-meters-decision-frame.md:400` | The adopted G1–G7 and H1–H5 defaults are design choices. They do not release implementation. |
| Delegated record: "does not release implementation stories" | `delegated-renewals-amendments-decisions-2026-10-17.md:13` | The same applies to the whole Cluster C adoption. |
| No usage event authorized: the frame "does not authorize S6 to emit a usage event"; S6 / DRG-584 is not authorized | `cluster-c-trueup-and-meters-decision-frame.md:419`, `:40` | AC2 needs a new topic, schema and registry entry. That is a new event contract, and no record authorizes it. |
| Store home not chosen: "quote schema versus a later usage schema" is left to the story that creates the table | `cluster-c-trueup-and-meters-decision-frame.md:369` | Choosing the owning service picks a bounded context and a Flyway sequence. DRG-557 OQ-557-IMPL also reserves CAM `V1_16`–`V1_21`. |

What *is* decided, and would bind a later slice:

- **H5 (Adopted):** a reading belongs to one commitment line and stores window start, window end, value and
  unit. The unit matches the line metric.
- **Late readings (frame `:503`):** a reading outside the policy window is **stored**, and DRG-569 aggregation
  **excludes** it. It is not dropped when it is captured. For AC3, "attributed to the correct period" therefore
  means storing the reading's own measurement window. It does not mean the arrival time or the current period.
- **DRG-570 boundary:** DRG-470 is ingestion only. Attestation, dispute, status and freeze belong to DRG-570, and
  those forks are still Proposed.

---

## 4. Open questions for drg

Every row is **Proposed, unaccepted, owner decision required.** Picking a row authorizes nothing by itself.
OQ-470-4 is the explicit release.

| ID | Question | Recommendation (Proposed) | Alternatives |
| --- | --- | --- | --- |
| **OQ-470-1** | Prerequisite order | Close DRG-557 OQ-557-1 (the metric on the commitment line) and OQ-557-6 (the reading-body boundary) first. DRG-470 then writes into that shape. | Build DRG-470 against a provisional account-level meter. This is Cluster C H5-B, which was rejected, so it would reopen an Adopted fork. |
| **OQ-470-2** | Owning service and store | **contract-asset-management.** Commitment lines and subscriptions live there, and so does the receipt pattern. Use a new additive table after the reserved `V1_16`–`V1_21`, with the version chosen at build time. | quote-service (`LifecycleChange` already has idempotency keys, but quotes do not own installed commitments). A new usage service (largest blast radius: a new module, a gateway route and a deploy). |
| **OQ-470-3** | `UsageIngested` event contract (AC2) | A versioned `UsageIngested` v1 on a new topic, written through the existing outbox. Register it in `EventContractRegistry` with a contract test and a replay IT, the same way as the DRG-946 replay ITs. Make it separate from S6 / DRG-584. It carries ids, the window, the value, the unit and the idempotency key, and no price. | Defer AC2 and ship ingest with no event. AC2 would then stay open. Or fold the event into S6 (this couples to an unauthorized story). |
| **OQ-470-4** | Implementation release | After OQ-470-1..3, release one slice: a store with a unique `(tenantId, idempotencyKey)` constraint, `POST` ingest, and the outbox event. A replay with the same key and the same body returns the original receipt. The same key with a different body returns 409 `IDEMPOTENCY_CONFLICT`, as in D-IDEMPOTENCY. No flag, no gateway exposure beyond the service route, and no provenance columns, which wait on DRG-570. | Ship ingest with no conflict detection (the same key always returns a no-op). This is simpler, but it hides a caller bug in which one key is sent with two different readings. |

Proposed ACs for the later slice, with tests first:

- AC1: an IT posts the same key twice. It asserts one row, one outbox record and an identical response. A
  different body with the same key returns 409.
- AC2: a contract test and a replay IT for `UsageIngested` v1. The outbox record is written in the same
  transaction as the row.
- AC3: a reading whose window ends before the current period is stored with its own window. A unit test
  proves that the reading is not re-dated to its arrival time. Aggregation and exclusion stay with DRG-569 and DRG-471.

---

## 5. Not in this brief

- Java, TypeScript, Flyway, Kafka topics, schema-registry entries, flags, workflows or deploys.
- Reopening the Adopted Cluster C forks (F*, G*, H*), or closing the OQs of DRG-557, DRG-569 or DRG-570.
- DRG-471 rating, DRG-570 attestation and freeze, and S6 / DRG-584.
- Any change to the Linear status of DRG-470. drg changes the status.

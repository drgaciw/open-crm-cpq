# DRG-310 delegated decisions — decision recording from governance and pricing events (2026-12-05)

**Story:** [DRG-310](https://linear.app/drgamtd-workspace/issue/DRG-310) [BC-20-02] Decision recording from
governance and pricing events (parent epic DRG-279, BC-20).
**Status of every decision below: recommended, pending owner confirmation.** The owner has not pre-approved any of
them. Each one is implemented in the DRG-310 pull request so it can be reviewed against running code.

Acceptance criteria covered: (1) ApprovalGranted persists a DecisionRecord with approver, verdict, thresholds and
quote version; (2) DecisionRecorded is emitted; (3) records carry the quote id and the source event's correlation id.

## Placement

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D1 Which service hosts the ledger | new BC-20 microservice; crm-service (hosts the audit trail API); approval-routing | **approval-routing**, package `com.opencrm.approval.decision` | No architecture document calls for a BC-20 service yet ([ADR-025](../../adr/ADR-025-saga-process-manager.md) O-2: "BC-20 has no code yet" beyond the `libs/audit` trail). approval-routing produces ApprovalGranted/Rejected, already depends on `libs/audit`, has the outbox, the `processed_events` inbox (V1_5) and Kafka listeners, and holds the routed thresholds and quote version that the events do not carry. |
| D2 Consume the events or record in the approval transaction | call from `ApprovalService.approve/reject`; consume the published events | **Consume** `cpq.approval.granted` and `cpq.approval.rejected` with a dedicated consumer group `approval-routing-decision-ledger` | Matches "Given ApprovalGranted arrives". Leaves `ApprovalService` untouched, and the ledger depends only on the published language, so it can move to its own BC-20 service later without changing producers. Cost: the record lands after the relay delivers, not in the approval transaction. |

## Events in scope

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D3 Which source events | all four named in the story; the approval pair only | **ApprovalGranted and ApprovalRejected** | AC1 names ApprovalGranted; Rejected is its mirror with the same payload. `PolicyEvaluated` has no contract: its nearest equivalent is `QuoteEvaluated` (approval-routing, DRG-442), which is already appended to the BC-20 audit trail. `LinesPriced` is pricing-service's, which already appends a BC-20 audit entry per call. Both are follow-ups (`DecisionType` is an enum so they add values, and the CHECK constraint widens with them). |

## Schema and payload

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D4 Storage | rows in `audit_entries` (libs/audit); new table | **New table `decision_records`** (V1_18), append-only by trigger like `audit_entries` | AC1 needs typed, queryable fields (approver, verdict, quote version, correlation id); `audit_entries.details` is free text in a hash chain whose SERIALIZABLE append would also serialize every consumer transaction. Rollback: `db/rollback/V1_18__drop_decision_records.sql`. |
| D5 Thresholds representation | columns per figure; JSON text | **JSON text** of `DecisionRecordedEvent.Thresholds`: approval tier and type, requested discount, margin delta, currency, breach types, matrix id/version, routing step, pricing fingerprint, governing period. Amounts as plain decimal strings. | The figures differ by approval type (discount vs matrix vs ramp); one JSON shape keeps the table stable and is exactly what the event carries. Strings keep the scale (`18.50`). |
| D6 Quote version source | event only (has none); routed `approval_requests.quote_version`; approval-history row | **The newest GRANTED/REJECTED history row's version** (what the decider acted on, DRG-446), else the routed `quote_version`, else null | The events carry no version; the history row is written in the same transaction as the event. Stored as text (`VARCHAR(64)`) because the routed version is text. |
| D7 Correlation | new id; source correlation | **The source record's `correlationId` header, else its `eventId`** (the outbox rule for an event that starts its chain). The DecisionRecorded outbox row inherits the same correlation from the listener's `EventCorrelation` scope (ADR-018 D4). | Joins each decision to the quote's event chain; `quote_id` is also stored and indexed. |
| D8 DecisionRecorded contract | RESERVED; PUBLISHED | **PUBLISHED `DecisionRecorded` v1** on `cpq.audit.decision.recorded`, owner approval-routing, aggregate `DecisionRecord` keyed by quote id; single emitter `DecisionRecordService` | AC2. The registry requires exactly one producer in the owner (fitness test). |

## Idempotency and failure

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D9 Idempotency key | inbox only; natural key only; both | **Both**: `KafkaInbox.claim` on the `eventId` header (ADR-018 D6) in namespace `approval-routing-decision-ledger`; natural-key backstop `(approval_request_id, verdict)` checked before insert and enforced by a unique constraint, plus unique `(source_event_type, source_event_id)` | A request is decided once, so approval and verdict identify the decision even for records without an `eventId`. |
| D10 Unknown approval / bad payload | record without thresholds; dead-letter | **Dead-letter** (`NonRetryableEventException`) | A record without thresholds would fail AC1 silently; the DLT keeps the event replayable with the dead-letter tool. |

## Open for the owner

1. Confirm D1 (approval-routing as interim BC-20 host) or name the BC-20 service.
2. Confirm D3 scope; schedule QuoteEvaluated (PolicyEvaluated) and LinesPriced recording as follow-ups.
3. Retention of `decision_records` is not decided here (BC-20-05 / DRG-313).
4. No read API is added; a GetDecisions query (by quote or correlation id) is a follow-up.

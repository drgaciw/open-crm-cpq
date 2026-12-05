# DRG-300 — BC-00-02 event broker and Published Language conventions: decision brief

**Status:** Proposed
**Story:** DRG-300 ([BC-00-02] Stand up event broker with Published Language topic conventions)
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `976662c3`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Summary

Most of the broker plumbing for DRG-300 is already on `main` (outbox relay, header envelope, contract registry,
dead-letter replay, local Kafka). The three acceptance criteria cannot be closed by code alone:

| AC | Verdict on `main` | Why it is not just code |
| --- | --- | --- |
| AC1 topic name `cpq.{context}.{event}.v{n}` | **Not met.** Names are `cpq.{context}.{event}`, with no version suffix | Conflicts with ADR-018 D4/D5 (Accepted), which puts the version in the `eventVersion` header |
| AC2 envelope has eventId, occurredAt, tenantId, correlationId, causationId, schemaVersion | **Partly met.** Four of six present, `schemaVersion` exists as `eventVersion`, `tenantId` missing | Tenant authority is ADR-036 (Proposed, authorizes no code) |
| AC3 consumers can replay from an offset | **Met mechanically**, with runbook gaps (§2.3) | None |

"Stand up the broker" beyond local compose is production hosting, reserved for ADR-022 (no file yet). That is a
G02 deploy gate.

## 2. What `main` does today (verified at `976662c3`)

### 2.1 Topic naming (AC1)

- `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java:19-145`: every constant is
  `cpq.<context>.<event>` (for example `cpq.quote.status.accepted`, `cpq.crm.deal.closed`). None has `.v{n}`.
- `docs/adr/ADR-018-event-delivery-guarantees-idempotency.md:89-96` (D4): the envelope travels in Kafka headers and
  includes `eventVersion`.
- `ADR-018:108-113` (D5): `EventContractRegistry` maps topic to (eventType, version, owner, payload class). "A
  breaking change means a new `eventVersion` with a dual-publish window."
- `EventContractRegistryTest` pins one contract per topic, and every topic must be a `KafkaTopics` constant
  (ADR-018:433).
- The `{context}` segment is not uniform even without the suffix. Pricing events use three prefixes:
  `cpq.price.calculated`, `cpq.pricing.ruleset.published`, `cpq.discount.approval.required`
  (`KafkaTopics.java:39-41`).
- `backend/shared/.../com/cpq/shared/kafka/KafkaTopics.java` is a second, older copy. `backend/shared` is not a
  module in `backend/pom.xml:22-38`, and no Java source imports it. It is dead code, not live drift.

### 2.2 Envelope (AC2)

- `backend/libs/common/src/main/java/com/opencrm/common/event/EventHeaders.java`: `eventId` (:16), `occurredAt`
  (:19), `producer` (:22), `eventType` (:25), `eventVersion` (:28), `correlationId` (:31), `causationId` (:34),
  `actor` (:37). No `tenantId`, no `schemaVersion` name.
- `OutboxRelayPublisher.java:196-203` writes the headers from the outbox row and the registry.
- `backend/services/quote-service/src/test/java/com/opencrm/quote/event/OutboxRelayKafkaIntegrationTest.java`
  asserts all eight headers on a real broker (ADR-018:477).
- `OutboxEvent` has no tenant column, so a `tenantId` header needs a value source.
- Some payloads already carry a tenant, for example `DiscountApprovalRequiredEvent.java:36`,
  `ConfigurationSessionStartedEvent.java:38`, `CatalogPublishedEvent.java:23`, `OptionSelectedEvent.java:39`.
- `docs/adr/ADR-036-account-tenant-ownership.md:3` is "Proposed, not accepted". At `:16` it says it "does not
  authorize any code, table, endpoint or flag". At `:26` it says today's `tid` is one value per deployment, not one per
  customer.

### 2.3 Replay (AC3)

- `auto-offset-reset: earliest` in seven consumers: `approval-routing`, `configuration-engine`,
  `authorization-service`, `contract-asset-management`, `crm-service`, `quote-service`, `document-generation`
  (each `src/main/resources/application.yml`).
- Consumers are idempotent through `KafkaInbox` (ADR-018 D6), so a replay is safe to apply.
- `docs/runbooks/event-operations.md:121` documents `kafka-consumer-groups --reset-offsets`. `:194-195` documents DLT
  replay through `DeadLetterTool`.
- **Residuals (not fixed here):**
  - The runbook shows only `--to-latest`. It has no worked replay from an arbitrary offset or datetime
    (`--to-offset` / `--to-datetime`).
  - Retention on non-DLT topics is not set anywhere. A replay window only exists as far as broker default
    retention.

### 2.4 Broker

- Local: `backend/docker-compose.yml:45` (`apache/kafka:4.4.0`).
- Production hosting (Azure Event Hubs Kafka vs self-managed) is out of scope of ADR-018 (`:163`) and reserved for
  ADR-022, which has no file.

## 3. Decisions for drg

**D-A. Topic versioning (AC1).**
- (a) **Amend AC1 to match ADR-018.** The name is `cpq.{context}.{event}`, and the version is the `eventVersion`
  header plus the registry. No code.
- (b) Amend ADR-018 and rename every topic to `.v1`. That means a dual-publish window for every producer, a new
  consumer group offset plan, and a new `.DLT` per topic.
- (c) Use `.v{n}` only for new topics and for the next breaking version of an existing topic. This gives two naming
  rules.
- **Proposed default: (a).** ADR-018 is Accepted and enforced by tests. (b) touches every producer, consumer and DLT
  for no consumer-visible gain.
- Sub-question: should `{context}` be normalized (for example the three pricing prefixes)? Proposed: no rename now;
  new topics use the bounded-context name.

**D-B. `schemaVersion` name (AC2).**
- (a) Amend the AC: `eventVersion` is the schema version. (b) Add a `schemaVersion` header alias.
- **Proposed default: (a).** An alias adds a second header that must stay equal to the first.

**D-C. `tenantId` in the envelope (AC2).**
- (a) Copy it into a header from payloads that already carry a tenant. Partial, and the tenant meaning is the
  interim per-deployment `tid`.
- (b) Add an additive `tenant_id` outbox column in every producer schema, plus the header. A migration per service.
- (c) **Defer** until ADR-036 is accepted and DRG-306 (tenant provisioning) defines the authority. Split it out of
  DRG-300 as its own story, linked to DRG-631 and DRG-662.
- **Proposed default: (c).** Any header now would carry a value that ADR-036 says is not a customer tenant.

**D-D. Production broker (story title).** This stays with ADR-022 and a G02 deploy gate. Proposed: track it under
ADR-022, not DRG-300.

## 4. What closes DRG-300 if the defaults are accepted

1. drg amends AC1 and AC2 (D-A (a), D-B (a)).
2. The `tenantId` work moves to a new story blocked by ADR-036 / DRG-306 (D-C (c)).
3. A small follow-up adds a replay-from-offset/datetime section to `docs/runbooks/event-operations.md` and states
   the retention per topic (§2.3 residuals). The retention values are an owner choice.
4. DRG-300 then closes on the evidence in §2.

## 5. Owner gates

- G07: acceptance of this brief, and any amendment to ADR-018.
- G02: production broker hosting (ADR-022).
- No flags, secrets, data or workflow files are touched.

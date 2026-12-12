# DRG-525 (`BC-12-15`) — Team Agents Readiness Brief

| Field | Value |
| --- | --- |
| **Status** | **HELD / Readiness Brief Only — ZERO Production Code Written (`ADR-034` is `Proposed`, Phase 4)** |
| **Linear Issue** | `DRG-525` (`[BC-12-15]` Team Agents) |
| **Base Commit SHA** | `4f886c1a` (`4f886c1a32477e226e142bd95b0a69bff9b8a3bd`) |
| **Governing ADR** | [ADR-034](../adr/ADR-034-team-agent-definitions-and-deployment-gate.md) (**Proposed — NOT Accepted**) |
| **Harvest Backlog Source** | [trycompai-crm-harvest-backlog-cc1.md](trycompai-crm-harvest-backlog-cc1.md) (`Rank 17`, `BC-12-15`, Phase 4, 13 pts) |
| **Decision Record** | `DEC-036` (Wave 43 `W43.3` — docs-only readiness brief; zero code, schema, config, or ADR mutations) |
| **Owner Approval Required** | `NEEDS_OWNER (drg only)` — see [§4](#4-needs_owner-drg-only-decision-table) |

---

## 1. Explicit Hold Notice (Why ZERO Production Code Was Written)

`DRG-525` (`BC-12-15`, Team Agents) is **strictly held** behind `ADR-034`, which remains `Proposed` and unaccepted on `4f886c1a`:

> **Verbatim from `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:3`:**
> `**Status:** Proposed on 2026-10-15. Not accepted. Phase 4.`

> **Verbatim from `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:8`:**
> `**Does not authorize:** any code, table or UI.`

> **Standing harvest rule (`docs/plans/trycompai-crm-harvest-backlog-cc1.md:5`):**
> `Proposed ADRs authorize nothing.`

Per `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:1-42` and `docs/plans/trycompai-crm-harvest-backlog-cc1.md:29`, `BC-12-15` is a **Phase 4** capability (`13 pts`, gate `ADR-034`, dependencies `BC-12-05, BC-12-14, BC-20-06`). Writing any Java classes, Flyway migrations, Spring endpoints, Kafka consumers, Angular UI views, or modifying `ADR-034`'s status without explicit owner (`drg`) acceptance would violate standing repository holds. This brief inventories the landed foundations on `4f886c1a`, maps the post-acceptance blueprint against the five `BC-12-15` acceptance criteria, and surfaces the three `NEEDS_OWNER (drg only)` decisions required to ungate implementation.

---

## 2. Verified Landed Foundations on `4f886c1a`

All three upstream backlog dependencies named in `docs/plans/trycompai-crm-harvest-backlog-cc1.md:29` (`BC-12-05`, `BC-12-14`, `BC-20-06`) plus the `DRG-513` enrichment evaluation/opt-in precedent have landed on `4f886c1a`. None of them implement team-agent definitions, deployment approval gates, or autonomous webhook/schedule triggers.

| Dependency / Precedent | Status on `4f886c1a` | Code & Schema Evidence (`4f886c1a`) | Reusable Contract for `BC-12-15` |
| --- | --- | --- | --- |
| **`BC-12-14` (`ADR-029`)** — Durable agent work queue | **Landed** | `backend/services/ai-service/src/main/resources/db/migration/V3__agent_task.sql:4-39`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/task/AgentTask.java:15-50`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/task/AgentTaskEnqueue.java:8-19`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/task/AgentTaskDispatcher.java:14-50` | Postgres-backed `ai.agent_task` queue with opaque `tenant_id`, `kind`, `subject_type`, `subject_id`, JSONB `payload`, `priority`, `budget`, `attempts`, lease-based `AgentTaskDispatcher`, and `AgentTaskHandler` dispatch. Team-agent runs can enqueue tasks with a dedicated `kind` without inventing a second queue. |
| **`BC-20-06`** — Run ledger, tool/action trace & cost metering | **Landed** | `backend/services/ai-service/src/main/resources/db/migration/V4__agent_run_ledger.sql:3-85`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/ledger/AgentLedgerService.java:16-84` | `ai.agent_run`, `ai.agent_action`, and `ai.agent_audit_event` tables (composite `(tenant_id, id)` FK + append-only/terminal-state DB protection in `backend/services/ai-service/src/main/resources/db/migration/V4__agent_run_ledger.sql:79`) and `AgentLedgerService` recording every run, tool/action step, token count, and cost. Ready to record team-agent runs once an `agent_version_id` reference is designed. |
| **`DRG-513`** — Enrichment default-off opt-in & evaluation gate | **Landed** | `backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:11-56`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentEvaluationHarness.java:17-68`<br>`backend/services/ai-service/src/main/java/com/opencrm/ai/config/AiRoleSecurityConfiguration.java:27-60` | Proven `ai-service` safety pattern: global `enabled = false` default (`backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:17`), explicit per-tenant opt-in allowlist (`enabledTenants`, `backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:18,31-38`), hard fetch/LLM/char budgets (`backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:57-85`), evaluation gate (`backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentEvaluationHarness.java:60-68`), and Entra role rules via `OpenCrmSecurityCustomizer` (`backend/services/ai-service/src/main/java/com/opencrm/ai/config/AiRoleSecurityConfiguration.java:36-56`). |
| **`BC-12-05`** — CRM domain events (outbox-only) | **Landed** | `backend/services/crm-service/src/main/java/com/opencrm/crm/outbox/CrmDomainEvents.java:23-120` | Transactional outbox emitters (`OrganizationCreated`, `DealCreated`, `ContactCreated`, `DealStageChanged`, `DealClosed`) using `OutboxEventPublisher` + `EventContractRegistry` (`backend/services/crm-service/src/main/java/com/opencrm/crm/outbox/CrmDomainEvents.java:29-111`), providing the event vocabulary a future `CRM_EVENT` trigger can subscribe to without direct Kafka sends from domain code. |
| **`ai-service` baseline runtime** | **Landed** | `backend/services/ai-service/src/main/resources/application.yml:14-50` | Isolated `ai` PostgreSQL schema (`flyway.schemas: ai`), Redis state store, and `management.endpoints.web.exposure.include: health,info,prometheus`. |

### What Is Explicitly Absent on `4f886c1a` (Held by `ADR-034`)
- No `ai.agent_definition`, `ai.agent_version`, `ai.agent_deployment_approval`, or `ai.agent_trigger` tables or Flyway migrations exist under `backend/services/ai-service/src/main/resources/db/migration/` (latest migration is `V5__workspace_selling_profile.sql`).
- No `team-agent` REST controllers, schedule pollers, webhook receivers, or CRM-event trigger consumers exist in `ai-service`.
- No Team Agents builder or approval UI exists in `frontend/`.

---

## 3. Target Architecture & Acceptance Criteria Blueprint (Post-`ADR-034` Acceptance)

When `drg` explicitly accepts (or amends) `ADR-034`, implementation must satisfy all six design decisions in `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:18-35` and all five acceptance criteria in `docs/plans/trycompai-crm-harvest-backlog-cc1.md:165-172`:

| Backlog AC / ADR Decision | Reference (`4f886c1a`) | Post-Acceptance Blueprint |
| --- | --- | --- |
| **1. Immutable versioned `AgentDefinition` / `AgentVersion`** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:18-20` (`D-01`)<br>`docs/plans/trycompai-crm-harvest-backlog-cc1.md:167` | Store an `AgentDefinition` aggregate header (tenant-scoped, mutable metadata/active pointer) and immutable numbered `AgentVersion` rows (`version = 1, 2, ...`, append-only). Each version freezes: instructions/prompt, model identifier, allowed tool manifest (subset of registered typed tools), per-agent entity/field read/write scope, and sandbox/budget policy. Any edit creates `version + 1` in `DRAFT` state; prior versions are never mutated in place. |
| **2. Trigger taxonomy (`MANUAL`, `SCHEDULE`, `CRM_EVENT`, `WEBHOOK`) disabled until deployed** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:21-23` (`D-02`)<br>`docs/plans/trycompai-crm-harvest-backlog-cc1.md:168` | Support four declared trigger kinds: `MANUAL`, `SCHEDULE` (cron/interval), `CRM_EVENT` (subscribed to `EventContractRegistry` CRM events emitted by `backend/services/crm-service/src/main/java/com/opencrm/crm/outbox/CrmDomainEvents.java:29-111`), and `WEBHOOK` (signed inbound HTTP). Draft, rejected, or paused versions MUST NOT fire triggers; only a version with an active deployment record may enqueue `ai.agent_task` rows (`backend/services/ai-service/src/main/resources/db/migration/V3__agent_task.sql:4-39`). |
| **3. Human deployment approval gate (`oid` + timestamp)** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:24-26` (`D-03`)<br>`docs/plans/trycompai-crm-harvest-backlog-cc1.md:169` | Moving an `AgentVersion` from `DRAFT` to `DEPLOYED` requires an explicit human approval action authenticated by a verified Entra user JWT (`Caller.User`, never `Caller.Service` and never a hardcoded `"system"` actor). Persist `approved_by_oid` (from `SecurityUtils.getCurrentUser()`), `approved_at`, `approval_note`, and an immutable audit event in `ai.agent_audit_event` (`backend/services/ai-service/src/main/resources/db/migration/V4__agent_run_ledger.sql:47-56`). Every new version requires a fresh approval; deploying `v(n+1)` supersedes `v(n)` atomically and supports immediate pause/rollback to a previously approved version. |
| **4. Typed, idempotent, non-destructive actions permission-checked against deployer** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:27-31` (`D-04`, `D-05`)<br>`docs/plans/trycompai-crm-harvest-backlog-cc1.md:170` | Every executable action is a typed tool registered in an allowlist (e.g., draft note, create follow-up task, suggest field update, queue outreach draft). Actions MUST be: (a) idempotent by `(run_id, step_seq, idempotency_key)`, (b) non-destructive (no hard deletes, no unapproved quote/order/contract finalization, no bypassing approval workflows), and (c) permission-checked against the deployer's Entra roles + effective permission snapshot recorded at deployment (no privilege escalation beyond the human deployer; fail closed if deployer role is revoked or insufficient). |
| **5. Per-agent entity/field read/write scope + run ledger traceability** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:32-35` (`D-06`)<br>`docs/plans/trycompai-crm-harvest-backlog-cc1.md:171-172` | Enforce an explicit per-agent entity & field allowlist (e.g., `Organization.industry` read-only, `Activity.note` append-only) before prompt assembly and before every tool write; deny unlisted entities/fields with an audited policy refusal (`ai.agent_action` + `ai.agent_audit_event` in `backend/services/ai-service/src/main/resources/db/migration/V4__agent_run_ledger.sql:27-56`). Link every run in `ai.agent_run` (`backend/services/ai-service/src/main/java/com/opencrm/ai/ledger/AgentLedgerService.java:16-84`) to `(agent_definition_id, agent_version_id, trigger_kind, trigger_ref, deployer_oid)`. |

### Cross-Cutting Guardrails Required Before Any Future Implementation PR
1. **Default-off runtime flag:** Mirror `backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:17-38` (`enabled = false`, explicit `enabledTenants` allowlist) so Team Agents remain inert in every environment until explicitly opted in.
2. **Entra baseline security (`ADR-016`):** Register route authorization exclusively via `OpenCrmSecurityCustomizer` (as in `backend/services/ai-service/src/main/java/com/opencrm/ai/config/AiRoleSecurityConfiguration.java:36-56`), using existing registered Entra app roles unless `drg` explicitly authorizes a new role in `infra/entra/opencrm-identity.json`.
3. **Outbox/inbox event discipline (`ADR-018`):** Any `CRM_EVENT` trigger consumer must use the idempotent inbox pattern and never send directly via raw Kafka client calls from domain services.
4. **Non-`CASCADE` Flyway rollback:** Every future `ai-service` migration (`V6__...`) must ship with a paired single-transaction non-`CASCADE` manual rollback script and Docker PostgreSQL 16 rollback/re-migrate integration test.

---

## 4. `NEEDS_OWNER (drg only)` Decision Table

All three decisions below are **strictly unresolved** on `4f886c1a`. No worker or architect may invent answers or begin implementation before `drg` records an explicit ruling.

| # | Decision Topic | Unresolved Question for `drg` | Candidate Options (Informational Only — NOT Chosen) | Blocks |
| --- | --- | --- | --- | --- |
| **1** | **Phase 4 Gate (`ADR-034` Status)** | Should [ADR-034](../adr/ADR-034-team-agent-definitions-and-deployment-gate.md) be **Accepted** (as written), **Amended**, or **Rejected / Deferred**? | - Accept `ADR-034` (`D-01`–`D-06`) and authorize Phase 4 implementation.<br>- Amend scope (e.g., ship `MANUAL` + `CRM_EVENT` triggers first, defer `WEBHOOK`/`SCHEDULE`).<br>- Keep `Proposed` / defer indefinitely. | All `DRG-525` (`BC-12-15`) schema, backend, and UI work. |
| **2** | **Deployer Entra Roles & Approval Separation** | Which registered Entra app roles may **author drafts**, **approve/deploy versions**, and must the approver be distinct from the draft author (four-eyes / maker-checker)? | - `Admin` only for deployment approval (matches `backend/services/ai-service/src/main/java/com/opencrm/ai/config/AiRoleSecurityConfiguration.java:48-49` selling-profile write rule).<br>- `Admin` or `DealDesk`/`SalesVP` for commercial agents, with mandatory `approverOid != authorOid` separation.<br>- `Admin`-only approval with `CPQ.User`/`DealDesk`/`SalesVP` allowed to author `DRAFT` versions. | `AiRoleSecurityConfiguration` rules, `AgentDeploymentApproval` service checks, and `SecurityBaselineFitnessTest`. |
| **3** | **Execution Budget, Webhook Signing Policy & Tenant Opt-In Flag** | What are the hard per-run/per-day cost & step caps, inbound `WEBHOOK` authentication/replay policy, and runtime tenant opt-in configuration property name? | - Per-run token/step ceiling + daily tenant USD/token budget enforced via `AgentLedgerService` (`backend/services/ai-service/src/main/java/com/opencrm/ai/ledger/AgentLedgerService.java:16-84`).<br>- HMAC-SHA256 webhook signature header + timestamp replay window + Key Vault/secret-store per-agent secret (never committed in YAML/DB plaintext).<br>- Global default-off property (e.g., `opencrm.ai.team-agents.enabled=false` + `enabled-tenants` allowlist, mirroring `backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:17-18`). | `TeamAgentProperties`, webhook ingress controller security design, and `AgentTask` budget enforcement (`backend/services/ai-service/src/main/java/com/opencrm/ai/task/AgentTask.java:45-46`). |

---

## 5. Honest Disclosures & Known Gaps

- **Zero code, schema, ADR, or config changes:** Per `DEC-036` and `ADR-034`, this brief writes no Java, SQL, TypeScript, YAML, or ADR status changes. `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:3` remains `Proposed on 2026-10-15. Not accepted. Phase 4.`
- **Standing holds untouched:** `approvals.legacy-local-read-enabled`, `opencrm.jev.*.enabled`, `opencrm.pricing.ramp.enabled`, `opencrm.saga.enabled`, and `EnrichmentProperties.enabled=false` remain untouched on `4f886c1a`.
- **Notion MCP unavailable (`HTTP 401`):** External Notion product docs could not be queried in this environment; all requirements and citations are grounded strictly in committed repository files on `4f886c1a`.
- **GitNexus status (`GITNEXUS_ABSENT`):** `.gitnexus/` is absent in this isolated worker worktree; all file references were verified directly against `git show 4f886c1a:<path>` via programmatic line-range checks.

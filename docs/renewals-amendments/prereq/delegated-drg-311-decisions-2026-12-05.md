# DRG-311 delegated decisions — calculation trace capture and replay (2026-12-05)

**Story:** [DRG-311](https://linear.app/drgamtd-workspace/issue/DRG-311) [BC-20-03] Calculation trace capture and replay.
**Status of every decision below: recommended, pending owner confirmation.** The owner has not pre-approved any of
them. Each one is implemented in the DRG-311 pull request so it can be reviewed against running code, and each can be
changed without a data migration unless the row says otherwise.

Boundaries kept from the DRG-564 records
([decision brief](story-drg-564-continuation-pricing-audit-decision-brief.md),
[audit trail note](story-drg-564-policy-decision-audit-trail.md)): this is the pricing-service execute-path evidence
store only. It is not the continuation PolicyDecision body (OQ-564-1, OQ-564-8): `rules_fired` stays unassigned and
`waterfall_trace` keeps its current meaning.

## Where the trace lives

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D1 Storage | (a) rewrite `waterfall_trace` as compressed bytes; (b) new nullable columns on `pricing_audit_log` (V18); (c) a new trace table | **(b)** `calculation_trace BYTEA` plus `config_hash`, `price_book_version`, `procedure_version`, `trace_encoding`, `trace_status`, `trace_uncompressed_bytes`, `trace_sha256` | (a) breaks margin replay, which selects rows in SQL by the `{"margin":` text prefix of `waterfall_trace` (DRG-438), and changes what existing tests assert about that column. (c) adds a join for one row per execute. Additive nullable columns leave every old row valid and are dropped by a documented rollback script. |
| D2 Legacy text columns | stop writing `waterfall_trace` on new rows, or keep writing it | **Keep writing it** | Margin replay and the explain fallback read it. Cost: new rows store the waterfall twice (once as text, once inside the compressed trace). Stopping it is a follow-up once margin replay reads the trace. |

## AC3 — bounded and compressed

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D3 Compression format | gzip; zstd/LZ4 (new dependency); PostgreSQL TOAST only | **gzip** (`java.util.zip`), encoding label `gzip+json/v1` | No new dependency; readable by any tool (`gunzip`); JSON keeps the trace inspectable. The label lets a later format coexist. |
| D4 Size cap | fixed; configurable | **Configurable** `opencrm.pricing.trace.max-compressed-bytes`, default **256 KiB**, allowed 4 KiB to 1 MiB; schema backstop `octet_length(calculation_trace) <= 1 MiB` | 256 KiB of gzip covers multi-hundred-line ramp quotes with room; the hard 1 MiB check keeps one audit row from growing without limit even if the setting is wrong. |
| D5 Overflow behaviour | fail the pricing; drop the trace; keep a header | **Keep a header-only trace** (versions, configHash, instant), `trace_status = OVERFLOW`, `trace_uncompressed_bytes` and `trace_sha256` of the full trace kept, a `TRACE_OVERFLOW` warning logged. Pricing succeeds. Replay answers 422 `TRACE_NOT_REPLAYABLE`. | Failing a customer's pricing for an evidence-size limit is worse than an unreplayable row; the digest still proves what the dropped body was if it is reproduced elsewhere. |
| D6 Read compatibility | migrate old rows; read both | **Read both**: explain uses the compressed trace when `trace_status = CAPTURED` and falls back to `waterfall_trace` / `output_snapshot` otherwise (old rows, overflow, unreadable trace). No backfill. | Old rows never had the replay inputs, so a backfill could not make them replayable. |

## AC1 — what the trace records

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D7 configHash source | add a field to `PricingContext`; pass it beside the context | **Beside the context**: a new `execute(context, priceCheck, contractedPrices, configurationHash)` overload; PriceLines passes `configurationHash`; `/execute` and simulate record null | `PricingContext` is the Drools fact and the margin-replay equality key; a new field there would change both. The hash labels the trace and never changes a price. |
| D8 Price book version (none exists yet) | wait for BC-18; record the id only; id plus content digest | **`pricebook:<priceBookId\|none>:sha256:<hex>`** over the resolved entries (product, matched, list, floor, currency) in product order | The resolve API returns a price book id but no version. A digest of what was actually used makes two traces comparable today; when the price book service publishes a version, the label can carry it. |
| D9 Procedure version (none exists for `/execute`) | `PricingProcedure.versionNumber`; rule set id and version; plus rules digest | **`ruleset:<id>:v<ruleSetVersion>:sha256:<hex>`** over the active rules (id, type, priority, content, condition group, action set, conflict policy, explanation code), or `ruleset:none` | `PricingProcedure` / `WaterfallExecutor` is not called by `/execute` yet, so its version would describe a pipeline that did not run. The rule set is what ran; `rule_set_version` alone does not change when a rule's content is edited, so the digest is needed. |
| D10 Context and steps | input snapshot only; full inputs and result | **Full**: the context as priced, the price book resolution, the contracted prices, and the whole `PricingResult` (every line, every `WaterfallStep`, metrics, approval) | These are exactly the inputs replay substitutes and the outputs it compares. |

## AC2 — replay

| Fork | Options | Taken | Why |
| --- | --- | --- | --- |
| D11 What counts as "identical PriceElements" | numeric equality; exact JSON; byte-identical output | **Exact JSON tree per element, decimals compared with value and scale** (`10.5` is not `10.50`). Elements: each `lineResults[i]`, each `waterfall.steps[i]`, the waterfall totals, and every other result field. `executionTimeMs` is excluded. | `/execute` output is byte-stable for the same inputs (DRG-943), so scale differences mean the calculation changed. Per-element comparison lets a mismatch name what differs (`lineResults[0]`, `waterfall.steps[3]`, ...) with both values. `PriceElement` (the procedure engine record) is not what `/execute` produces; the line results and waterfall steps are its `/execute` equivalent. |
| D12 Replay fidelity | substitute every dependency; substitute external ones only | **Substitute the external and time-dependent inputs**: recorded price book resolution, recorded contracted prices, clock pinned to the recorded instant and zone. Customer, catalog products and rules are read as they are now; the report carries the recorded and the current procedure version so a rules change is visible. | Recording customers, products and full rule bodies per execution multiplies the trace size; rules are already identified by D9. A MISMATCH with differing procedure versions points at the rules; equal versions point at catalog or customer data. Full substitution is a follow-up if the owner wants replay to reproduce prices after rule edits rather than detect them. |
| D13 Replay side effects | write a replay audit row; write nothing | **Write nothing**: replay runs with audit persistence off inside a read-only transaction, skips the resolved-price check, and does not call the price book service | A replay must never look like a live pricing (no new `pricing_audit_log` row, so the quote's latest waterfall and margin replay candidates are unchanged). The result is returned to the caller only. |
| D14 Replay interface and auth | internal `/internal/**` with `Internal.Invoke`; admin API | **`POST /api/v1/pricing/traces/{auditId}/replay`, ADR-016 `Admin` only** (security customizer, like cost basis and price optimization); `dev` mode permits everything as for all APIs. MATCH and MISMATCH are both 200; no trace 422 `TRACE_NOT_CAPTURED`; header-only 422 `TRACE_NOT_REPLAYABLE`; unknown id 404. | It is a diagnostic tool for engineers and finance admins, and it re-runs over Finance-derived inputs, so it follows the existing `Admin` precedent. No service caller needs it. |
| D15 TraceCaptured event | publish `TraceCaptured`; none | **None** | No acceptance criterion requires it, and a new event contract is a separate registry change. The story lists it under "Realizes"; it can follow in its own change. |

## Open for the owner

1. Confirm or change D4 (256 KiB default) and D5 (header-only overflow instead of failing pricing).
2. Confirm D12: detect drift in customer, catalog and rules (current choice) versus fully reproduce prices after
   such edits (would also record those inputs in the trace).
3. Confirm D14 role (`Admin`).
4. Retention of `calculation_trace` is not decided here (same as the rest of `pricing_audit_log`).

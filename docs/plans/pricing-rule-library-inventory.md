# Legacy pricing rule inventory

This inventory covers the eleven system definitions in `rs-default-001`, effective January 1, 2026. It records functional stewardship for the pilot. These team assignments are proposed and do not grant permissions or establish a signed business approval. All eleven rows were created by `system`.

The source definitions are [V2](../../backend/services/pricing-service/src/main/resources/db/migration/V2__seed_default_rules.sql) and [V3](../../backend/services/pricing-service/src/main/resources/db/migration/V3__seed_metric_gated_policy_rules.sql). The catalog also recognizes the exact [V7 import header](../../backend/services/pricing-service/src/main/resources/db/migration/V7__add_managed_seed_rule_imports.sql) and [V8 optional-input guards](../../backend/services/pricing-service/src/main/resources/db/migration/V8__guard_managed_seed_optional_inputs.sql). Only line endings are normalized. Custom edits retain their stored conditions and have no inferred stage, owner, scope, or effect.

“Any” covers new sales, renewals, amendments and expansions in the pilot. Eligibility still depends on the inputs in each row. “Line” requires `opencrm.pricing.line-rules.enabled=true` and excludes scheduled lines. The default is off. “Quote” indicates a quote-level predicate. Eligibility and ready counts cannot establish whether a particular quote matched. The impact API reports set-level execution totals.

| Template | Owner | Stage | Eligible quotes | Required facts and effect |
| --- | --- | --- | --- | --- |
| rule-001 · Named Seat Volume Discount | Pricing Operations | Line | Any | SAAS_SEAT_NAMED, list price, quantity and term ≥ 12 months. Discount 7% from 100, 12% from 500, 18% from 1,000. |
| rule-002 · Usage Overage Charge | Pricing Operations | Quote | Any | Actual units above included units. Multiply the excess by the supplied overage rate. |
| rule-003 · Perpetual Maintenance Price | Pricing Operations | Line | Any | ONPREM_PERPETUAL list price. Record 22% maintenance and STANDARD tier. |
| rule-004 · Core License Pack Floor | Pricing Operations | Line | Any | ONPREM_CORE and positive core count. Round billable cores up to a multiple of 16. |
| rule-005 · Perpetual to SaaS Migration Credit | Pricing Operations | Quote | Any | Perpetual entitlement, active migration program and perpetual book value. Record a 30% credit. |
| rule-006 · Route Approval for Margin Exception | Deal Desk | Quote | Any | Base price, final price and estimated margin below 35%. Set approval pending with Deal Desk. |
| rule-007 · Amendment Proration | Revenue Operations | Quote | Amendment only | Disabled by [V9](../../backend/services/pricing-service/src/main/resources/db/migration/V9__disable_unedited_system_amendment_proration.sql). Historical formula multiplied delta by remaining days over positive full-term days and copied the co-term date. Keep disabled. |
| rule-008 · Renewal Uplift and Retention Offer | Revenue Operations | Quote | Renewal only | Customer present. Apply 8% uplift or 3% with a 12-month price protection offer for churn score above 70. |
| rule-009 · TCV-based Pricing Tiers | Pricing Operations | Quote | Any | Base price, no final price, TCV present. Multiply by 1.10 from 500,000, 1.15 from 2 million, 1.20 from 5 million, otherwise 1.00. |
| rule-010 · ACV-based Minimum Commitment | Pricing Operations | Quote | Any | Final price and ACV. Raise price to 50,000 when ACV is below 50,000 or to 100,000 when ACV is 50,000 to under 100,000. |
| rule-011 · Churn Risk Adjustment | Revenue Operations | Quote | New sale, amendment or expansion | Final price and customer churn score. Reduce 5% above 70, 3% above 50 through 70, otherwise no reduction. |

The library accepts `q`, `ruleSetId`, `status`, `ruleType`, `readiness`, `applicability`, `owner` and `effectiveDate`. Scope filters use reviewed product, stage and deal-type labels. Set dates are inclusive. Without an explicit date, the list also displays expired and future sets with their blockers. With an explicit date, only in-window sets appear. Set counts describe all non-deleted members. Distinct-set counts describe the entire filtered result before pagination.

The default seed has eleven rules, ten active, seven ready. Five of eight active PRICING rows are ready. Enabling the existing line stage in an isolated test raises the ready counts to ten overall and eight PRICING rows. This library does not activate rules, publish managed policies, or change the pricing engine.

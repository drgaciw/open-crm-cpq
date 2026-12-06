# DRG-971 AC2: fill option groups below their minimum (decision brief)

Status: Proposed
Owner decision: _blank, for drg_
Filed by a Claude Code session at drg's request (2026-12-06). This is not an owner decision or approval.
Issue: DRG-971 (DRG-427b), AC2. AC1 (REQUIRES targets) ships in the same stack as code. No code for AC2.

## 1. Why this is a brief and not code

AC2 asks ApplyDefaults to fill option groups that are below their minimum, using the group's default options. That
depends on decision D2 in the DRG-426 brief (PR #1261, `docs/plans/drg-426-constraint-model-and-solver-decision-brief.md`),
which is still undecided. DRG-971 says: if D2 is open, ship AC1 and leave AC2 as a brief.

## 2. What exists

- `ProductOptionGroup.minSelections` (default 0), `maxSelections` and `selectionType` live in product-service
  (`backend/services/product-service/src/main/java/com/opencrm/product/option/ProductOptionGroup.java:30-41`).
- `ProductOption.defaultOption` marks the default options of a group (`ProductOption.java:46`).
- product-service serves groups at `GET /api/v1/product-options/groups/product/{productId}`
  (`ProductOptionController.java:36`), with `minSelections` on `ProductOptionGroupDto`.
- configuration-engine reads product-service only through the product rules client
  (`ProductConfigurationRuleClient`). It has no group or option-default data, and a session selection key does not
  name a group.
- Whether the groups response also carries each option's `defaultOption` flag, and its tenant scoping, were not
  checked in this brief.

## 3. Options

| | Option | Cost | Risk |
|---|---|---|---|
| A | New read edge: configuration-engine calls the product-service groups route, then adds default options until `minSelections` is met | New client, timeout and failure policy; a tenant check on the product-service side must hold | A second cross-service call per ApplyDefaults. Needs a stated behaviour when product-service is down (skip and report, never fail the call) |
| B | Carry group min and default flags in the existing rules response (extend `ProductConfigurationRuleDto` or a sibling field) | Changes product-service, which this lane may not touch; a contract change | Mixes two concerns in one payload; cache keys in configuration-engine would need to cover it |
| C | A `CARDINALITY` rule type (D2(a) in #1261) | New rule type, product-service migration, evaluation change | A second place that defines the same limit as `ProductOptionGroup`; two sources can drift |
| D | Do not fill group minimums. Keep reporting them as violations only | None | The seller fills them by hand. AC2 is dropped |

## 4. Recommendation

**A, behind the D2(b) decision in #1261**, as its own story, because it is the only option that keeps one source of
truth for the limit and needs no new rule type. If the owner prefers not to add a cross-service edge, **D** is the safe
default until D2 is decided. B and C are not recommended: B edits a service outside this story, C duplicates the limit.

Whatever is chosen, the filling should follow AC1's rules: add only options that do not violate EXCLUDES or an unmet
REQUIRES/VALIDATES, in a fixed order (group id, then option id), under the same pass cap, mark each fill in the
defaulted-selections marker with its own source (a new `GROUP_MINIMUM` value next to `DEFAULT` and `REQUIRED`), and
report skips and truncation the same way. It would add no migration if the source stays encoded in the option key.

## 5. What blocks

1. D2 in #1261 is undecided (owner). #1261 is still an open PR.
2. Options A and B touch or call product-service, which DRG-971 excludes.
3. Option A needs the product-service groups route to be tenant-scoped (a cross-tenant 404 test there); not verified here.
4. If a new endpoint is added in configuration-engine, drg's roles-only ruling (2026-12-06) applies: role gates and
   cross-tenant tests, no owner scoping.

## 6. Open for the owner

1. Is group-minimum filling in scope at all (A, B, C or D)?
2. If A: what should ApplyDefaults do when product-service is unreachable (skip and report, or fail)?
3. If A or B: which group data is needed, `minSelections` only, or also `maxSelections` and `selectionType`?

## 7. Not verified

- The product-service response shape for options (default flag) and its tenant checks.
- Whether the Notion design pages for BC-02-04 define group minimums differently.
- The GitNexus index is stale; findings come from reading source on this branch.

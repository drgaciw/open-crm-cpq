# DRG-426 — BC-02-03 constraint model and solver — Decision brief

**Status:** Proposed
**Story:** DRG-426 ([BC-02-03] Constraint model and solver). **Parent:** DRG-282 (EPIC BC-02 Configuration).
**Related to:** DRG-314 (BC-18-01 model version aggregate, brief Proposed); Linear has a relatedTo link, not a dependency.
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `f09e2e22`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Why this is a brief, not code

The acceptance criteria are:

1. The solver handles 500-rule models under 200 ms per selection.
2. ExplainViolation returns the rule(s) causing a conflict in seller language.
3. Rule sets are loaded by version from BC-18.

The story title also asks for a `ConstraintModel` supporting requires, excludes, cardinality and attribute-range rules.

A solver already exists, so this is a partial-delivery story, and the remaining gaps each need an owner decision.

| Item | State on `main` | Evidence |
|---|---|---|
| requires / excludes | Built | `ProductRuleEvaluationCore.java` `evaluateRequires`, `evaluateExcludes`; `ConstraintSolver.evaluate` |
| soft recommends, default, validates | Built | same file; rule types are `REQUIRES, EXCLUDES, RECOMMENDS, DEFAULT, VALIDATES` (`ConfigRuleType.java`) |
| attribute match | Built, narrow | `matchesAttrExpression`: `attr:k=v`, `attr:k!=v`, `attr:k in:a,b` only. No numeric range. |
| cardinality | Not built | No `CARDINALITY` rule type in product-service. `ConstraintSolver.availableOptionIds` javadoc says option-group min/max lives in product-service and is not reachable from configuration-engine (DRG-425 record). |
| attribute-range | Not built | Expression dialect has no `<`, `>` or between. |
| ConstraintModel type | Not built | `model/ConfigurationModel` is a `(productId, schemaVersion, compiledAt)` record, compiled and cached (`ConfigurationModelCompiler`, `ConfigurationModelCache`, event-invalidated), but it holds no rules; `schemaVersion` is the string `"product-<id>-v1"` (`ConfigurationModelCompiler.java`).  |
| AC1 500 rules < 200 ms | Unproven | `ConstraintSolverTest` has no size or timing test. Evaluation is a linear pass over the rules per selected product, but rules are fetched per product over REST with a 30 s TTL cache (`ProductConfigurationRuleClient`), so a cold call is network-bound. |
| AC2 ExplainViolation | Partly | `ConfigurationViolation` carries `ruleId`, `ruleType`, `description` (the rule's `errorMessage`, else a generated English line naming product ids) and `remediation`. There is no operation named ExplainViolation. The fallback text names numeric product ids, not product names, so it is not seller language. |
| AC3 versioned rule sets | Not possible | BC-18 has not landed (DRG-314 brief). `ConfigurationModel.schemaVersion` is a stand-in, as the DRG-314 brief rules out. The rule client always reads the live rules of a product. |

## 2. Decisions needed

| # | Decision | Options | Recommendation | Why |
|---|---|---|---|---|
| D1 | AC3 and BC-18 | (a) wait for DRG-314 to be decided and landed, then load `RULE_SET` versions; (b) ship AC1 and AC2 now and leave AC3 open, with the live rules as a stated interim; (c) drop AC3 | **(b)**, AC3 open | DRG-314 lists `RULE_SET` as an artefact type, so the home exists on paper. Inventing a local version here is the stand-in DRG-314 rules out. |
| D2 | Cardinality | (a) add a `CARDINALITY` rule type (min/max over a target group) in product-service, and evaluate it in `ProductRuleEvaluationCore`; (b) read `ProductOptionGroup` min/max from product-service; (c) drop cardinality from this story | **(b)** if the owner wants it | Option-group min/max already exists in product-service. (b) needs a new cross-service edge from configuration-engine, so make it a separate story, or carry group min/max in the existing rules API. (a) adds a rule type and a product-service migration, which is a second place that defines the same limit. |
| D3 | Attribute-range | (a) extend the `attr:` dialect with numeric `>=`, `<=`, `between:`; (b) wait for a general expression decision; (c) drop it | **(a), numeric comparisons only** | It stays in the existing constrained dialect. The owner should also fix the behaviour for non-numeric values, missing attribute keys and inclusive bounds (is `>=` inclusive, does a missing key fail or skip the rule).  Anything beyond comparisons (functions, boolean combinators, property navigation) is full SpEL, which AGENT.md holds, or a second rules engine, which is also held. The PR must not go there. |
| D4 | ExplainViolation shape | (a) a thin operation over the existing violation list that adds product names and a one-line sentence per rule; (b) a new endpoint; (c) additive fields on the current validate response only | **(c)**, additive, no new endpoint | No new route, so no new tenant surface. If (b) is chosen, it needs a cross-tenant negative test. Under drg's roles-only ruling (2026-12-06), any endpoint added under D4(b) gets role gates and cross-tenant tests, with no owner scoping. Product names need a product-service read, and `ConfigurationViolation` lives in `libs/common`, so the owner should fix the name source first, before any field is added to it. Source of the roles-only ruling: Linear comment on DRG-953 (2026-12-06), recording drg's "option a, roles only" (relayed by the hub; not re-read by this session). |
| D5 | AC1 evidence | (a) unit benchmark with an in-memory rule source (500 rules, assertion under 200 ms, generous bound for shared CI hosts); (b) also measure the cold REST path | **(a)**, with the cold path stated as not measured | A timing assertion on a shared CI host can flake. The test should assert a loose bound and print the measured time. |
| D6 | `ConstraintModel` | (a) introduce a real compiled model (rules indexed by product id) in `model/`; (b) keep `ConfigurationModel` as is | **(b)** by default; (a) only if D2 or D3 land | Indexing is the only way a 500-rule model gets cheaper than a scan. It is not needed to meet AC1 as measured at this size. |

## 3. What DRG-426 would deliver under the recommendations

- D4(c): additive explanation fields on the existing violation, with a seller-language sentence per rule and product
  names instead of ids. No new route, no migration.
- D3(a): numeric comparison operators in `matchesAttrExpression`, with unit tests.
- D2(b) only if the owner asks for cardinality, plus the product-service read it needs.
- D5(a): a 500-rule benchmark test.
- AC3 stays open (D1(b)).
- Next free configuration-engine migration is `V1_8`. Nothing above needs one.

## 4. Holds checked

- **Full SpEL (AGENT.md holds line) and a second rules engine:** AGENT.md lists "full SpEL" and "Kafka S2B-9" as holds; it does not use the words "second rules engine". That phrase is in `docs/plans/deal-desk-reuse-gap-analysis.md:105` and `docs/plans/jev-requirement-implementation-rubric.md`. [ADR-012](../adr/ADR-012-rules-engine-port-abstraction.md) (Accepted) governs this area and states it does not un-hold full SpEL/OpenL rollout, the full S2B-8 `ConstraintSolver` or Kafka S2B-9; the recommendations here stay inside it. Not triggered by the recommendations, provided D3 stays at numeric
  comparisons. `backend/libs/rules-engine` (OpenL) exists but is not used by configuration-engine, and this brief does
  not propose using it. Any expression beyond comparisons must come back to the owner.
- Not touched: asset holds, dual-read, NgRx, Activities API.

## 5. Open for the owner

1. D1: may AC1 and AC2 ship with AC3 open until DRG-314 lands? If so, split AC3 into a follow-up story so DRG-426 can close.
2. D2: is cardinality in scope here, and if so, read from the option group (recommended) or a new rule type?
3. D3: are numeric comparisons the whole of "attribute-range"?
4. D4: additive fields on the validate response, or a new ExplainViolation endpoint? Where do product names come from?
5. D5/D6: is a 500-rule benchmark at unit level enough for AC1?

## 6. Not verified

- The GitNexus index is stale (graph DB locked by another process during this session), so the findings come from
  reading source on `f09e2e22`, not from graph queries. No impact analysis was run, because no symbol was edited.
- AC1 was not measured. No benchmark was run.
- The Notion design pages for BC-02 and BC-02-03 were not read, so "ConstraintModel", "cardinality" and
  "attribute-range" may be defined more precisely there.
- Whether product-service exposes option-group min/max over REST was not checked.

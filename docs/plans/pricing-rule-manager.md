# Pricing rule manager · pilot contract

The existing rules catalog remains readable. Managed versions are tenant-specific snapshots of line pricing policy, not a new general-purpose rule language. No production activation is implied. Keep `opencrm.pricing.line-rules.enabled` false by default. Test with isolated data. Never auto-convert or re-enable legacy DRL.

## Managed model

JSON uses these Java records (`com.opencrm.pricing.managed`, ISO local dates, decimals as numbers). Lists are ordered; optional fields may be absent or null.

- `PolicyDefinition(String key, String name, LocalDate effectiveDate, LocalDate expirationDate, String region, String segment, String dealType, List<Decision> rules)`; key is a policy family. Start inclusive, end exclusive. Optional scope values null for wildcard.
- `Decision(String key, String name, int priority, String explanationCode, String lineItemType, int minimumMonths, List<Tier> tiers, BigDecimal floor, BigDecimal ceiling, String conflictPolicy, Condition condition)`; larger priority first, EXCLUSIVE or STACK. `Tier(int minimumQuantity, String action, BigDecimal value)`; PERCENT_OFF uses percentage points (12 means 12%), FIXED_OFF, OVERRIDE, SURCHARGE are per unit, GRADUATED uses marginal unit prices. Default example: SAAS_SEAT_NAMED, 12 months, 100/7, 500/12, 1000/18; DISC_VOLUME_NAMED_SEAT.
- `Condition(String operator, String field, String value, List<Condition> children)` optional nested ALL/ANY, leaves EQ with field PRODUCT, REGION, SEGMENT or DEAL_TYPE.
- `PolicyRevision(long id, int version, String status, PolicyDefinition definition, String digest, String author, String approver, List<String> actions)`; DRAFT, SUBMITTED, APPROVED, PUBLISHED, SUPERSEDED. Actions are allowed lowercase endpoint names.

## HTTP · under /api/v1/rule-sets/managed

Use existing CRM response envelope conventions. Management requires authenticated tenant and human roles. Never take identity or author from request bodies.

- GET root → `PolicyRevision[]` including history; POST root accepts `PolicyDefinition` → new draft revision (also clone/edit and prepare rollback). Revisions are immutable; a new draft invalidates previous pending approvals for the same key.
- POST `/{id}/submit`, `/{id}/approve`, `/{id}/publish` → updated revision. `{digest}` required. Rollback = clone a previous snapshot via POST root, compare and re-approve, never edit history.
- POST `/{id}/compare` with `{digest, contexts: PricingContext[]}` → `{results: [{baseline?: PricingResult, candidate?: PricingResult, delta?: number, currency: string, error?: string}], totals: Record<string, number>, liveEnabled: boolean}`. Delta = candidate minus baseline extended lines per currency. No audit or quote writes; never submit a draft ID to ordinary execute. Use a fresh successful comparison before submitting.

## Internal seams

- `PolicyCompiler` Spring component owns PolicyDefinition, Decision, Tier, Condition. `String compile(PolicyDefinition definition)` validates and emits safe deterministic Drools code; `String digest(PolicyDefinition definition)` includes compiler version and complete definition. `void apply(PolicyDefinition definition, int version, PricingContext context, String segment, List<PricingLineResult> eligibleLines, RulesEngine engine)` uses generated DRL and updates eligible lines, metadata `policyKey`, `policyVersion`, `policyRule`, `policyTier`, `policyBefore`, `policyAfter`, `policySkipReason` and explanation codes.
- `PolicyRegistry` Spring service owns PolicyRevision and lifecycle, uses PolicyCompiler; `PolicyRevision candidate(long id, String digest)` enforces tenant and authorized preview access; `Optional<PolicyRevision> resolve(LocalDate date, String region, String segment, String dealType)` returns scoped published snapshot or empty when no managed tenant is configured. `boolean liveEnabled()` checks tenant allowlist `opencrm.pricing.managed.tenants` (comma-separated, empty by default) and line stage. Publish requires both. No public release bypass.
- `PricingExecutionService` owns comparison and runtime integration. Select one managed snapshot per calculation. In its scope it replaces legacy line discounts; do not compound with the seeded seat rule. Exclude contracts, schedules, pooled lines and previously adjusted prices. Preserve ordinary legacy execution outside scope.

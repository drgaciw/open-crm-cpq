# DRG-425 / BC-02-02 — delegated decisions (2026-12-05)

Story: [BC-02-02] Select and deselect options with real-time validation (SelectOption, DeselectOption,
ListAvailableOptions). Implementation: configuration-engine only, backend only (frontend hold: no NgRx).

**Status of every fork below: recommended, pending owner confirmation.** The owner has not pre-approved any of
them. Each one is small to reverse before the PR merges.

| # | Fork | Option taken | Alternatives | Why |
|---|------|--------------|--------------|-----|
| 1 | Where the verdict goes | Additive fields on the existing `POST /{id}/selections` and `DELETE /{id}/selections/{optionKey}` responses: `openViolations` and `availableOptionIds` (already on GET) plus new `newlyAvailableOptionIds` and `newlyUnavailableOptionIds`. | A new `/verdict` endpoint or a separate `ValidationVerdict` DTO. | No new endpoint and no breaking change. `ConfigurationSessionDto` is `NON_NULL`, so GET and the other endpoints don't change. crm-service's `HttpConfigurationSessionStarter` ignores unknown fields. |
| 2 | What "newly unavailable" means | Options offered before the change but not after it. An option that left the list only because it is now selected doesn't count. | A plain set difference, which would list the option just selected. | The seller wants to know what the change **ruled out**. The option they just picked is not ruled out. |
| 3 | Cardinality reachable from CE | Implemented what CE can see: a product is selected at most once per session, and an option key holds one value (selecting again replaces it). **Gap:** option-group `minSelections` / `maxSelections` / `SelectionType` exist only in product-service (`ProductOptionGroup`). CE has no client for them, and the rules API (`/api/v1/configuration/rules/product/{id}`) doesn't carry them. | Add a product-service call or a new schema now. | The brief rules out a cross-service call or a new schema in this story. Follow-up: expose option groups to CE (the rules API or a catalog snapshot), then enforce `max` in `availableOptionIds` and `min` as a violation. |
| 4 | Compatibility in ListAvailableOptions | A candidate is also hidden when **its own** active EXCLUDES rule targets a product that is already selected. | Only the selected products' EXCLUDES (the DRG-424 behaviour). | product-service stores EXCLUDES one way only. Without this, the list offers an option that `evaluate` would immediately reject with a hard EXCLUDES violation. Cost: one cached rule read per candidate (`ProductConfigurationRuleClient` TTL cache). |
| 5 | One event or two | One contract, `OptionSelected` v1 on `cpq.configuration.option.selected`, with `action` = `SELECTED` or `DESELECTED`. | Separate `OptionSelected` and `OptionDeselected` contracts. | The AC names only OptionSelected. One registry entry keeps the change to the shared, CRITICAL-rated `EventContractRegistry` minimal. It also gives one emission point, which is what `EventContractFitnessTest` requires. Splitting later is a v2/new-topic change, so decide before merge. |
| 6 | When the event fires | Only when the selection map actually changed. Selecting the same value again, or deselecting a key that isn't selected, writes no event (the response still carries the verdict). Replacing a value carries `previousOptionValue`. | Emit on every call. | Matches "one event per actual transition" (as in SubscriptionActivated, PR #1190), so consumers don't see no-op events. |
| 7 | Transaction | The event is written through `OutboxEventPublisher` inside the service's `@Transactional` select/deselect, so it commits or rolls back with the selection. `OptionSelectedOutboxIntegrationTest` proves this. | An after-commit listener. | Follows the existing SessionStarted, Committed and Frozen pattern (ADR-018). |
| 8 | Registry commit | The contract (topic, payload class, registry entry, KafkaTopicsTest pin) is in its own commit. | Bundle it with the emission. | So the owner can drop or reshape it. Dropping it also means dropping the emission commit: the outbox only accepts registered PUBLISHED contracts. |

## Not covered

- Option-group min/max cardinality (fork 3).
- Bundle-item expansion. A bundle-started session still treats `bundleId` as an opaque subject (DRG-424). The event carries `bundleId` when it is set.
- Any consumer of `OptionSelected`. None exists yet.

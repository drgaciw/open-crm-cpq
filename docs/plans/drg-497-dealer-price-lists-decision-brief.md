# DRG-497 — BC-16-02 dealer price lists — Decision brief

**Status:** Proposed
**Story:** DRG-497 ([BC-16-02] Dealer price lists). **Parent:** DRG-295 (EPIC BC-16 Partner & Channel).
**Siblings:** DRG-496 (BC-16-01 partner onboarding), DRG-498 (BC-16-03 deal registration), DRG-499 (BC-16-04 rebates).
**Depends on:** DRG-314 (BC-18-01 model version aggregate, brief Proposed).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `84e4ed31`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Why this is a brief, not code

The story: "PublishDealerPriceList per tier with effective dates, so that partner pricing is governed."
The acceptance criteria are:

1. GetDealerPrice is used by the BC-03 partner context.
2. Lists are versioned via BC-18.

Neither is met on `main`, and neither can be met by a feature PR alone.

- **AC2 needs BC-18, which has not landed and has no home.** A search of `backend/` finds no `ModelVersion`,
  `VersionTag` or `GetActiveVersion`. The DRG-314 brief (`docs/plans/drg-314-model-version-aggregate-decision-brief.md`)
  is still **Proposed** and waits on G07 for its home service, ingestion path and event. It already records that
  price books have no BC-18 version: `TraceVersions.java:18` says "(BC-18 is not landed)". The local
  `PriceBook.versionNumber` (`PriceBook.java:52-54`) is the same kind of stand-in the DRG-314 brief rules out as BC-18.
  Counting it as AC2 would be implementing around G07.
- **AC1 needs a partner context and a tier, and neither exists.** A search for `dealer`, `PublishDealerPriceList` and
  `GetDealerPrice` finds nothing in `backend/` or `frontend/` (one unrelated hit in `deal-action-error.ts`). The only
  partner traces are `OrganizationType.PARTNER` (`crm-service/.../organization/OrganizationType.java:9`) and
  `WaterfallStepType.PARTNER_ADJUSTMENT` (`pricing-service/.../waterfall/WaterfallStepType.java:12`). There is no
  PartnerAccount, no partner tier and no partner field on a pricing request. PartnerAccount is BC-16-01 (DRG-496,
  Backlog), and ADR-038 explicitly leaves it out of the account-service extraction (`ADR-038:79`). So BC-16 has no
  home service, the same gap DRG-314 has for BC-18.

What `main` does have, and a dealer list could reuse:

- Price books with effective dates (`PriceBook.java:39-43`), a DRAFT/PUBLISHED lifecycle (`PriceBookStatus.java`),
  a local `versionNumber`, and PublishPriceBookVersion (`PriceBookService.java:103-129`, DRG-431 / BC-03-01) that
  makes a version immutable and emits `PriceBookPublished` v1 through the outbox
  (`EventContractRegistry.java:299`).
- Batch resolution on the allowed edge E4, pricing → pricebook, `POST /internal/v1/price-books/resolve-batch`
  (`InternalPriceBookController.java:12-19`, `ADR-017` D-01 table). Its request has only `region` and
  `productExternalIds` (`ResolveBatchRequest.java`).
- pricebook-service does not run Flyway. pricing-service owns the migrations for the price-book tables
  (`pricebook-service/src/main/resources/application.yml:21-24`). Any schema change for dealer lists is therefore a
  pricing-service migration, which AGENT.md lists as a shared file (no stacking).

## 2. Forks for the owner

| Fork | Options | Recommended | Why |
| --- | --- | --- | --- |
| D1 Where a dealer list lives | (a) a `price_book` with a nullable channel-tier discriminator in pricebook-service; (b) a new BC-16 host (service or module) with its own tables; (c) a pricing-service adjustment (tier discount off list, via `PARTNER_ADJUSTMENT`) instead of a list | **(a)**. A dealer list is a price book whose `partner_tier` is set. Publish, effective dates, immutability and the `PriceBookPublished` event are reused. | (b) needs an ADR amending ADR-008 for a new schema (`ADR-008:6`, as ADR-024 did) and a G02 deploy, before BC-16-01 has even placed PartnerAccount. (c) is a discount, not a "price list per tier", and doesn't match "PublishDealerPriceList". |
| D2 Who owns the tier | (i) BC-16-01 (DRG-496) defines PartnerAccount and its tier, and DRG-497 waits; (ii) DRG-497 introduces an open tier key (string, pattern-checked) that DRG-496 later binds to PartnerAccount; (iii) a fixed enum now | **(i) if BC-16 gets a home first; otherwise (ii)**. With (ii) the list stores the key only and does not check that a partner with that tier exists. | Today nothing holds a tier. (iii) would fix the channel model in a pricing story. Either way the owner decides whether DRG-496 is a hard prerequisite. |
| D3 BC-18 dependency (AC2) | (a) wait for DRG-314 to be decided and landed, then register dealer lists as a versioned artefact; (b) ship with the local `versionNumber` as an **explicit interim** and leave AC2 open; (c) drop AC2 from this story | **(a) for AC2, with (b) allowed** if the owner wants AC1 first. Under (b) the PR must say AC2 is not met. | The DRG-314 brief's P2 already lists the artefact types (`CATALOG`, `RULE_SET`, `PRICING_PROCEDURE`, `POLICY`). A price book or dealer list isn't among them, so DRG-314 would also need a `PRICE_BOOK` type, plus a content hash on `PriceBookPublished` if ingestion is event-driven (DRG-314 P1b(ii), P3). |
| D4 How BC-03 reads a dealer price (AC1) | (a) extend the E4 request with an optional `partnerTier` (and an as-of date); pricebook picks the published tier list in effect, else falls back to the standard list; (b) a new internal endpoint on the same edge, e.g. `POST /internal/v1/dealer-prices/resolve-batch`; (c) a new edge from another caller | **(a)**. It keeps the existing caller, auth and path. | ADR-017 D-01 lists edges by caller, callee and **path** (`ADR-017:43`). (a) adds a field, not a path, so it reads as no amendment. (b) adds a path and so likely needs a D-01 table amendment. (c) certainly does. The owner should confirm the reading for (a). Pricing must also get a partner tier from somewhere. The quote → pricing request (E1) has no partner field today, so the quote needs a partner reference, which depends on D2. |
| D5 Event | (a) reuse `PriceBookPublished` v1 and add an optional `partnerTier` field; (b) a new `DealerPriceListPublished` v1 | **(a)**, additive field only. | (b) adds a contract and a topic to the shared `EventContractRegistry` / `KafkaTopics` files. GitNexus rated the registry CRITICAL in DRG-310. An additive optional field is the smaller change, but it still edits a registered payload, so the PR must start its own stack off `main`. |
| D6 Authorization | who may publish a dealer list; who may read dealer prices | Publish: same roles as price-book publish today. Read: internal only (service token on `/internal/v1/**`). A partner-user read path waits for DRG-496 AC2 ("Partner users see only their accounts and price lists"). | Partner-user visibility is DRG-496's AC, not this story's. Every new or extended endpoint gets a cross-tenant negative test (DoD C17/P03). |

## 3. What DRG-497 would deliver once D1–D6 are decided (under the recommendations)

- One pricing-service Flyway migration: a nullable `partner_tier` column on `price_books`, plus an index on
  `(partner_tier, status, effective_date)`. This is a shared file, so the PR starts its own stack off `main`.
- PriceBook create/update accepts `partnerTier`. Publish is unchanged apart from the optional event field. Publishing
  is refused if another published list for the same tier, region and currency has an overlapping effective window
  (rule to confirm with the owner).
- E4 `resolve-batch` accepts optional `partnerTier` and `asOf`. It resolves the tier list in effect, falls back to the
  standard list, and returns which list priced each line.
- pricing-service passes the tier through when the request carries one. The quote side waits for D2/D4.
- Tests: unit tests for resolution and overlap rules, a controller slice test with a cross-tenant negative test, and
  one Testcontainers IT for the migration and resolution. AC2 is added in a follow-up once DRG-314 lands (D3).

## 4. Holds checked

- **R2 price-book list-row delete (AGENT.md):** not triggered. Nothing here adds or changes delete. Deleting a dealer
  list (a price book row) stays out of scope under the hold.
- Not touched: configuration-engine, the asset holds, dual-read, NgRx, SpEL, the second rules engine.

## 5. Open for the owner

1. D1: is a dealer list a tier-tagged price book (recommended), or does BC-16 get its own home first?
2. D2: is DRG-496 (PartnerAccount, tier) a hard prerequisite, or may DRG-497 introduce an open tier key?
3. D3: may AC1 ship before BC-18, with AC2 left open and the local `versionNumber` as a stated interim?
4. D4: does adding a request field to E4 count as an ADR-017 D-01 amendment?
5. D5: extend `PriceBookPublished` v1 additively, or add a new contract?

## 6. Not verified

- The GitNexus index is 78 commits behind and its keyword search is degraded (FTS extension not loaded). The MCP
  `query` for dealer/partner/tier pricing returned nothing. The "no implementation" finding comes from a text search
  of `backend/` and `frontend/` on `84e4ed31`.
- The Notion design pages for BC-16 and BC-16-02 were not read, so a tier model may be defined there.
- No impact analysis was run, because no symbol was edited.

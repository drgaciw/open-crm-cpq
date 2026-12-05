# DRG-494 — Denied-party screening adapter (BC-15-02) — Decision brief

**Status:** Proposed
**Story:** DRG-494 ([BC-15-02]). **Parent:** DRG-296 (EPIC BC-15). **Siblings:** DRG-493 (classification, PR #1241 open), DRG-495 (licence determination).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `327afd47`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg decides.

---

## 1. Why this is a brief, not code

- **No BC-15 home exists.** `backend/services/` has no compliance or screening service, and no ADR places BC-15.
- **No screening provider is chosen.** A provider ACL needs an external vendor or data source (owner choice), and any
  API key is a secret (G05). Outbound network access in an environment is deployment work (G02).
- **The gate is outside this lane.** AC 1 needs quote-service, which other lanes own in this batch, and order
  submission, which has no service: there is no `order-service` module (ADR-024 is Accepted but authorizes no code,
  `ADR-024-order-orchestration-context.md:8`).
- **Accounts have no tenant.** `Organization` has no tenant column (`FactTenantResolver.java:19-20`), and the
  proposal that would add an account-to-tenant link, ADR-036, is Proposed and says no authoritative tenant source
  exists (`ADR-036-account-tenant-ownership.md:36`).

## 2. Acceptance criteria against `main`

A text search of `backend/` for screening, denied-party and sanction terms found no implementation (one unrelated
test comment matched "sanctioned"). The GitNexus index was 78 commits behind and its keyword search was degraded.

| AC | Verdict | Evidence |
| --- | --- | --- |
| ScreeningHit blocks quote acceptance and order submission | **Not met** | `QuoteService.accept` (`QuoteService.java:455-468`) checks status, validity, ramp approval and continuation, then sets `ACCEPTED`. No party check. No order submission exists. |
| ResolveScreeningCase records the decision | **Not met** | No screening case entity, table or endpoint. |
| PartyScreened event is emitted | **Not met** | No such contract in `EventContractRegistry`. |

The UAT specification already expects this gate (`docs/uat/lead-to-fulfillment-onprem.md`, `INV-COMP-01` at `:75`
and the `COMPLIANCE_BLOCKED` scenario from `:148`). It is a specification, not landed behavior.

## 3. Facts that shape the design

| Fact | Evidence | Consequence |
| --- | --- | --- |
| Account stays in crm-service (ADR-038 option (a), Accepted). | `ADR-038-account-service-extraction.md:42` | The screened party is `crm.organizations`. crm-service is the natural host. |
| A quote names its customer with a free string. | `QuoteCreateRequest.java:24-25` (`@NotBlank` only), `Quote.java:42` | Nothing guarantees it identifies a screened organization. The gate needs a rule for an unmatched customer. |
| Organizations have a shared UUID identity. | `OrganizationAccountIds.java` | A candidate key for screening records, if quotes carry it. |
| quote-service has no edge to crm-service. The call graph is an allow-list (E1 to E6). | `ADR-017-synchronous-inter-service-communication.md:41-43` | A synchronous gate needs an ADR-017 amendment adding an edge. |
| The outbox relay is off by default. | `OutboxRelayAutoConfiguration.java:45-50` | A gate fed only by `PartyScreened` would see nothing where the relay is off. |
| `accept` emits `QuoteAccepted`, which downstream consumers act on. | `QuoteService.java:478-492` | The check must run before the status change, not as a later consumer. |
| A provider ACL with a local stub has a precedent. | `StubESignatureProviderAdapter.java:31` (DRG-457) | The port can be built before a vendor is chosen. For screening, a stub that answers "clear" is unsafe. |
| A registry entry needs a producer or the `RESERVED` status. | ADR-018 D5 | `PartyScreened` is appended with its producer, not ahead of it. |

## 4. Decisions needed

### D1 — Home for BC-15 screening

| Option | For | Against |
| --- | --- | --- |
| **A. Package `screening` in crm-service (recommended)** | Party data is already there. crm has an outbox and inbox (`V7`, `V5`). No new deploy unit. | Adds a compliance concern to crm. Needs the tenant answer in D4. |
| B. New `compliance-service` with its own schema, for BC-15-02 and BC-15-03 | Clean context boundary for a Generic subdomain. | New service, schema, compose, CI and gateway wiring (G02, G06). BC-15-01 is proposed inside product-service (PR #1241). |
| C. Inside quote-service | The gate is local. | quote does not own parties. Order submission would then depend on quote. |

### D2 — Screening provider

| Option | For | Against |
| --- | --- | --- |
| **A. Port plus fail-closed stub first, vendor later (recommended)** | Delivers cases, resolution and the event with no vendor, secret or egress. | Screens nothing real. Must not be presented as compliance coverage. |
| B. US Consolidated Screening List (trade.gov), API or downloadable CSV/TSV/JSON files | Public US government source covering Commerce, State and Treasury lists. | US lists only (no EU or UK lists). trade.gov calls it an aid, with matches checked against the official publications. Name matching and refresh become our job if files are used. The API is understood to need a subscription key (G05); confirm on developer.trade.gov. |
| C. Commercial screening vendor | Vendor-maintained matching and wider list coverage, depending on the product. | Contract, cost, secret (G05), and customer party data leaves the platform. No vendor has been evaluated here. |

Source for B: <https://www.trade.gov/consolidated-screening-list>.

### D3 — How the gate works

| Option | For | Against |
| --- | --- | --- |
| **A. Synchronous `GET /internal/v1/screening/parties/{uuid}/status` from quote `accept` (recommended)** | Reads the current verdict. No projection lag, no dependency on the relay. | New ADR-017 edge (quote to crm), service token, 5s/30s timeouts, breaker, 503 on unreachable (D-05, D-06). crm outage stops acceptance. |
| B. quote keeps a local projection fed by `PartyScreened` and resolution events | Acceptance survives a crm outage. | Needs the relay on (G03/G04 backlog decision). A late event lets a denied party through. |

Order submission is not buildable today. When `order-service` exists, an accepted-quote source is covered by the quote
gate, but a party can be listed after acceptance. ADR-024 D-04 gives order-service no synchronous edges at the start,
so its gate needs its own decision: a screening event that places the order on hold, or an ADR-017 amendment.
ADR-024 D-05 lists hold reasons as a closed set that includes export licence (BC-15-03) but **not** screening
(`ADR-024-order-orchestration-context.md:78`), so a screening hold also needs an ADR-024 amendment.

### D4 — Tenant scoping for screening cases

| Option | For | Against |
| --- | --- | --- |
| **A. Store the verified JWT `tid` on each screening record; refuse a missing `tid`; return 404 across tenants (recommended)** | Matches the interim used by facts and quotes. Testable now. | `tid` is per deployment, not a customer tenant (`Quote.java:45`). It scopes the screening records, not the organization behind them. |
| B. Wait for ADR-036 / DRG-306 | Real account ownership. | Blocks the story with no date. |

## 5. Questions for drg

1. **Home (D1):** A, B or C?
2. **Provider (D2):** A, B or C? If B or C, who supplies the secret (G05), and may party names and countries be sent
   out of the platform (G04)?
3. **Gate (D3):** A or B? If A, is the ADR-017 amendment (new quote to crm edge) authorized?
4. **Fail mode:** which of these blocks acceptance: never screened, screening older than N days (what N?), open
   potential match, provider unavailable, quote customer that matches no organization? Recommended: all block, behind
   a flag that defaults to off (enabling it is G03).
5. **Who may resolve a case?** Recommended: a dedicated compliance app role, a required reason, the actor taken from
   the token, and no resolving of one's own override request. The role is an Entra change.
6. **Story split:** may order submission blocking move to the order-service work (DRG-464 / DRG-505) so DRG-494 can
   close on quote acceptance, resolution and the event?
7. **Tenant (D4):** A or B?

## 6. If the recommendations are accepted — proposed slices

1. **crm-service:** `ScreeningProvider` port; stub that never returns clear outside tests; `screening_cases` table
   (next free Flyway version at the time); `ScreenParty`; `ResolveScreeningCase` (append-only decision record);
   `PartyScreened` v1 appended to `EventContractRegistry` and `KafkaTopics` in the same PR, published through the
   outbox. Every endpoint gets a cross-tenant negative test, including a JWT without `tid`.
2. **ADR-017 amendment, then quote-service:** the internal status read and the check in `accept`, flag off by default.
   Tests: hit blocks and emits no `QuoteAccepted`; unreachable screening blocks with 503 when the flag is on. The
   internal read is called with a service token, so how it learns the quote's tenant must be settled in the
   amendment; it gets its own cross-tenant and missing-`tid` negative tests.
3. **Real provider adapter** (G05, G02), with its own data-handling decision.
4. **Order submission gate** with `order-service`, with the ADR-024 hold-reason amendment.

Until slices 2 and 3 are enabled in an environment, nothing stops a sale to a denied party there. Any manual
screening process must stay in place.

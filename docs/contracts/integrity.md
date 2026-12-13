# Financial, lifecycle and permission checks

Run `scripts/ci/backend-unit.sh` from the repository root for the checks below. The 17 numbered rows define the fixture coverage denominator. Each row names a test that exercises the production code. The role checks use synthetic identities. A controller test with repository doubles cannot establish what committed in PostgreSQL.

## Finance

| ID | Invariant | Test classes |
|---|---|---|
| F1 | An effective FINAL contract replaces the unit price while preserving list price. The same request agrees across execute, simulate, mixed bulk and the audit read. Only execute writes an audit. | PricingExecutionControllerTest, ContractedPriceApplicationModeTest |
| F2 | Discounts, surcharges and residual rule changes reconcile to net. Acceptance preserves the priced total without adding the legacy fixed tax again. | PriceLinesRulesTest, QuoteServiceCalculateTest, QuoteServiceAcceptTest |
| F3 | Currency rounding honors JPY, USD and KWD minor units where the ISO policy applies. CRM freezes the exchange rate and records a missing conversion. | CurrencyRoundingTest, CurrencyRateServiceTest, DealCurrencyConverterTest |
| F4 | ARR, TCV, ACV and cost-derived margin follow their distinct rounding policies. Missing costs cannot manufacture a margin. | MetricsCalculatorTest, MetricsCalculatorMarginTest, PricingExecutionControllerTest |
| F5 | Scheduled quantities and dates, escalation and initial partial terms preserve the pricing basis. | PricingRampEngineTest, RampEscalatorExpanderTest, QuoteServiceCalculateTest |
| F6 | Date, currency and unit of measure select the expected price. Inclusive one-day windows are valid. | PriceBookAsOfResolutionServiceTest, PriceBookServiceTest, PriceBookEntryContractTest |
| F7 | Renewal caps and floors, amendment pricing and hybrid migration credits follow the corresponding policies. A second simulation cannot compound a migration credit. | RenewalUpliftResolverTest, AmendmentPricePolicyAcceptanceCriteriaTest, HybridMigrationExecutionTest |

F1 uses a leap-day quote with a distinct term start. The fixture multiplies the unrounded negotiated rate by quantity, then applies 12 months for ARR and the quoted months for TCV. Legacy ACV divides the unrounded term value by 12. These USD metrics use two decimals and HALF_UP. A one-month, single-unit rate of 0.004999 yields TCV 0.00, while 0.005000 yields 0.01. The test parses decimal JSON directly and checks the non-admin audit response for margin redaction. Cost-basis margin uses FLOOR at four decimal places. The currency-aware service and the two-decimal metrics calculator have separate policies. These cases do not establish end-to-end non-USD quote precision.

## Lifecycle

| ID | Invariant | Test classes |
|---|---|---|
| L1 | A lead must be contacted before qualification and qualified before conversion. Readiness scoring uses its own inputs and tenant checks. | LeadServiceTest, OpportunityReadinessLifecycleServiceTest |
| L2 | Opportunity stage progression, loss and terminal edits follow the state machine. WON requires an accepted quote even through the general update endpoint. | DealServiceTest |
| L3 | Configuration preflight can refuse review before persistence. Tiered submission uses the quote version and server-derived tier, defaulting to CFO without a priced tier. | QuoteServiceSubmitForReviewTest, ApprovalPolicyGateTest |
| L4 | A review cannot substitute for a pending routed decision. An authorized reviewer can commit a review only once. Approval history stays ordered and scoped. | QuoteServiceReviewDecisionTest, QuoteServiceTenantTest, ApprovalServiceTest, ApprovalHistoryServiceTest |
| L5 | Acceptance publishes the priced line amounts. An accepted quote cannot be repriced. | QuoteServiceAcceptTest, QuoteServiceCalculateTest |
| L6 | Product retirement needs the proper lifecycle path and prevents reactivation and SKU reuse. | ProductRetireTest, SellPermissionAndRetirementTest |
| L7 | Publishing locks the business version immediately, including future dates. An inverted entry date range is rejected before save even when only one bound changes. | PriceBookEntryContractTest, PriceBookServiceTest, Angular price-book-detail.component.spec.ts |
| L8 | The asset lifecycle hold refuses new mutations without writing units. Permitted installed-base reads still require their own authorization. | AssetLifecycleApplyHoldTest, AssetReadHttpAuthorizationTest, AssetReadRoleMatrixSecurityTest |

L1 reflects the implemented status gate. LeadService.qualify does not enforce a separate list of mandatory facts. A new fact prerequisite would be a business decision. L3 distinguishes review from tiered approval. In the routed rejection flow, the approval remains REJECTED and the quote returns to DRAFT for revision. The legacy dual-read setting stays unchanged.

## Transport and access

| ID | Invariant | Test classes |
|---|---|---|
| A1 | Browser authentication, bearer refusal, CSRF, gateway routing and upstream status propagation work at the HTTP boundary. | GatewaySecurityChainTest, CsrfOriginBindingTest, GatewayDispatchSmokeTest, WriteRouteRateLimit429Test |
| A2 | The verified identity, role, tenant and account determine visibility and decision authority wherever those checks apply. | QuoteRouteVisibilityTest, QuoteServiceTenantTest and the matrix below |

GatewayDispatchSmokeTest uses both gateway profiles and ephemeral HTTP upstreams. It checks POST body preservation on the configuration rewrite, query encoding on pricing customer routes, and propagation of 400, 401, 403, 404, 409, 422, 429, 500 and 503 envelopes. These are upstream fixtures. Dedicated security and rate-limit tests exercise the corresponding gateway policies. Pricing deliberately maps malformed JSON outside renewal resolve to a generic 500 in GlobalExceptionHandler.handleUnreadable. PricingExecutionControllerTest pins this existing behavior.

### Role and permission matrix

The three reviewer roles are DealDesk, SalesVP and CFO. Commercial roles include those three plus CPQ.User and Admin. The table describes JWT mode. UI status checks may still show an action the server refuses. An enabled button provides no evidence of access.

| User-facing action | UI behavior | Backend rule and executable evidence |
|---|---|---|
| Lead and opportunity operations | CRM pages send search, conversion and stage commands | Commercial roles for the covered routes. CrmRouteAuthorizationSecurityTest checks the route rules, including anonymous and roleless refusal. |
| Edit quote lines or submit for approval | Quote detail and wizard check quote status and stale pricing | CPQ.User or a reviewer, with tenant and account scope. QuoteWriteRoleGateTest and QuoteApprovalSubmitSecurityTest. |
| Pass or fail a review | Detail enables decisions for IN_REVIEW. The wizard adds stale and lock checks. | A reviewer may act. The creator cannot pass their own review. QuoteServiceReviewDecisionTest and QuoteServiceTenantTest. |
| Submit directly to approval-routing | The SPA uses the quote endpoint. The gateway blocks direct submission. | Only an allowlisted Internal.Invoke service can submit with a matching tenant and human requester. ApprovalSubmitServiceOnlyTest and ApprovalSubmitDevContractTest. |
| Decide an approval, read history or comment | The approval inbox uses a role-scoped feed. | DealDesk, SalesVP and CFO can decide DEAL_DESK. SalesVP and CFO can decide SALES_VP. Only CFO can decide CFO. No self-approval. History and comments require reviewer scope. ApprovalDecisionSecurityTest and ApprovalHistoryServiceTest. |
| Execute pricing, override and simulate | Single simulation uses execute. Bulk uses simulate/bulk. | Execute allows commercial roles and Internal.Invoke. Persisted overrides require a reviewer or Admin. Bulk requires authentication. PricingRoleSecurityTest and PriceOverrideAndAuditViewSecurityTest. |
| Edit products or price books | The detail view checks publication and effective date before opening write dialogs. | Admin for catalog and price-book writes. PriceBookRoleRulesFitnessTest and CatalogRoleRulesFitnessTest. |
| Read subscriptions or assets | Contract views handle access-denied and conflict responses. | Commercial roles can read subscriptions. Asset reads require InstalledBase.Read and appropriate scope. CamRoleMatrixSecurityTest and AssetReadRoleMatrixSecurityTest. |

The local tokenless approval path records the service itself and leaves the tenant unset. Partial identity pairs receive HTTP 400. The deployed contract still requires both identifiers. Submission receipts bind the caller, tenant and request payload. A successful local decision cannot demonstrate production separation of duties.

Tenant claims on quotes are the existing interim Entra deployment identifier. CRM role checks and pricing route rules alone cannot prove tenant isolation. Confirm persistence and scope separately with Docker-backed QuoteRouteIsolationIntegrationTest, ProductSearchListTenantScopeIntegrationTest, SubscriptionTenantScopeIntegrationTest, AssetReadCrossTenantHttpTest, ApprovalHistoryIntegrationTest, ApprovalSubmissionReceiptIntegrationTest and BookEntryConcurrencyIntegrationTest. Authenticated browser runs still need separate seller, reviewer and installed-base permissions.

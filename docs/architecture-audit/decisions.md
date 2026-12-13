# Architecture decision evidence

[Decision records](../adr/README.md) determine status. The unit gate compares each numbered file's status with this index and checks that every accepted row names an existing test class or source file. This is an evidence index. The [audit results](README.md) distinguish executed tests, blocked integration work and open discrepancies. One test can cover only part of a decision.

| ADR | Status | Evidence | Assessment and remaining work |
|---|---|---|---|
| 001 | Superseded | - | Historical model direction. |
| 002 | Superseded | - | GLM-5 is outside the runtime baseline. |
| 003 | Accepted | docs/ci-contract.yaml | Jenkins and GitHub Actions share the unit and integration stage scripts. Hosted execution is separate. |
| 004 | Accepted | GatewaySecurityChainTest, CsrfOriginBindingTest | The edge owns browser CSRF protection. |
| 005 | Proposed | - | Preserve legacy approval reads until an authorized cutover. |
| 006 | Accepted | ApiBoundaryTest, FrontendContractTest | Reject JPA entities in resolved API models. Dynamic untyped bodies require separate review. |
| 007 | Accepted | frontend/package.json | Angular state management is outside this backend audit. Preserve the NgRx hold. |
| 008 | Accepted | scripts/architecture/database.py, scripts/architecture/database-live.sh | Two SQL dependencies, broad development grants and two bootstrap omissions need review. |
| 009 | Accepted | GatewayDispatchSmokeTest | Check ordered route selection and rewrites. Domain decisions remain in domain services. |
| 010 | Accepted | EventContractFitnessTest | Registry and producer ownership checks cover published events. Broker recovery remains open. |
| 011 | Accepted | scripts/architecture/architecture.py | Check reactor direction and direct Java imports. Review shared domain concepts manually. |
| 012 | Accepted | DroolsRuleCompilerTest, ProductRuleEvaluationCoreTest | Pricing and product rule evaluation have separate coverage. No additional engine enabled. |
| 013 | Accepted | ApprovalServiceSingleWriterTest | Canonical submissions go through the quote facade. Preserve existing legacy decisions. |
| 014 | Accepted | OpenRouterExecutionConfigurationTest | Configuration checked offline. Live qualification remains gated. |
| 015 | Accepted | AdvisoryBoundaryTest, JevAdvisoryRunnerTest | Decision support remains advisory and off by default. |
| 016 | Accepted | SecurityBaselineFitnessTest | Identity wiring, gateway boundaries and management exposure checked. Live Entra verification remains open. |
| 017 | Accepted | scripts/architecture/http_inventory.py, ServiceHttpTest | Six pairs outside the approved table. Timeout defaults fixed on two clients. Retry and breaker rollout incomplete. |
| 018 | Accepted | OutboxAcknowledgementRecoveryTest, KafkaConsumerSupportTest | Simulated lost acknowledgement and replay covered. Live broker crash recovery remains open. |
| 023 | Accepted | PricingRampEngineTest | Test ramp pricing and negotiated inputs. See the financial matrix for currency limits. |
| 024 | Accepted | OrderArchitectureFitnessTest | Order owns its model and has no synchronous service client. |
| 025 | Accepted | OrderSagaWireRecoveryTest, Q2rSagaFaultInjectionIntegrationTest | Order dispatch, persisted reply correlation and restart exercised. Remaining participants deferred. |
| 026 | Accepted | EventContractFitnessTest, OrderCommandHandlersUnitTest | Registry handler ownership and duplicate delivery covered. |
| 027 | Accepted | SagaArchitectureFitnessTest, QuoteToRevenueSagaEngineTest | Verify step classes, cancellation fences, compensation and parking. Downstream effects remain incomplete. |
| 028 | Accepted | FactLedgerA4AcceptanceTest | Evidence-backed CRM fact writes have fixtures. Review additional AI gateway paths. |
| 029 | Accepted | AgentTaskServiceTest, AgentTaskDispatcherDisabledTest | Queue behavior and disabled dispatch covered. Live multi-worker contention remains open. |
| 030 | Accepted | MailboxSyncAndAutoCaptureServiceTest | Mailbox ingestion has service tests. Production provider behavior remains unverified. |
| 031 | Accepted | SavedViewServiceTest, FieldRegistryPostgresTest | View rules have unit coverage. Database rollback requires integration validation. |
| 032 | Accepted | DealCurrencyConverterTest, CurrencyRateServiceTest | Currency conversion policies covered. Live non-USD reconciliation remains open. |
| 033 | Accepted | RecordArchiveAndPurgeServiceTest | Service policy exercised. Verify deletion and suppression with persisted data separately. |
| 034 | Proposed | - | No new team agent deployment gate authorized. |
| 036 | Proposed | - | Account ownership source remains unresolved. Do not infer tenant inheritance. |
| 037 | Accepted | AssetLifecycleApplyHoldTest, AssetReadTenantScopeTest | Authorized reads and mutation holds checked. No asset activation enabled. |
| 038 | Accepted | CrmModuleRepositoryBoundaryTest, docs/architecture-audit/service-catalog.json | Account ownership stays in CRM. |
| 039 | Proposed | - | No new asset service boundary approved here. |
| 040 | Proposed | - | No model-version aggregate relocation assumed. |
| 041 | Accepted | CrmModuleDirectionTest, DealServiceTest | Opportunities stay in CRM with existing deal routes. |

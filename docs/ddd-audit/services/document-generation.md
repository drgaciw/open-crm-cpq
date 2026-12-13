# document-generation

Own document jobs, renditions and clause selection based on the accepted commercial snapshot.

Candidate roots and process managers include **DocumentGenerationJob, DocumentRendition, ClauseDefinition**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Document access and clause isolation are enforced | passed | [DocumentJobAccessTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/DocumentJobAccessTest.java), [ClauseTenantTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/ClauseTenantTest.java) |
| aggregates | Jobs and renditions follow their state rules | passed | [DocumentGenerationJobTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/domain/DocumentGenerationJobTest.java), [DocumentRenditionServiceTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/DocumentRenditionServiceTest.java) |
| invariants | Clause selection evaluates the supplied facts | passed | [ClauseSelectionServiceTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/ClauseSelectionServiceTest.java), [ClauseConditionEvaluatorTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/ClauseConditionEvaluatorTest.java) |
| events | Quote acceptance maps to document work | passed | [QuoteAcceptedEventConsumerTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/event/QuoteAcceptedEventConsumerTest.java) |
| direction | Composition and rendering have distinct adapter coverage | passed | [QuoteDocumentComposerTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/render/QuoteDocumentComposerTest.java), [DocumentRendererTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/render/DocumentRendererTest.java) |
| language | Renditions honor the selected clause representation | passed | [RenditionRenderServiceTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/RenditionRenderServiceTest.java) |
| regression | Job execution can be exercised independently | passed | [DocumentGenerationServiceTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/service/DocumentGenerationServiceTest.java) |
| events | Broker delivery creates a job and poison records reach dead letters | unverified | [QuoteAcceptedKafkaIntegrationTest](../../../backend/services/document-generation/src/test/java/com/opencrm/document/event/QuoteAcceptedKafkaIntegrationTest.java) |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — QUOTE_STATUS_ACCEPTED
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)

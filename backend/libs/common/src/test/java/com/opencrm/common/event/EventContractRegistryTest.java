package com.opencrm.common.event;

import com.opencrm.common.event.EventContractRegistry.EventContract;
import com.opencrm.common.event.EventContractRegistry.Kind;
import com.opencrm.common.event.EventContractRegistry.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ADR-018 D5: EventContractRegistry is complete and consistent")
class EventContractRegistryTest {

    @Test
    @DisplayName("all() lists every EventContract constant exactly once")
    void allListsEveryConstant() throws IllegalAccessException {
        List<EventContract> constants = new ArrayList<>();
        for (Field field : EventContractRegistry.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == EventContract.class) {
                constants.add((EventContract) field.get(null));
            }
        }
        assertThat(EventContractRegistry.all()).containsExactlyInAnyOrderElementsOf(constants);
    }

    @Test
    @DisplayName("one contract per topic, and event type plus version is unique")
    void topicsAndTypesAreUnique() {
        List<String> topics = EventContractRegistry.all().stream().map(eventContract -> eventContract.topic()).toList();
        List<String> typeVersions = EventContractRegistry.all().stream()
                .map(contract -> contract.eventType() + "@" + contract.eventVersion())
                .toList();

        assertThat(topics).doesNotHaveDuplicates();
        assertThat(typeVersions).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("every contract's topic is a KafkaTopics constant")
    void topicsComeFromKafkaTopics() {
        Set<String> kafkaTopics = Arrays.stream(KafkaTopics.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(EventContractRegistryTest::valueOf)
                .collect(Collectors.toSet());

        assertThat(EventContractRegistry.all()).allSatisfy(contract ->
                assertThat(kafkaTopics).as(contract.eventType()).contains(contract.topic()));
    }

    @Test
    @DisplayName("every KafkaTopics constant has a contract: no topic names without one")
    void everyKafkaTopicHasAContract() {
        Set<String> registered = EventContractRegistry.all().stream()
                .map(eventContract -> eventContract.topic())
                .collect(Collectors.toSet());

        assertThat(Arrays.stream(KafkaTopics.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(EventContractRegistryTest::valueOf))
                .as("add a topic together with its EventContractRegistry entry (PUBLISHED or RESERVED)")
                .allSatisfy(topic -> assertThat(registered).contains(topic));
    }
    @Test
    @DisplayName("the wire: topic, owner and status of every contract are pinned")
    void wireIsPinned() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("cpq.subscription.ramp.applied", "RampApplied v1, contract-asset-management, PUBLISHED");
        // DRG-469 / BC-09-01: owner GO 2026-12-03 for exactly this one contract, PUBLISHED with its first producer.
        expected.put("cpq.subscription.activated",
                "SubscriptionActivated v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.quote.status.accepted", "QuoteAccepted v1, quote-service, PUBLISHED");
        expected.put("cpq.discount.approval.required", "DiscountApprovalRequired v1, pricing-service, PUBLISHED");
        expected.put("cpq.quote.ramp.approval.binding.changed", "RampApprovalBindingChanged v1, quote-service, PUBLISHED");
        expected.put("cpq.product.status.retired", "ProductRetired v1, product-service, PUBLISHED");
        expected.put("cpq.product.updated", "ProductUpdated v1, product-service, PUBLISHED");
        expected.put("cpq.product.bundle.structure.changed", "BundleStructureChanged v1, product-service, PUBLISHED");
        expected.put("cpq.product.defined", "ProductDefined v1, product-service, PUBLISHED");
        expected.put("cpq.product.revised", "ProductRevised v1, product-service, PUBLISHED");
        expected.put("cpq.catalog.published", "CatalogPublished v1, product-service, PUBLISHED");
        // DRG-314 / BC-18-01: ModelVersionCreated, the single producer in the interim product-service host.
        expected.put("cpq.model-version.created", "ModelVersionCreated v1, product-service, PUBLISHED");
        // DRG-493 / BC-15-01: ClassifyProduct's single producer; recommended, pending owner confirmation.
        expected.put("cpq.product.classified", "ProductClassified v1, product-service, PUBLISHED");
        expected.put("cpq.subscription.renewal.eligible",
                "SubscriptionRenewalEligible v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.configuration.committed", "ConfigurationCommitted v1, configuration-engine, PUBLISHED");
        expected.put("cpq.configuration.session.started",
                "ConfigurationSessionStarted v1, configuration-engine, PUBLISHED");
        expected.put("cpq.quote.approval.rejected", "QuoteApprovalRejected v1, approval-routing, PUBLISHED");
        expected.put("cpq.price.calculated", "PriceCalculated v1, pricing-service, RESERVED");
        expected.put("cpq.contract.executed", "ContractExecuted v1, contract-asset-management, RESERVED");
        expected.put("cpq.approval.step.decided", "ApprovalStepDecided v1, approval-routing, RESERVED");
        expected.put("cpq.approval.outcome.completed", "ApprovalOutcomeCompleted v1, approval-routing, RESERVED");
        expected.put("cpq.pricing.ruleset.published", "RuleSetPublished v1, pricing-service, RESERVED");

        expected.put("cpq.amendment.document.audit", "AmendmentAuditRecorded v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.crm.organization.created", "OrganizationCreated v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.contact.created", "ContactCreated v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.deal.stage.changed", "DealStageChanged v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.deal.closed", "DealClosed v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.deal.created", "DealCreated v1, crm-service, PUBLISHED");
        expected.put("cpq.asset.created", "AssetCreated v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.asset.audit", "AssetAuditRecorded v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.asset.amended", "AssetAmended v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.asset.terminated", "AssetTerminated v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.asset.superseded", "AssetSuperseded v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.crm.account.hierarchy-changed", "HierarchyChanged v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.account.territory-assigned", "TerritoryAssigned v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.account.merged", "AccountsMerged v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.contact.consent-recorded", "ConsentRecorded v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.opportunity.solution-derived", "SolutionDerived v1, crm-service, PUBLISHED");
        // DRG-313 / BC-20-05: PlaceLegalHold's single producer; recommended, pending owner confirmation.
        expected.put("cpq.crm.retention.legal-hold-placed", "LegalHoldPlaced v1, crm-service, PUBLISHED");
        expected.put("cpq.approval.policy.defined", "PolicyDefined v1, approval-routing, PUBLISHED");
        expected.put("cpq.approval.quote.evaluated", "QuoteEvaluated v1, approval-routing, PUBLISHED");
        expected.put("cpq.approval.requested", "ApprovalRequested v1, approval-routing, PUBLISHED");
        expected.put("cpq.approval.policy.exception-recorded", "ExceptionRecorded v1, approval-routing, PUBLISHED");
        expected.put("cpq.authorization.role.assigned", "RoleAssigned v1, authorization-service, PUBLISHED");
        expected.put("cpq.configuration.frozen", "ConfigurationFrozen v1, configuration-engine, PUBLISHED");
        // DRG-425 / BC-02-02: one contract for SelectOption and DeselectOption (action field), PUBLISHED with its
        // single producer; recommended, pending owner confirmation.
        expected.put("cpq.configuration.option.selected", "OptionSelected v1, configuration-engine, PUBLISHED");
        expected.put("cpq.pricebook.published", "PriceBookPublished v1, pricebook-service, PUBLISHED");
        expected.put("cpq.contract.signature.completed",
                "SignatureCompleted v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.quote.created", "QuoteCreated v1, quote-service, PUBLISHED");
        // DRG-451 / BC-05-05: PUBLISHED with its first producer; recommended, pending owner confirmation.
        expected.put("cpq.quote.expired", "QuoteExpired v1, quote-service, PUBLISHED");
        // DRG-448 / BC-05-02: AddLine's single producer; recommended, pending owner confirmation.
        expected.put("cpq.quote.line.added", "QuoteLineAdded v1, quote-service, PUBLISHED");
        // DRG-449 / BC-05-03: calculate's single producer; recommended, pending owner confirmation.
        expected.put("cpq.quote.priced", "QuotePriced v1, quote-service, PUBLISHED");
        // DRG-450 / BC-05-04: ReviseQuote's single producer; recommended, pending owner confirmation.
        expected.put("cpq.quote.revised", "QuoteRevised v1, quote-service, PUBLISHED");
        expected.put("cpq.approval.granted", "ApprovalGranted v1, approval-routing, PUBLISHED");
        expected.put("cpq.approval.rejected", "ApprovalRejected v1, approval-routing, PUBLISHED");
        expected.put("cpq.approval.escalated", "ApprovalEscalated v1, approval-routing, PUBLISHED");
        expected.put("cpq.pricing.procedure.released", "PricingProcedureReleased v1, pricing-service, PUBLISHED");
        expected.put("cpq.pricing.lines.priced", "LinesPriced v1, pricing-service, PUBLISHED");
        expected.put("cpq.pricing.contracted-price.recorded",
                "ContractedPriceRecorded v1, pricing-service, PUBLISHED");
        // DRG-310 / BC-20-02: RecordDecision; approval-routing hosts the decision ledger, pending owner confirmation.
        expected.put("cpq.audit.decision.recorded", "DecisionRecorded v1, approval-routing, PUBLISHED");
        // DRG-456 / BC-06-03: RenderDocument's single producer.
        expected.put("cpq.document.rendered", "DocumentRendered v1, document-generation, PUBLISHED");

        // DRG-420 / BC-01-03: ComposeBundle's single producer.
        expected.put("cpq.product.bundle.composed", "BundleComposed v1, product-service, PUBLISHED");
        // DRG-463 / BC-07-06: PUBLISHED with its first producer, FulfilObligation.
        expected.put("cpq.contract.obligation.fulfilled",
                "ObligationFulfilled v1, contract-asset-management, PUBLISHED");
        // DRG-462 / BC-07-05: PUBLISHED in Wave 04 alongside CAM's single outbox emitter (DEC-006 OD-W03-3).
        expected.put("cpq.contract.renewal-opportunity.created",
                "RenewalOpportunityCreated v1, contract-asset-management, PUBLISHED");
        // DRG-464 / BC-08-01 / ADR-026: order-service commands & reply events (DEC-008).
        expected.put("cpq.order.submitted", "OrderSubmitted v1, order-service, PUBLISHED");
        expected.put("cpq.order.submission.rejected", "OrderSubmissionRejected v1, order-service, PUBLISHED");
        expected.put("cpq.order.cancelled", "OrderCancelled v1, order-service, PUBLISHED");
        expected.put("cpq.order.cancellation.rejected", "OrderCancellationRejected v1, order-service, PUBLISHED");
        expected.put("cpq.order.command.submit", "SubmitOrder v1, order-service, PUBLISHED");
        expected.put("cpq.order.command.cancel", "CancelOrder v1, order-service, PUBLISHED");
        // DRG-470 / DRG-471 / BC-09-02 / BC-09-03: usage metering & rating contracts promoted PUBLISHED in Wave 10.
        expected.put("cpq.contract.usage.ingested", "UsageIngested v1, contract-asset-management, PUBLISHED");
        expected.put("cpq.contract.usage.rated", "UsageRated v1, contract-asset-management, PUBLISHED");
        // DRG-498 / BC-16-03: partner deal registration contracts promoted PUBLISHED in Wave 36 (DEC-032).
        expected.put("cpq.crm.deal.registered", "DealRegistered v1, crm-service, PUBLISHED");
        expected.put("cpq.crm.registration.approved", "RegistrationApproved v1, crm-service, PUBLISHED");
        Map<String, String> actual = new LinkedHashMap<>();
        for (EventContract contract : EventContractRegistry.all()) {
            actual.put(contract.topic(), contract.eventType() + " v" + contract.eventVersion() + ", "
                    + contract.owner() + ", " + contract.status());
        }
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    @DisplayName("PUBLISHED contracts name their payload class")
    void publishedContractsHavePayloadClasses() {
        assertThat(EventContractRegistry.all())
                .filteredOn(eventContract -> eventContract.isPublished())
                .allSatisfy(contract -> assertThat(contract.payloadClass()).as(contract.topic()).isNotNull());
    }

    @Test
    @DisplayName("forTopic finds registered topics and nothing else")
    void forTopicLooksUpByTopic() {
        assertThat(EventContractRegistry.forTopic(KafkaTopics.QUOTE_STATUS_ACCEPTED))
                .contains(EventContractRegistry.QUOTE_ACCEPTED_V1);
        // DRG-447 reintroduced cpq.quote.created as PUBLISHED; use a topic that genuinely has no contract.
        assertThat(EventContractRegistry.forTopic("cpq.quote.nonexistent-topic")).isEmpty();
    }

    @Test
    @DisplayName("a contract is refused without a payload class when PUBLISHED, or with a version below 1")
    void contractValidatesItself() {
        assertThatThrownBy(() -> new EventContract("X", 1, "svc", "cpq.x", null, Status.PUBLISHED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("payload class");
        assertThatThrownBy(() -> new EventContract("X", 0, "svc", "cpq.x", Object.class, Status.PUBLISHED))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("eventVersion");
        assertThat(new EventContract("X", 1, "svc", "cpq.x", null, Status.RESERVED).isPublished()).isFalse();
    }

    @Test
    @DisplayName("ADR-026: every COMMAND contract matches cpq.<context>.command.<verb> and pairs with EVENT replies owned by the command owner")
    void commandContractsFollowAdr026Invariants() {
        List<EventContract> commands = EventContractRegistry.all().stream()
                .filter(eventContract -> eventContract.isCommand())
                .toList();

        assertThat(commands).containsExactlyInAnyOrder(
                EventContractRegistry.SUBMIT_ORDER_V1,
                EventContractRegistry.CANCEL_ORDER_V1);

        assertThat(commands).allSatisfy(command -> {
            assertThat(command.topic()).matches(EventContractRegistry.COMMAND_TOPIC_PATTERN);
            assertThat(command.expectedProducer()).isEqualTo(command.producer());

            EventContract successReply = EventContractRegistry.forTopic(command.successReplyTopic())
                    .orElseThrow(() -> new AssertionError("Missing success reply contract for " + command.topic()));
            EventContract rejectionReply = EventContractRegistry.forTopic(command.rejectionReplyTopic())
                    .orElseThrow(() -> new AssertionError("Missing rejection reply contract for " + command.topic()));

            assertThat(successReply.kind()).isEqualTo(Kind.EVENT);
            assertThat(rejectionReply.kind()).isEqualTo(Kind.EVENT);
            assertThat(successReply.owner()).isEqualTo(command.owner());
            assertThat(rejectionReply.owner()).isEqualTo(command.owner());
            assertThat(successReply.topic()).isNotEqualTo(rejectionReply.topic());
        });
    }

    @Test
    @DisplayName("ADR-026: malformed COMMAND and mismatched EVENT contracts are rejected by constructor validation")
    void rejectsMalformedCommandAndEventContracts() {
        assertThatThrownBy(() -> new EventContract(
                "BadCmd", 1, "order-service", "cpq.order.bad", Object.class, Status.PUBLISHED,
                Kind.COMMAND, "order-service", "cpq.order.ok", "cpq.order.err"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cpq.<context>.command.<verb>");

        assertThatThrownBy(() -> new EventContract(
                "BadCmd", 1, "order-service", "cpq.order.command.submit", Object.class, Status.PUBLISHED,
                Kind.COMMAND, "order-service", " ", "cpq.order.err"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("successReplyTopic");

        assertThatThrownBy(() -> new EventContract(
                "BadCmd", 1, "order-service", "cpq.order.command.submit", Object.class, Status.PUBLISHED,
                Kind.COMMAND, "order-service", "cpq.order.same", "cpq.order.same"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("distinct");

        assertThatThrownBy(() -> new EventContract(
                "BadEvent", 1, "order-service", "cpq.order.submitted", Object.class, Status.PUBLISHED,
                Kind.EVENT, "other-service", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("producer must equal owner");

        assertThatThrownBy(() -> new EventContract(
                "BlankProducer", 1, "order-service", "cpq.order.command.submit", Object.class, Status.PUBLISHED,
                Kind.COMMAND, " ", "cpq.order.ok", "cpq.order.err"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("producer");
    }

    private static String valueOf(Field field) {
        try {
            return (String) field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}

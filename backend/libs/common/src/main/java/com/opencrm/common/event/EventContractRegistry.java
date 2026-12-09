package com.opencrm.common.event;

import com.opencrm.common.event.dto.AccountsMergedEvent;
import com.opencrm.common.event.dto.ApprovalEscalatedEvent;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import com.opencrm.common.event.dto.ApprovalRejectedEvent;
import com.opencrm.common.event.dto.ApprovalRequestedEvent;
import com.opencrm.common.event.dto.AmendmentAuditEvent;
import com.opencrm.common.event.dto.BundleComposedEvent;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.CatalogPublishedEvent;
import com.opencrm.common.event.dto.ConfigurationCommittedEvent;
import com.opencrm.common.event.dto.ConfigurationFrozenEvent;
import com.opencrm.common.event.dto.ConfigurationSessionStartedEvent;
import com.opencrm.common.event.dto.ConsentRecordedEvent;
import com.opencrm.common.event.dto.ContactCreatedEvent;
import com.opencrm.common.event.dto.ContractExecutedEvent;
import com.opencrm.common.event.dto.ContractedPriceRecordedEvent;
import com.opencrm.common.event.dto.DealClosedEvent;
import com.opencrm.common.event.dto.DealCreatedEvent;
import com.opencrm.common.event.dto.DealRegisteredEvent;
import com.opencrm.common.event.dto.DealStageChangedEvent;
import com.opencrm.common.event.dto.DecisionRecordedEvent;
import com.opencrm.common.event.dto.DiscountApprovalRequiredEvent;
import com.opencrm.common.event.dto.DocumentRenderedEvent;
import com.opencrm.common.event.dto.ExceptionRecordedEvent;
import com.opencrm.common.event.dto.PriceCalculatedEvent;
import com.opencrm.common.event.dto.HierarchyChangedEvent;
import com.opencrm.common.event.dto.LegalHoldPlacedEvent;
import com.opencrm.common.event.dto.OrganizationCreatedEvent;
import com.opencrm.common.event.dto.PolicyDefinedEvent;
import com.opencrm.common.event.dto.LinesPricedEvent;
import com.opencrm.common.event.dto.ModelVersionCreatedEvent;
import com.opencrm.common.event.dto.ObligationFulfilledEvent;
import com.opencrm.common.event.dto.OptionSelectedEvent;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.common.event.dto.PriceBookPublishedEvent;
import com.opencrm.common.event.dto.PricingProcedureReleasedEvent;
import com.opencrm.common.event.dto.ProductCatalogLifecycleEvent;
import com.opencrm.common.event.dto.ProductClassifiedEvent;
import com.opencrm.common.event.dto.ProductDefinedEvent;
import com.opencrm.common.event.dto.ProductRetiredEvent;
import com.opencrm.common.event.dto.ProductRevisedEvent;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.common.event.dto.QuoteCreatedEvent;
import com.opencrm.common.event.dto.QuoteEvaluatedEvent;
import com.opencrm.common.event.dto.QuoteExpiredEvent;
import com.opencrm.common.event.dto.QuoteLineAddedEvent;
import com.opencrm.common.event.dto.QuotePricedEvent;
import com.opencrm.common.event.dto.QuoteRevisedEvent;
import com.opencrm.common.event.dto.RampAppliedEvent;
import com.opencrm.common.event.dto.RegistrationApprovedEvent;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.common.event.dto.RoleAssignedEvent;
import com.opencrm.common.event.dto.SignatureCompletedEvent;
import com.opencrm.common.event.dto.SolutionDerivedEvent;
import com.opencrm.common.event.dto.SubscriptionActivatedEvent;
import com.opencrm.common.event.dto.SubscriptionRenewalEligibleEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.common.event.dto.TerritoryAssignedEvent;
import com.opencrm.common.event.dto.UsageIngestedEvent;
import com.opencrm.common.event.dto.UsageRatedEvent;
import com.opencrm.common.event.dto.AssetAmendedEvent;
import com.opencrm.common.event.dto.AssetAuditEvent;
import com.opencrm.common.event.dto.AssetCreatedEvent;
import com.opencrm.common.event.dto.AssetSupersededEvent;
import com.opencrm.common.event.dto.AssetTerminatedEvent;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The published language of CPQ domain events (ADR-011) and the contract for what is on the wire (ADR-018 D5).
 *
 * <p>Each entry maps one Kafka topic to its registry event type, version, owning service and the payload class the
 * owner actually publishes. The registry is enforced in both directions:
 * <ul>
 *   <li>{@link OutboxEventPublisher} accepts only an entry from here, only a {@link Status#PUBLISHED} one, and only a
 *       payload of its class. A topic cannot be published without being registered.</li>
 *   <li>{@code EventContractFitnessTest} scans the services: every PUBLISHED entry has exactly one publish call site,
 *       in its owning service (D9), and a RESERVED entry has none.</li>
 * </ul>
 *
 * <p>Adding a field to a payload is not breaking. Payload classes ignore unknown properties, so a consumer built
 * against an older copy keeps working. A breaking change needs a new {@code eventVersion} and a dual-publish window.
 */
public final class EventContractRegistry {

    private EventContractRegistry() {
    }

    /** ADR-026 D-01 command topic naming pattern: {@code cpq.<context>.command.<verb>}. */
    public static final Pattern COMMAND_TOPIC_PATTERN =
            Pattern.compile("^cpq\\.[a-z][a-z0-9-]*\\.command\\.[a-z][a-z0-9-]*$");

    /** Whether a contract has a producer. */
    public enum Status {
        /** Produced: exactly one publish call site, in the expected producer service. */
        PUBLISHED,
        /** Agreed but not produced. {@link OutboxEventPublisher} refuses it until it is switched to PUBLISHED. */
        RESERVED
    }

    /** ADR-026 contract kind: past-tense domain event vs imperative point-to-point command. */
    public enum Kind {
        EVENT,
        COMMAND
    }

    /**
     * One published-language event or command contract (ADR-018 D5, ADR-026).
     *
     * @param payloadClass the class the producer publishes on {@code topic}; required when PUBLISHED, may be
     *                     {@code null} for a RESERVED contract that has no payload yet
     * @param kind         {@link Kind#EVENT} or {@link Kind#COMMAND}
     * @param producer     the service allowed to publish on {@code topic} (equals {@code owner} for events; may be a
     *                     coordinator such as {@code order-service} for commands)
     * @param successReplyTopic   for {@link Kind#COMMAND}, the paired success reply topic; {@code null} for events
     * @param rejectionReplyTopic for {@link Kind#COMMAND}, the paired rejection reply topic; {@code null} for events
     */
    public record EventContract(
            String eventType,
            int eventVersion,
            String owner,
            String topic,
            Class<?> payloadClass,
            Status status,
            Kind kind,
            String producer,
            String successReplyTopic,
            String rejectionReplyTopic) {

        /** Convenience constructor for {@link Kind#EVENT} contracts (preserves pre-ADR-026 callers). */
        public EventContract(String eventType, int eventVersion, String owner, String topic,
                             Class<?> payloadClass, Status status) {
            this(eventType, eventVersion, owner, topic, payloadClass, status, Kind.EVENT, owner, null, null);
        }

        public EventContract {
            Objects.requireNonNull(eventType, "eventType");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(topic, "topic");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(producer, "producer");
            if (eventVersion < 1) {
                throw new IllegalArgumentException("eventVersion must be at least 1: " + topic);
            }
            if (producer.isBlank()) {
                throw new IllegalArgumentException("producer must not be blank: " + topic);
            }
            if (status == Status.PUBLISHED && payloadClass == null) {
                throw new IllegalArgumentException("A PUBLISHED contract needs its payload class: " + topic);
            }
            if (kind == Kind.EVENT) {
                if (!producer.equals(owner)) {
                    throw new IllegalArgumentException(
                            "EVENT contract producer must equal owner (" + owner + "), got " + producer + ": " + topic);
                }
            } else {
                if (!COMMAND_TOPIC_PATTERN.matcher(topic).matches()) {
                    throw new IllegalArgumentException(
                            "COMMAND topic must match cpq.<context>.command.<verb> (ADR-026 D-01): " + topic);
                }
                if (successReplyTopic == null || successReplyTopic.isBlank()
                        || rejectionReplyTopic == null || rejectionReplyTopic.isBlank()) {
                    throw new IllegalArgumentException(
                            "COMMAND contract must declare non-blank successReplyTopic and rejectionReplyTopic: " + topic);
                }
                if (successReplyTopic.equals(rejectionReplyTopic)) {
                    throw new IllegalArgumentException(
                            "COMMAND successReplyTopic and rejectionReplyTopic must be distinct: " + topic);
                }
            }
        }

        public boolean isPublished() {
            return status == Status.PUBLISHED;
        }

        public boolean isCommand() {
            return kind == Kind.COMMAND;
        }

        /** Service that owns the single outbox publish call site for this contract. */
        public String expectedProducer() {
            return kind == Kind.COMMAND ? producer : owner;
        }
    }

    // --- Published: each has exactly one producer, its owner. -------------------------------------------------------

    public static final EventContract QUOTE_ACCEPTED_V1 = published(
            "QuoteAccepted", "quote-service", KafkaTopics.QUOTE_STATUS_ACCEPTED, QuoteAcceptedEvent.class);

    public static final EventContract DISCOUNT_APPROVAL_REQUIRED_V1 = published(
            "DiscountApprovalRequired", "pricing-service", KafkaTopics.DISCOUNT_APPROVAL_REQUIRED,
            DiscountApprovalRequiredEvent.class);

    /** Quote owns its schedule binding; pricing keeps sole ownership of the legacy discount event (ADR-018 D9). */
    public static final EventContract RAMP_APPROVAL_BINDING_CHANGED_V1 = published(
            "RampApprovalBindingChanged", "quote-service", KafkaTopics.RAMP_APPROVAL_BINDING_CHANGED,
            DiscountApprovalRequiredEvent.class);

    public static final EventContract PRODUCT_RETIRED_V1 = published(
            "ProductRetired", "product-service", KafkaTopics.PRODUCT_STATUS_RETIRED, ProductRetiredEvent.class);

    public static final EventContract PRODUCT_UPDATED_V1 = published(
            "ProductUpdated", "product-service", KafkaTopics.PRODUCT_UPDATED, ProductCatalogLifecycleEvent.class);

    public static final EventContract BUNDLE_STRUCTURE_CHANGED_V1 = published(
            "BundleStructureChanged", "product-service", KafkaTopics.BUNDLE_STRUCTURE_CHANGED,
            ProductCatalogLifecycleEvent.class);

    /** DRG-418 / BC-01-01. DefineProduct: a new Product definition created. */
    public static final EventContract PRODUCT_DEFINED_V1 = published(
            "ProductDefined", "product-service", KafkaTopics.PRODUCT_DEFINED, ProductDefinedEvent.class);

    /** DRG-418 / BC-01-01. ReviseProduct: an existing Product definition revised. */
    public static final EventContract PRODUCT_REVISED_V1 = published(
            "ProductRevised", "product-service", KafkaTopics.PRODUCT_REVISED, ProductRevisedEvent.class);

    /** DRG-421 / BC-01-04. PublishCatalog: immutable catalog version published. */
    public static final EventContract CATALOG_PUBLISHED_V1 = published(
            "CatalogPublished", "product-service", KafkaTopics.CATALOG_PUBLISHED, CatalogPublishedEvent.class);

    /**
     * DRG-314 / BC-18-01. CreateModelVersion: a ModelVersion (tag, change set, content hash) was recorded.
     * Owned by the interim BC-18 host, product-service (ADR-040, Proposed).
     */
    public static final EventContract MODEL_VERSION_CREATED_V1 = published(
            "ModelVersionCreated", "product-service", KafkaTopics.MODEL_VERSION_CREATED,
            ModelVersionCreatedEvent.class);

    /** DRG-493 / BC-15-01. ClassifyProduct: the product's ClassificationRecord was set or replaced. */
    public static final EventContract PRODUCT_CLASSIFIED_V1 = published(
            "ProductClassified", "product-service", KafkaTopics.PRODUCT_CLASSIFIED, ProductClassifiedEvent.class);

    public static final EventContract SUBSCRIPTION_RENEWAL_ELIGIBLE_V1 = published(
            "SubscriptionRenewalEligible", "contract-asset-management", KafkaTopics.SUBSCRIPTION_RENEWAL_ELIGIBLE,
            SubscriptionRenewalEligibleEvent.class);

    public static final EventContract CONFIGURATION_COMMITTED_V1 = published(
            "ConfigurationCommitted", "configuration-engine", KafkaTopics.CONFIGURATION_COMMITTED,
            ConfigurationCommittedEvent.class);

    /** DRG-424 / BC-02-01. Emitted when StartSession creates a configuration session. */
    public static final EventContract CONFIGURATION_SESSION_STARTED_V1 = published(
            "ConfigurationSessionStarted", "configuration-engine", KafkaTopics.CONFIGURATION_SESSION_STARTED,
            ConfigurationSessionStartedEvent.class);

    /**
     * DRG-428 / BC-02-05. FreezeConfiguration: ValidateConfiguration then FreezeConfiguration computes the
     * deterministic ConfigurationHash over selections, catalog version and rule set version, making the
     * configuration immutable so Pricing and Quote can reference it.
     */
    public static final EventContract CONFIGURATION_FROZEN_V1 = published(
            "ConfigurationFrozen", "configuration-engine", KafkaTopics.CONFIGURATION_FROZEN,
            ConfigurationFrozenEvent.class);

    /**
     * DRG-425 / BC-02-02. One event per actual selection change by SelectOption or DeselectOption ({@code action}
     * SELECTED or DESELECTED), written in the selection's transaction by configuration-engine's single emission point.
     * One contract for both commands is recommended, pending owner confirmation
     * (docs/renewals-amendments/prereq/delegated-drg-425-decisions-2026-12-05.md).
     */
    public static final EventContract CONFIGURATION_OPTION_SELECTED_V1 = published(
            "OptionSelected", "configuration-engine", KafkaTopics.CONFIGURATION_OPTION_SELECTED,
            OptionSelectedEvent.class);

    /** Contract/asset owns the transactional rate application and its sole outbox publish site. */
    public static final EventContract RAMP_APPLIED_V1 = published(
            "RampApplied", "contract-asset-management", KafkaTopics.SUBSCRIPTION_RAMP_APPLIED, RampAppliedEvent.class);

    /**
     * DRG-469 / BC-09-01. One event per actual PENDING to ACTIVE transition, written in the activation transaction by
     * contract-asset-management's single emission point ({@code SubscriptionActivationService}), which both the HTTP
     * activate path and the ERP sync job use. Owner GO for exactly this contract: 2026-12-03 (Decision model, OQ1 A),
     * registered PUBLISHED with its first producer (option C). Not the ADR-026 command reply yet: no
     * {@code ActivateSubscription} command or {@code SubscriptionActivationRejected} exists.
     */
    public static final EventContract SUBSCRIPTION_ACTIVATED_V1 = published(
            "SubscriptionActivated", "contract-asset-management", KafkaTopics.SUBSCRIPTION_ACTIVATED,
            SubscriptionActivatedEvent.class);

    public static final EventContract QUOTE_APPROVAL_REJECTED_V1 = published(
            "QuoteApprovalRejected", "approval-routing", KafkaTopics.QUOTE_APPROVAL_REJECTED,
            ApprovalRejectedEvent.class);

    /** Minimal S2 audit publication; the later S6 lifecycle catalog remains separately gated. */
    public static final EventContract AMENDMENT_AUDIT_RECORDED_V1 = published(
            "AmendmentAuditRecorded", "contract-asset-management", KafkaTopics.AMENDMENT_DOCUMENT_AUDIT,
            AmendmentAuditEvent.class);

    // --- Reserved: agreed, not produced. ----------------------------------------------------------------------------

    public static final EventContract PRICE_CALCULATED_V1 = reserved(
            "PriceCalculated", "pricing-service", KafkaTopics.PRICE_CALCULATED, PriceCalculatedEvent.class);

    public static final EventContract CONTRACT_EXECUTED_V1 = reserved(
            "ContractExecuted", "contract-asset-management", KafkaTopics.CONTRACT_EXECUTED,
            ContractExecutedEvent.class);

    public static final EventContract APPROVAL_STEP_DECIDED_V1 = reserved(
            "ApprovalStepDecided", "approval-routing", KafkaTopics.APPROVAL_STEP_DECIDED, null);

    public static final EventContract APPROVAL_OUTCOME_COMPLETED_V1 = reserved(
            "ApprovalOutcomeCompleted", "approval-routing", KafkaTopics.APPROVAL_OUTCOME_COMPLETED, null);

    public static final EventContract RULE_SET_PUBLISHED_V1 = reserved(
            "RuleSetPublished", "pricing-service", KafkaTopics.RULE_SET_PUBLISHED, null);

    /** AccountCreated from BC-12-01. Appended; existing contracts keep their order. */
    public static final EventContract ORGANIZATION_CREATED_V1 = published(
            "OrganizationCreated", "crm-service", KafkaTopics.ORGANIZATION_CREATED, OrganizationCreatedEvent.class);

    public static final EventContract CONTACT_CREATED_V1 = published(
            "ContactCreated", "crm-service", KafkaTopics.CONTACT_CREATED, ContactCreatedEvent.class);

    /**
     * DRG-308 / BC-19-04. RecordConsent and RevokeConsent both publish this contract; {@code status} says which.
     * One contract, not a separate revoke event, pending owner confirmation.
     */
    public static final EventContract CONSENT_RECORDED_V1 = published(
            "ConsentRecorded", "crm-service", KafkaTopics.CONSENT_RECORDED, ConsentRecordedEvent.class);

    public static final EventContract DEAL_STAGE_CHANGED_V1 = published(
            "DealStageChanged", "crm-service", KafkaTopics.DEAL_STAGE_CHANGED, DealStageChangedEvent.class);

    public static final EventContract DEAL_CLOSED_V1 = published(
            "DealClosed", "crm-service", KafkaTopics.DEAL_CLOSED, DealClosedEvent.class);

    /**
     * DRG-485 / BC-13-01. DealCreated is OpportunityCreated. DealStageChanged and DealClosed remain the
     * stage and close contracts; this is not a second StageAdvanced or OpportunityClosed.
     */
    public static final EventContract DEAL_CREATED_V1 = published(
            "DealCreated", "crm-service", KafkaTopics.DEAL_CREATED, DealCreatedEvent.class);

    /** DRG-482 / BC-12-02. One event when an account parent link is created or changed. */
    public static final EventContract HIERARCHY_CHANGED_V1 = published(
            "HierarchyChanged", "crm-service", KafkaTopics.HIERARCHY_CHANGED, HierarchyChangedEvent.class);

    /** DRG-654. One asset created per activated contract line. */
    public static final EventContract ASSET_CREATED_V1 = published(
            "AssetCreated", "contract-asset-management", KafkaTopics.ASSET_CREATED, AssetCreatedEvent.class);

    /** DRG-654. Audit of that creation, same transaction, separate contract. */
    public static final EventContract ASSET_AUDIT_RECORDED_V1 = published(
            "AssetAuditRecorded", "contract-asset-management", KafkaTopics.ASSET_AUDIT, AssetAuditEvent.class);

    /** DRG-655. ChangeLine Update. */
    public static final EventContract ASSET_AMENDED_V1 = published(
            "AssetAmended", "contract-asset-management", KafkaTopics.ASSET_AMENDED, AssetAmendedEvent.class);

    /** DRG-655. ChangeLine Remove or Terminate. */
    public static final EventContract ASSET_TERMINATED_V1 = published(
            "AssetTerminated", "contract-asset-management", KafkaTopics.ASSET_TERMINATED, AssetTerminatedEvent.class);

    /** DRG-655. ChangeLine Swap or Upgrade, published after the successor row is saved. */
    public static final EventContract ASSET_SUPERSEDED_V1 = published(
            "AssetSuperseded", "contract-asset-management", KafkaTopics.ASSET_SUPERSEDED, AssetSupersededEvent.class);

    /** DRG-483. One territory and segment assignment for an account. */
    public static final EventContract TERRITORY_ASSIGNED_V1 = published(
            "TerritoryAssigned", "crm-service", KafkaTopics.TERRITORY_ASSIGNED, TerritoryAssignedEvent.class);

    /** DRG-484. CRM-owned rows are repointed in this service; other services consume the event. */
    public static final EventContract ACCOUNTS_MERGED_V1 = published(
            "AccountsMerged", "crm-service", KafkaTopics.ACCOUNTS_MERGED, AccountsMergedEvent.class);

    /** DRG-487 / BC-13-03. Advisory solution from a guided selling session. Does not close the deal. */
    public static final EventContract SOLUTION_DERIVED_V1 = published(
            "SolutionDerived", "crm-service", KafkaTopics.SOLUTION_DERIVED, SolutionDerivedEvent.class);

    /**
     * DRG-313 / BC-20-05. PlaceLegalHold: a new active hold on one CRM record. Re-placing an already active hold
     * emits nothing. Release has no contract yet. Recommended, pending owner confirmation.
     */
    public static final EventContract LEGAL_HOLD_PLACED_V1 = published(
            "LegalHoldPlaced", "crm-service", KafkaTopics.LEGAL_HOLD_PLACED, LegalHoldPlacedEvent.class);

    /** DRG-441 / BC-04-01. A commercial policy version (discount/margin/term/clause thresholds) is defined. */
    public static final EventContract POLICY_DEFINED_V1 = published(
            "PolicyDefined", "approval-routing", KafkaTopics.POLICY_DEFINED, PolicyDefinedEvent.class);

    /** DRG-442 / BC-04-02. EvaluateQuote recorded a verdict and its breach explanations. */
    public static final EventContract QUOTE_EVALUATED_V1 = published(
            "QuoteEvaluated", "approval-routing", KafkaTopics.QUOTE_EVALUATED, QuoteEvaluatedEvent.class);

    /** DRG-443 / BC-04-03. SubmitForApproval created the requests for one matrix route. */
    public static final EventContract APPROVAL_REQUESTED_V1 = published(
            "ApprovalRequested", "approval-routing", KafkaTopics.APPROVAL_REQUESTED, ApprovalRequestedEvent.class);

    /** DRG-445 / BC-04-05. RecordException persisted a time-boxed exception for one quote version and policy. */
    public static final EventContract EXCEPTION_RECORDED_V1 = published(
            "ExceptionRecorded", "approval-routing", KafkaTopics.EXCEPTION_RECORDED, ExceptionRecordedEvent.class);

    /** DRG-307 / BC-19-03. AssignRole gave a principal a role. */
    public static final EventContract ROLE_ASSIGNED_V1 = published(
            "RoleAssigned", "authorization-service", KafkaTopics.ROLE_ASSIGNED, RoleAssignedEvent.class);

    /** DRG-431 / BC-03-01. One event per price book version publish. */
    public static final EventContract PRICE_BOOK_PUBLISHED_V1 = published(
            "PriceBookPublished", "pricebook-service", KafkaTopics.PRICE_BOOK_PUBLISHED, PriceBookPublishedEvent.class);

    /**
     * DRG-457 / BC-06-04. Every required signer completed an e-signature envelope, behind the ACL in
     * {@code com.opencrm.contract.signature.acl}. Owned by contract-asset-management: e-signature coordination sits
     * in the Govern &amp; Contract phase alongside amendment/asset lifecycle, which this service already owns.
     */
    public static final EventContract SIGNATURE_COMPLETED_V1 = published(
            "SignatureCompleted", "contract-asset-management", KafkaTopics.SIGNATURE_COMPLETED,
            SignatureCompletedEvent.class);

    /**
     * DRG-447 / BC-05-01. CreateQuote: a quote created from an opportunity or account. {@code cpq.quote.created} had
     * neither a producer nor a contract and was removed on 2026-09-22 (see {@link KafkaTopics}); it is PUBLISHED
     * again now that this wave is planned.
     */
    public static final EventContract QUOTE_CREATED_V1 = published(
            "QuoteCreated", "quote-service", KafkaTopics.QUOTE_CREATED, QuoteCreatedEvent.class);

    /**
     * DRG-451 / BC-05-05. ExpireQuote: a SENT quote moved to EXPIRED, manually or by the scheduled sweep, written in
     * the same transaction by quote-service's single emission point. Registered PUBLISHED with its first producer;
     * recommended, pending owner confirmation (docs/renewals-amendments/prereq/delegated-drg-451-decisions-2026-12-05.md).
     */
    public static final EventContract QUOTE_EXPIRED_V1 = published(
            "QuoteExpired", "quote-service", KafkaTopics.QUOTE_EXPIRED, QuoteExpiredEvent.class);

    /** DRG-444 / BC-04-04. Approve, with the approver's comment. */
    public static final EventContract APPROVAL_GRANTED_V1 = published(
            "ApprovalGranted", "approval-routing", KafkaTopics.APPROVAL_GRANTED, ApprovalGrantedEvent.class);

    /**
     * DRG-444 / BC-04-04. Reject, with the approver's comment. The older
     * {@link #QUOTE_APPROVAL_REJECTED_V1} contract stays published as well.
     */
    public static final EventContract APPROVAL_REJECTED_V1 = published(
            "ApprovalRejected", "approval-routing", KafkaTopics.APPROVAL_REJECTED, ApprovalRejected.class);

    /** DRG-444 / BC-04-04. SLA breach advanced the request along its escalation path. */
    public static final EventContract APPROVAL_ESCALATED_V1 = published(
            "ApprovalEscalated", "approval-routing", KafkaTopics.APPROVAL_ESCALATED,
            ApprovalEscalatedEvent.class);

    /** DRG-432 / BC-03-02. One event per pricing procedure version release. */
    public static final EventContract PRICING_PROCEDURE_RELEASED_V1 = published(
            "PricingProcedureReleased", "pricing-service", KafkaTopics.PRICING_PROCEDURE_RELEASED,
            PricingProcedureReleasedEvent.class);

    /** DRG-433 / BC-03-03. One event per PriceLines call. */
    public static final EventContract LINES_PRICED_V1 = published(
            "LinesPriced", "pricing-service", KafkaTopics.LINES_PRICED, LinesPricedEvent.class);

    /** DRG-436 / BC-03-06. One event per contracted price recorded. */
    public static final EventContract CONTRACTED_PRICE_RECORDED_V1 = published(
            "ContractedPriceRecorded", "pricing-service", KafkaTopics.CONTRACTED_PRICE_RECORDED,
            ContractedPriceRecordedEvent.class);

    /**
     * DRG-310 / BC-20-02. RecordDecision: one DecisionRecord persisted per ApprovalGranted or ApprovalRejected,
     * written in the record's transaction by the decision ledger's single emission point. approval-routing hosts the
     * ledger until BC-20 has its own service; recommended, pending owner confirmation
     * (docs/renewals-amendments/prereq/delegated-drg-310-decisions-2026-12-05.md).
     */
    public static final EventContract DECISION_RECORDED_V1 = published(
            "DecisionRecorded", "approval-routing", KafkaTopics.DECISION_RECORDED, DecisionRecordedEvent.class);

    /**
     * DRG-448 / BC-05-02. AddLine: one event per line added, written in the add's transaction by quote-service's
     * single emission point. Registered PUBLISHED with its first producer; recommended, pending owner confirmation
     * (docs/renewals-amendments/prereq/delegated-drg-448-decisions-2026-12-05.md).
     */
    public static final EventContract QUOTE_LINE_ADDED_V1 = published(
            "QuoteLineAdded", "quote-service", KafkaTopics.QUOTE_LINE_ADDED, QuoteLineAddedEvent.class);

    /**
     * DRG-449 / BC-05-03. RequestPricing: one event per successful calculate, written in the calculate's transaction
     * by quote-service's single emission point. Registered PUBLISHED with its first producer; recommended, pending
     * owner confirmation (docs/renewals-amendments/prereq/delegated-drg-449-decisions-2026-12-05.md).
     */
    public static final EventContract QUOTE_PRICED_V1 = published(
            "QuotePriced", "quote-service", KafkaTopics.QUOTE_PRICED, QuotePricedEvent.class);

    /** DRG-456 / BC-06-03. RenderDocument: one event per stored rendition file. */
    public static final EventContract DOCUMENT_RENDERED_V1 = published(
            "DocumentRendered", "document-generation", KafkaTopics.DOCUMENT_RENDERED, DocumentRenderedEvent.class);

    /** DRG-420 / BC-01-03. ComposeBundle: a bundle's component structure was (re)defined. */
    public static final EventContract BUNDLE_COMPOSED_V1 = published(
            "BundleComposed", "product-service", KafkaTopics.BUNDLE_COMPOSED, BundleComposedEvent.class);

    /**
     * DRG-450 / BC-05-04. ReviseQuote: one event per revision, written in the revision's transaction by
     * quote-service's single emission point. Registered PUBLISHED with its first producer; recommended, pending
     * owner confirmation (docs/renewals-amendments/prereq/delegated-drg-450-decisions-2026-12-05.md).
     */
    public static final EventContract QUOTE_REVISED_V1 = published(
            "QuoteRevised", "quote-service", KafkaTopics.QUOTE_REVISED, QuoteRevisedEvent.class);

    /**
     * DRG-463 / BC-07-06. FulfilObligation: written to the outbox in the transaction that moves the obligation from
     * OPEN to FULFILLED. PUBLISHED with its single producer in contract-asset-management.
     */
    public static final EventContract OBLIGATION_FULFILLED_V1 = published(
            "ObligationFulfilled", "contract-asset-management", KafkaTopics.OBLIGATION_FULFILLED,
            ObligationFulfilledEvent.class);

    /**
     * DRG-462 / BC-07-05. CreateRenewalOpportunity: a renewal opportunity was created for an expiring contract with
     * BC-09 uplift rules applied. Promoted to PUBLISHED in Wave 04 alongside contract-asset-management's single
     * outbox publish site ({@code OutboxRenewalOpportunityEventPublisher}, DEC-006 OD-W03-3).
     */
    public static final EventContract RENEWAL_OPPORTUNITY_CREATED_V1 = published(
            "RenewalOpportunityCreated", "contract-asset-management", KafkaTopics.RENEWAL_OPPORTUNITY_CREATED,
            RenewalOpportunityCreatedEvent.class);

    // --- Order Orchestration (DRG-464 / BC-08-01 / ADR-026) ---------------------------------------------------------

    /** DRG-464 / BC-08-01. Order persisted in SUBMITTED state with 1:1 OrderLine rows (SubmitOrder success reply). */
    public static final EventContract ORDER_SUBMITTED_V1 = published(
            "OrderSubmitted", "order-service", KafkaTopics.ORDER_SUBMITTED, OrderSubmittedEvent.class);

    /** DRG-464 / BC-08-01. SubmitOrder rejected (invalid payload or cross-tenant mismatch). */
    public static final EventContract ORDER_SUBMISSION_REJECTED_V1 = published(
            "OrderSubmissionRejected", "order-service", KafkaTopics.ORDER_SUBMISSION_REJECTED,
            OrderSubmissionRejectedEvent.class);

    /** DRG-464 / BC-08-01. Order cancelled (or confirmed cancelled/absent idempotently; CancelOrder success reply). */
    public static final EventContract ORDER_CANCELLED_V1 = published(
            "OrderCancelled", "order-service", KafkaTopics.ORDER_CANCELLED, OrderCancelledEvent.class);

    /** DRG-464 / BC-08-01. CancelOrder rejected (order already FULFILLED or cross-tenant mismatch). */
    public static final EventContract ORDER_CANCELLATION_REJECTED_V1 = published(
            "OrderCancellationRejected", "order-service", KafkaTopics.ORDER_CANCELLATION_REJECTED,
            OrderCancellationRejectedEvent.class);

    /** DRG-464 / BC-08-01 / ADR-026. Q2R saga command to submit an order for an accepted quote. */
    public static final EventContract SUBMIT_ORDER_V1 = publishedCommand(
            "SubmitOrder", "order-service", "order-service", KafkaTopics.ORDER_COMMAND_SUBMIT,
            SubmitOrderCommand.class, KafkaTopics.ORDER_SUBMITTED, KafkaTopics.ORDER_SUBMISSION_REJECTED);

    /** DRG-464 / BC-08-01 / ADR-026. Q2R saga compensation command to cancel an order. */
    public static final EventContract CANCEL_ORDER_V1 = publishedCommand(
            "CancelOrder", "order-service", "order-service", KafkaTopics.ORDER_COMMAND_CANCEL,
            CancelOrderCommand.class, KafkaTopics.ORDER_CANCELLED, KafkaTopics.ORDER_CANCELLATION_REJECTED);

    // --- Usage Metering & Rating (DRG-470 / DRG-471 / BC-09-02 / BC-09-03; RESERVED until Wave 10) -----------------

    /**
     * DRG-470 / BC-09-02. An idempotent usage meter reading was ingested for a subscription commitment. Promoted to
     * PUBLISHED in Wave 10 atomically with contract-asset-management's single outbox emitter
     * ({@code OutboxUsageIngestionEventPublisher}).
     */
    public static final EventContract USAGE_INGESTED_V1 = published(
            "UsageIngested", "contract-asset-management", KafkaTopics.USAGE_INGESTED, UsageIngestedEvent.class);

    /**
     * DRG-471 / BC-09-03. Period usage was deterministically rated against a pinned RateTier schedule. Promoted to
     * PUBLISHED in Wave 10 atomically with contract-asset-management's single outbox emitter
     * ({@code OutboxUsageRatedEventPublisher}).
     */
    public static final EventContract USAGE_RATED_V1 = published(
            "UsageRated", "contract-asset-management", KafkaTopics.USAGE_RATED, UsageRatedEvent.class);

    // --- Partner Deal Registration (DRG-498 / BC-16-03; RESERVED in Wave 35, promoted to PUBLISHED in Wave 36) -----

    /**
     * DRG-498 / BC-16-03. A partner registered a deal against a customer account. Staged as {@link Status#RESERVED}
     * in Wave 35 ({@code DEC-032}) and promoted to {@link Status#PUBLISHED} in Wave 36 alongside {@code crm-service}'s
     * single outbox emitter.
     */
    public static final EventContract DEAL_REGISTERED_V1 = published(
            "DealRegistered", "crm-service", KafkaTopics.DEAL_REGISTERED, DealRegisteredEvent.class);

    /**
     * DRG-498 / BC-16-03. A partner deal registration was approved. Staged as {@link Status#RESERVED} in Wave 35
     * ({@code DEC-032}) and promoted to {@link Status#PUBLISHED} in Wave 36 alongside {@code crm-service}'s single
     * outbox emitter.
     */
    public static final EventContract REGISTRATION_APPROVED_V1 = published(
            "RegistrationApproved", "crm-service", KafkaTopics.REGISTRATION_APPROVED, RegistrationApprovedEvent.class);

    private static final List<EventContract> ALL = List.of(
            QUOTE_ACCEPTED_V1,
            AMENDMENT_AUDIT_RECORDED_V1,
            RAMP_APPLIED_V1,
            SUBSCRIPTION_ACTIVATED_V1,
            DISCOUNT_APPROVAL_REQUIRED_V1,
            RAMP_APPROVAL_BINDING_CHANGED_V1,
            PRODUCT_RETIRED_V1,
            PRODUCT_UPDATED_V1,
            BUNDLE_STRUCTURE_CHANGED_V1,
            PRODUCT_DEFINED_V1,
            PRODUCT_REVISED_V1,
            CATALOG_PUBLISHED_V1,
            MODEL_VERSION_CREATED_V1,
            PRODUCT_CLASSIFIED_V1,
            SUBSCRIPTION_RENEWAL_ELIGIBLE_V1,
            CONFIGURATION_COMMITTED_V1,
            CONFIGURATION_SESSION_STARTED_V1,
            QUOTE_APPROVAL_REJECTED_V1,
            PRICE_CALCULATED_V1,
            CONTRACT_EXECUTED_V1,
            APPROVAL_STEP_DECIDED_V1,
            APPROVAL_OUTCOME_COMPLETED_V1,
            RULE_SET_PUBLISHED_V1,
            ORGANIZATION_CREATED_V1,
            CONTACT_CREATED_V1,
            DEAL_STAGE_CHANGED_V1,
            DEAL_CLOSED_V1,
            DEAL_CREATED_V1,
            ASSET_CREATED_V1,
            ASSET_AUDIT_RECORDED_V1,
            ASSET_AMENDED_V1,
            ASSET_TERMINATED_V1,
            ASSET_SUPERSEDED_V1,
            HIERARCHY_CHANGED_V1,
            TERRITORY_ASSIGNED_V1,
            ACCOUNTS_MERGED_V1,
            SOLUTION_DERIVED_V1,
            LEGAL_HOLD_PLACED_V1,
            POLICY_DEFINED_V1,
            QUOTE_EVALUATED_V1,
            APPROVAL_REQUESTED_V1,
            EXCEPTION_RECORDED_V1,
            ROLE_ASSIGNED_V1,
            CONFIGURATION_FROZEN_V1,
            CONFIGURATION_OPTION_SELECTED_V1,
            PRICE_BOOK_PUBLISHED_V1,
            SIGNATURE_COMPLETED_V1,
            QUOTE_CREATED_V1,
            QUOTE_EXPIRED_V1,
            APPROVAL_GRANTED_V1,
            APPROVAL_REJECTED_V1,
            APPROVAL_ESCALATED_V1,
            PRICING_PROCEDURE_RELEASED_V1,
            LINES_PRICED_V1,
            CONTRACTED_PRICE_RECORDED_V1,
            DECISION_RECORDED_V1,
            QUOTE_LINE_ADDED_V1,
            QUOTE_PRICED_V1,
            CONSENT_RECORDED_V1,
            DOCUMENT_RENDERED_V1,
            BUNDLE_COMPOSED_V1,
            QUOTE_REVISED_V1,
            OBLIGATION_FULFILLED_V1,
            RENEWAL_OPPORTUNITY_CREATED_V1,
            ORDER_SUBMITTED_V1,
            ORDER_SUBMISSION_REJECTED_V1,
            ORDER_CANCELLED_V1,
            ORDER_CANCELLATION_REJECTED_V1,
            SUBMIT_ORDER_V1,
            CANCEL_ORDER_V1,
            USAGE_INGESTED_V1,
            USAGE_RATED_V1,
            DEAL_REGISTERED_V1,
            REGISTRATION_APPROVED_V1);

    /** Every registered contract, published and reserved. */
    public static List<EventContract> all() {
        return ALL;
    }

    /** The contract registered for a topic, if any. */
    public static Optional<EventContract> forTopic(String topic) {
        return ALL.stream().filter(contract -> contract.topic().equals(topic)).findFirst();
    }

    private static EventContract published(String eventType, String owner, String topic, Class<?> payloadClass) {
        return new EventContract(eventType, 1, owner, topic, payloadClass, Status.PUBLISHED);
    }

    private static EventContract reserved(String eventType, String owner, String topic, Class<?> payloadClass) {
        return new EventContract(eventType, 1, owner, topic, payloadClass, Status.RESERVED);
    }

    private static EventContract publishedCommand(
            String eventType,
            String producer,
            String owner,
            String topic,
            Class<?> payloadClass,
            String successReplyTopic,
            String rejectionReplyTopic) {
        return new EventContract(
                eventType, 1, owner, topic, payloadClass, Status.PUBLISHED,
                Kind.COMMAND, producer, successReplyTopic, rejectionReplyTopic);
    }
}

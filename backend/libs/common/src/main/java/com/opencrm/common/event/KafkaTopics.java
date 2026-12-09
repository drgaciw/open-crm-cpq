package com.opencrm.common.event;

/**
 * Kafka topic constants for CPQ event-driven architecture.
 * All cross-service state propagation uses these topics with Transactional Outbox pattern.
 *
 * <p>ADR-018 D5: every constant here has an {@link EventContractRegistry} entry, PUBLISHED or RESERVED, and
 * {@code EventContractRegistryTest} keeps the two in step. A new topic is added with its contract. The 15 names that had
 * neither a producer nor a contract (for example {@code cpq.quote.created} and the AMCP event mesh topics of the held
 * agent Kafka work, #241) were removed on 2026-09-22. They come back as RESERVED contracts when their wave is planned.
 */
public final class KafkaTopics {

    private KafkaTopics() {
        // Utility class
    }

    // Product Catalog Events
    public static final String PRODUCT_STATUS_RETIRED = "cpq.product.status.retired";
    public static final String PRODUCT_UPDATED = "cpq.product.updated";
    public static final String BUNDLE_STRUCTURE_CHANGED = "cpq.product.bundle.structure.changed";
    /** DRG-418 / BC-01-01. A new Product definition (DefineProduct). */
    public static final String PRODUCT_DEFINED = "cpq.product.defined";
    /** DRG-418 / BC-01-01. An existing Product definition revised (ReviseProduct). */
    public static final String PRODUCT_REVISED = "cpq.product.revised";
    /** DRG-421 / BC-01-04. PublishCatalog: an immutable catalog version was published. */
    public static final String CATALOG_PUBLISHED = "cpq.catalog.published";
    /** DRG-314 / BC-18-01. CreateModelVersion: a ModelVersion was recorded for a catalog, rule set, procedure or policy. */
    public static final String MODEL_VERSION_CREATED = "cpq.model-version.created";
    /** DRG-493 / BC-15-01. ClassifyProduct: a product's export classification (ECCN, HS code, origin) was set. */
    public static final String PRODUCT_CLASSIFIED = "cpq.product.classified";

    // Configuration Events
    public static final String CONFIGURATION_COMMITTED = "cpq.configuration.committed";
    /** DRG-424 / BC-02-01. Emitted when a configuration session is started (StartSession). */
    public static final String CONFIGURATION_SESSION_STARTED = "cpq.configuration.session.started";
    /** DRG-428 / BC-02-05. Emitted when FreezeConfiguration makes a validated configuration immutable. */
    public static final String CONFIGURATION_FROZEN = "cpq.configuration.frozen";
    /** DRG-425 / BC-02-02. SelectOption or DeselectOption changed a session's selections (action field). */
    public static final String CONFIGURATION_OPTION_SELECTED = "cpq.configuration.option.selected";

    // Pricing Events
    public static final String DISCOUNT_APPROVAL_REQUIRED = "cpq.discount.approval.required";
    public static final String PRICE_CALCULATED = "cpq.price.calculated";
    public static final String RULE_SET_PUBLISHED = "cpq.pricing.ruleset.published";

    // Quote Events
    public static final String QUOTE_STATUS_ACCEPTED = "cpq.quote.status.accepted";
    public static final String QUOTE_APPROVAL_REJECTED = "cpq.quote.approval.rejected";
    public static final String RAMP_APPROVAL_BINDING_CHANGED = "cpq.quote.ramp.approval.binding.changed";
    /**
     * DRG-447 / BC-05-01. CreateQuote: a new quote created from an opportunity or account. This is the same name
     * that was removed on 2026-09-22 for having no producer or contract (see the class javadoc); it comes back here
     * as PUBLISHED now that its wave (DRG-447) is planned.
     */
    public static final String QUOTE_CREATED = "cpq.quote.created";
    /** DRG-451 / BC-05-05. ExpireQuote: a SENT quote moved to EXPIRED (manual or scheduled). */
    public static final String QUOTE_EXPIRED = "cpq.quote.expired";
    /** DRG-448 / BC-05-02. AddLine: a line was added to a quote. */
    public static final String QUOTE_LINE_ADDED = "cpq.quote.line.added";
    /** DRG-449 / BC-05-03. RequestPricing: a quote was priced by calculate. */
    public static final String QUOTE_PRICED = "cpq.quote.priced";
    /** DRG-450 / BC-05-04. ReviseQuote: a quote version was frozen and the quote reopened as the next one. */
    public static final String QUOTE_REVISED = "cpq.quote.revised";

    // Approval Events
    public static final String APPROVAL_STEP_DECIDED = "cpq.approval.step.decided";
    public static final String APPROVAL_OUTCOME_COMPLETED = "cpq.approval.outcome.completed";

    // Contract/Asset Events
    public static final String AMENDMENT_DOCUMENT_AUDIT = "cpq.amendment.document.audit";
    public static final String SUBSCRIPTION_RAMP_APPLIED = "cpq.subscription.ramp.applied";
    public static final String SUBSCRIPTION_RENEWAL_ELIGIBLE = "cpq.subscription.renewal.eligible";
    /** DRG-469 / BC-09-01. A subscription moved PENDING to ACTIVE (one event per actual transition). */
    public static final String SUBSCRIPTION_ACTIVATED = "cpq.subscription.activated";
    public static final String CONTRACT_EXECUTED = "cpq.contract.executed";
    /** DRG-462 / BC-07-05. CreateRenewalOpportunity: a renewal opportunity was created for an expiring contract. */
    public static final String RENEWAL_OPPORTUNITY_CREATED = "cpq.contract.renewal-opportunity.created";

    // CRM domain events (DRG-510). Appended so existing constants keep their order.
    public static final String ORGANIZATION_CREATED = "cpq.crm.organization.created";
    public static final String CONTACT_CREATED = "cpq.crm.contact.created";
    public static final String DEAL_STAGE_CHANGED = "cpq.crm.deal.stage.changed";
    public static final String DEAL_CLOSED = "cpq.crm.deal.closed";
    /** DRG-485. OpportunityCreated. Deal is the opportunity. */
    public static final String DEAL_CREATED = "cpq.crm.deal.created";

    /** DRG-654. Installed-base asset created from an activated contract line. */
    public static final String ASSET_CREATED = "cpq.asset.created";
    /** DRG-654. Audit of an asset creation. */
    public static final String ASSET_AUDIT = "cpq.asset.audit";
    /** DRG-655. ChangeLine Update applied to an installed asset. */
    public static final String ASSET_AMENDED = "cpq.asset.amended";
    /** DRG-655. ChangeLine Remove or Terminate applied to an installed asset. */
    public static final String ASSET_TERMINATED = "cpq.asset.terminated";
    /** DRG-655. ChangeLine Swap or Upgrade. The successor row exists before this event. */
    public static final String ASSET_SUPERSEDED = "cpq.asset.superseded";

    /** DRG-482 / BC-12-02. Account parent link created or changed. */
    public static final String HIERARCHY_CHANGED = "cpq.crm.account.hierarchy-changed";

    /** DRG-483. Territory and segment assigned to an account (organization). */
    public static final String TERRITORY_ASSIGNED = "cpq.crm.account.territory-assigned";

    /** DRG-484. One organization merged into an explicitly chosen survivor. */
    public static final String ACCOUNTS_MERGED = "cpq.crm.account.merged";

    /** DRG-308 / BC-19-04. Consent for one purpose recorded on a contact, or revoked (status field). */
    public static final String CONSENT_RECORDED = "cpq.crm.contact.consent-recorded";

    /** DRG-487 / BC-13-03. Advisory solution derived from a guided selling session. */
    public static final String SOLUTION_DERIVED = "cpq.crm.opportunity.solution-derived";

    /** DRG-313 / BC-20-05. A legal hold was placed on a CRM record; retention purge must skip it. */
    public static final String LEGAL_HOLD_PLACED = "cpq.crm.retention.legal-hold-placed";

    /** DRG-441 / BC-04-01. A commercial policy version (discount/margin/term/clause thresholds) is defined. */
    public static final String POLICY_DEFINED = "cpq.approval.policy.defined";

    /** DRG-442 / BC-04-02. A quote version was evaluated against commercial policy. */
    public static final String QUOTE_EVALUATED = "cpq.approval.quote.evaluated";

    /** DRG-443 / BC-04-03. SubmitForApproval created the requests for one matrix route. */
    public static final String APPROVAL_REQUESTED = "cpq.approval.requested";

    /** DRG-445 / BC-04-05. A time-boxed exception was recorded for one quote version and policy. */
    public static final String EXCEPTION_RECORDED = "cpq.approval.policy.exception-recorded";

    /** DRG-307 / BC-19-03. AssignRole gave a principal a role. */
    public static final String ROLE_ASSIGNED = "cpq.authorization.role.assigned";

    /** DRG-431 / BC-03-01. A price book version was published. */
    public static final String PRICE_BOOK_PUBLISHED = "cpq.pricebook.published";

    /** DRG-457 / BC-06-04. Every required signer completed an e-signature envelope. */
    public static final String SIGNATURE_COMPLETED = "cpq.contract.signature.completed";

    /** DRG-444 / BC-04-04. An approver granted the request. */
    public static final String APPROVAL_GRANTED = "cpq.approval.granted";

    /**
     * DRG-444 / BC-04-04. An approver rejected the request. Distinct from
     * {@link #QUOTE_APPROVAL_REJECTED}, which stays the older published contract.
     */
    public static final String APPROVAL_REJECTED = "cpq.approval.rejected";

    /** DRG-444 / BC-04-04. The SLA window elapsed and the request followed its escalation path. */
    public static final String APPROVAL_ESCALATED = "cpq.approval.escalated";

    /** DRG-432 / BC-03-02. A pricing procedure version was released. */
    public static final String PRICING_PROCEDURE_RELEASED = "cpq.pricing.procedure.released";

    /** DRG-433 / BC-03-03. PriceLines priced the lines of a configuration. */
    public static final String LINES_PRICED = "cpq.pricing.lines.priced";

    /** DRG-436 / BC-03-06. A contracted price was recorded for a customer and product. */
    public static final String CONTRACTED_PRICE_RECORDED = "cpq.pricing.contracted-price.recorded";

    /** DRG-310 / BC-20-02. RecordDecision persisted a DecisionRecord for a commercial decision. */
    public static final String DECISION_RECORDED = "cpq.audit.decision.recorded";

    /** DRG-456 / BC-06-03. RenderDocument stored an immutable PDF or DOCX rendition file. */
    public static final String DOCUMENT_RENDERED = "cpq.document.rendered";

    /** DRG-420 / BC-01-03: ComposeBundle. */
    public static final String BUNDLE_COMPOSED = "cpq.product.bundle.composed";

    /** DRG-463 / BC-07-06. A contractual obligation was fulfilled. */
    public static final String OBLIGATION_FULFILLED = "cpq.contract.obligation.fulfilled";

    // Order Orchestration Events & Commands (DRG-464 / BC-08-01 / ADR-026)
    /** DRG-464 / BC-08-01. An Order was persisted in SUBMITTED state with 1:1 OrderLine rows. */
    public static final String ORDER_SUBMITTED = "cpq.order.submitted";
    /** DRG-464 / BC-08-01. A SubmitOrder command was rejected. */
    public static final String ORDER_SUBMISSION_REJECTED = "cpq.order.submission.rejected";
    /** DRG-464 / BC-08-01. An Order was cancelled (or confirmed cancelled/absent idempotently). */
    public static final String ORDER_CANCELLED = "cpq.order.cancelled";
    /** DRG-464 / BC-08-01. A CancelOrder compensation command was rejected. */
    public static final String ORDER_CANCELLATION_REJECTED = "cpq.order.cancellation.rejected";
    /** DRG-464 / BC-08-01 / ADR-026. Q2R saga command to submit an order from an accepted quote. */
    public static final String ORDER_COMMAND_SUBMIT = "cpq.order.command.submit";
    /** DRG-464 / BC-08-01 / ADR-026. Q2R saga compensation command to cancel an order. */
    public static final String ORDER_COMMAND_CANCEL = "cpq.order.command.cancel";

    // Usage Metering & Rating Events (DRG-470 / DRG-471 / BC-09-02 / BC-09-03; RESERVED in Wave 08)
    /** DRG-470 / BC-09-02. An idempotent usage meter reading was ingested for a subscription commitment. */
    public static final String USAGE_INGESTED = "cpq.contract.usage.ingested";
    /** DRG-471 / BC-09-03. Period usage was deterministically rated against a pinned RateTier schedule. */
    public static final String USAGE_RATED = "cpq.contract.usage.rated";

    // Partner Deal Registration Events (DRG-498 / BC-16-03; RESERVED in Wave 35, promoted to PUBLISHED in Wave 36)
    /** DRG-498 / BC-16-03. A partner registered a deal against a customer account. */
    public static final String DEAL_REGISTERED = "cpq.crm.deal.registered";
    /** DRG-498 / BC-16-03. A partner deal registration was approved. */
    public static final String REGISTRATION_APPROVED = "cpq.crm.registration.approved";
}

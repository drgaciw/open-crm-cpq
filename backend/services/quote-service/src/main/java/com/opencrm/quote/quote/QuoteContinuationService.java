package com.opencrm.quote.quote;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.entity.BaseEntity;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.SubscriptionRenewalEligibleEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.*;
import com.opencrm.quote.lineitem.*;
import com.opencrm.quote.ramp.*;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Service-owned target validation and reachable continuation authoring; no mutation of the subscription here. */
@Service
public class QuoteContinuationService {
    private final SubscriptionScheduleClient schedules;
    private final QuoteRepository quotes;
    private final QuoteLineItemRepository lines;
    private final QuoteNumberGenerator numbers;
    private final QuoteMapper mapper;
    private final RampPricingProperties properties;
    private final RampScheduleAttacher attacher;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final CurrentActor actor;
    private final RestClient scheduleHttp;
    private AssetRenewalDrafts assetRenewals;

    public QuoteContinuationService(SubscriptionScheduleClient schedules, QuoteRepository quotes,
                                    QuoteLineItemRepository lines, QuoteNumberGenerator numbers, QuoteMapper mapper,
                                    RampPricingProperties properties, RampScheduleAttacher attacher, ObjectMapper json,
                                    JdbcTemplate jdbc, CurrentActor actor,
                                    @Qualifier("subscriptionScheduleRestClient") RestClient scheduleHttp) {
        this.schedules = schedules;
        this.quotes = quotes;
        this.lines = lines;
        this.numbers = numbers;
        this.mapper = mapper;
        this.properties = properties;
        this.attacher = attacher;
        this.json = json;
        this.jdbc = jdbc;
        this.actor = actor;
        this.scheduleHttp = scheduleHttp;
    }

    @Autowired(required = false)
    void setAssetRenewalClients(AssetReadClient assets, RenewalPolicyClient policies,
                                ObjectProvider<RenewalResolveClient> renewalResolveProvider) {
        setAssetRenewalClients(assets, policies,
                renewalResolveProvider == null ? null : renewalResolveProvider.getIfAvailable());
    }

    void setAssetRenewalClients(AssetReadClient assets, RenewalPolicyClient policies) {
        setAssetRenewalClients(assets, policies, (RenewalResolveClient) null);
    }

    void setAssetRenewalClients(AssetReadClient assets, RenewalPolicyClient policies,
                                RenewalResolveClient renewalResolve) {
        this.assetRenewals = new AssetRenewalDrafts(assets, policies, schedules, quotes, lines, numbers, mapper,
                attacher, json, jdbc, actor, renewalResolve);
    }

    /** Append-only commercial decision for a draft this service opened from renewal eligibility. */
    static final String SYSTEM_RENEWAL_DRAFT = "SYSTEM_RENEWAL_DRAFT";
    /** Append-only commercial decision for a direct single-line continuation draft. */
    static final String CONTINUATION_DRAFT = "CONTINUATION_DRAFT";
    /** Append-only commercial decision for a direct multi-line continuation draft. */
    static final String MULTI_LINE_CONTINUATION_DRAFT = "MULTI_LINE_CONTINUATION_DRAFT";
    /** Append-only commercial decision for a DRG-593 rep-initiated start-from-scratch renewal draft. */
    static final String START_FROM_SCRATCH_RENEWAL_DRAFT = "START_FROM_SCRATCH_RENEWAL_DRAFT";
    static final String POLICY_ID = "QuoteContinuationPolicy";
    static final String SINGLE_LINE_CONTINUATION = "SINGLE_LINE_CONTINUATION";
    static final String MULTI_LINE_CONTINUATION = "MULTI_LINE_CONTINUATION";
    static final String START_FROM_SCRATCH_MODE = "START_FROM_SCRATCH";
    public static final String START_FROM_SCRATCH_RENEWAL_ONLY = "START_FROM_SCRATCH_RENEWAL_ONLY";
    public static final String START_FROM_SCRATCH_REP_ONLY = "START_FROM_SCRATCH_REP_ONLY";
    private static final String RENEWAL_EXIT_RATE = "RENEWAL_EXIT_RATE";
    static final String AUDIT_INSERT = """
            INSERT INTO commercial_decision_audit (
                quote_id, quote_number, decision_kind, decided_by, policy_id, operation, mode,
                subscription_id, event_id, inputs_json, outputs_json)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    @Transactional(readOnly=true)
    public QuoteContinuationPolicy.Plan preview(QuoteContinuationRequest request) {
        requireRequest(request);
        if (request.isStartFromScratch()) {
            validateStartFromScratch(request, false);
            schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
            SubscriptionScheduleView target = schedules.byNumber(request.getTargetSubscriptionNumber());
            return previewStartFromScratchRenewal(request, target);
        }
        if (fromActiveAssets(request)) return assetRenewals().preview(request);
        schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
        SubscriptionScheduleView target = schedules.byNumber(request.getTargetSubscriptionNumber());
        if (request.isMultiLine()) {
            return QuoteContinuationPolicy.planMultiLine(request, target).toSummaryPlan();
        }
        return QuoteContinuationPolicy.plan(request, target);
    }

    @Transactional(readOnly = true)
    public QuoteContinuationPolicy.MultiLinePlan previewMultiLine(QuoteContinuationRequest request) {
        requireRequest(request);
        schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
        return QuoteContinuationPolicy.planMultiLine(request, schedules.byNumber(request.getTargetSubscriptionNumber()));
    }

    @Transactional
    public QuoteDto author(QuoteContinuationRequest request) {
        requireRequest(request);
        if (request.isStartFromScratch()) {
            validateStartFromScratch(request, false);
            schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
            var target = schedules.byNumber(request.getTargetSubscriptionNumber());
            return authorStartFromScratchRenewal(request, target);
        }
        if (fromActiveAssets(request)) return assetRenewals().author(request);
        schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
        var target=schedules.byNumber(request.getTargetSubscriptionNumber());
        if (request.isMultiLine()) {
            return authorMultiLine(request, target);
        }
        return authorSingleLine(request, target, true);
    }

    QuoteDto authorWithoutContinuationAudit(QuoteContinuationRequest request) {
        requireRequest(request);
        if (request.isStartFromScratch()) {
            validateStartFromScratch(request, true);
        }
        schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
        var target = schedules.byNumber(request.getTargetSubscriptionNumber());
        return authorSingleLine(request, target, false);
    }

    private QuoteDto authorSingleLine(QuoteContinuationRequest request, SubscriptionScheduleView target,
                                      boolean recordContinuationAudit) {
        var plan=QuoteContinuationPolicy.plan(request,target);
        var source=QuoteContinuationPolicy.source(request,target);
        var effective=request.getEffectiveDate() == null ? plan.startDate() : request.getEffectiveDate();
        Quote quote=Quote.builder().name(request.getName() == null ? request.getOperation()+" "+target.getSubscriptionNumber() : request.getName())
                .quoteNumber(numbers.generate()).customerExternalId(target.getCustomerId()).currency(target.getCurrencyCode())
                .dealType(dealType(request.getOperation())).continuationOperation(request.getOperation())
                .tenantId(draftTenant(lines,target.getCustomerId(),List.of(source)))
                .targetSubscriptionNumber(target.getSubscriptionNumber())
                .observedRevision(target.getCommercialRevision()).subscriptionEffectiveDate(effective)
                .durationInMonths(plan.termMonths()).startDate(plan.startDate()).endDate(plan.endDate())
                .continuationRequestJson(write(request)).rampScheduleStale(true).priceStale(true).build();
        quote=quotes.save(quote);
        BigDecimal initial=plan.initialProration() == null ? plan.periods().getFirst().unitPrice() : plan.initialProration().getNetUnitPrice();
        // DRG-448: the continuation quote is new and has exactly this one line, so it is line 1.
        QuoteLineItem line=QuoteLineItem.builder().quote(quote).lineNumber(1).sourceSubscriptionLineUuid(source.getAcceptedLineUuid())
                .productExternalId(source.getProductExternalId()).productName(source.getProductName()).lineItemType(source.getLineItemType()).productType(source.getProductType())
                .billingFrequency(source.getBillingFrequency()).quantity(request.getQuantity()).listPrice(initial).unitPrice(initial).netPrice(initial)
                .extendedAmount(initial.multiply(BigDecimal.valueOf(request.getQuantity())))
                .initialProrationJson(plan.initialProration() == null ? null : write(plan.initialProration())).build();
        if (!plan.periods().isEmpty()) {
            var steps=plan.periods().stream().map(p -> RampStepDto.builder().sequence(p.sequence()).startMonth(p.startMonth()).months(p.months())
                    .quantity(p.quantity()).priceBasis(RampPriceBasis.ABSOLUTE).unitPrice(p.unitPrice()).build()).toList();
            var prepared=attacher.prepare(quote,LineItemCreateRequest.builder().productExternalId(source.getProductExternalId())
                    .lineItemType(line.getLineItemType()).billingFrequency(source.getBillingFrequency()).quantity(request.getQuantity()).listPrice(initial)
                    .schedule(RampScheduleDto.builder().steps(steps).build()).build());
            attacher.attach(line,prepared);
        }
        line=lines.save(line);quote.getLineItems().add(line);
        if (recordContinuationAudit) {
            recordSingleLineContinuationDecision(quote, request, target, plan, effective);
        }
        return mapper.toDto(quote);
    }

    private QuoteDto authorMultiLine(QuoteContinuationRequest request, SubscriptionScheduleView target) {
        QuoteContinuationPolicy.MultiLinePlan multiPlan = QuoteContinuationPolicy.planMultiLine(request, target);
        List<SubscriptionScheduleView.Line> tenantSources = multiPlan.lines().stream()
                .map(plannedLine -> plannedLine.sourceSubscriptionLineUuid())
                .filter(Objects::nonNull)
                .map(uuid -> QuoteContinuationPolicy.sourceByUuid(uuid, target))
                .toList();
        if (tenantSources.isEmpty() && target.getLines() != null) {
            tenantSources = target.getLines().stream().filter(Objects::nonNull).toList();
        }
        LocalDate effective = request.getEffectiveDate() == null ? multiPlan.startDate() : request.getEffectiveDate();
        Quote quote = Quote.builder()
                .name(request.getName() == null ? request.getOperation() + " " + target.getSubscriptionNumber() : request.getName())
                .quoteNumber(numbers.generate())
                .customerExternalId(target.getCustomerId())
                .currency(target.getCurrencyCode())
                .dealType(dealType(request.getOperation()))
                .continuationOperation(request.getOperation())
                .tenantId(draftTenant(lines, target.getCustomerId(), tenantSources))
                .targetSubscriptionNumber(target.getSubscriptionNumber())
                .observedRevision(target.getCommercialRevision())
                .subscriptionEffectiveDate(effective)
                .durationInMonths(multiPlan.termMonths())
                .startDate(multiPlan.startDate())
                .endDate(multiPlan.endDate())
                .continuationRequestJson(write(request))
                .rampScheduleStale(true)
                .priceStale(true)
                .build();
        quote = quotes.save(quote);
        for (QuoteContinuationPolicy.PlannedLine planned : multiPlan.lines()) {
            boolean remove = planned.action() == ContinuationLineItemRequest.Action.REMOVE;
            BigDecimal pricedUnit = remove ? BigDecimal.ZERO.setScale(2) : planned.initialUnitPrice();
            BigDecimal extended = remove ? BigDecimal.ZERO.setScale(2)
                    : planned.initialUnitPrice().multiply(BigDecimal.valueOf(planned.quantity()));
            QuoteLineItem line = QuoteLineItem.builder()
                    .quote(quote)
                    .lineNumber(planned.lineNumber())
                    .sortOrder(planned.lineNumber() - 1)
                    .sourceSubscriptionLineUuid(planned.sourceSubscriptionLineUuid())
                    .productExternalId(planned.productExternalId())
                    .productName(planned.productName())
                    .lineItemType(planned.lineItemType())
                    .productType(planned.productType())
                    .billingFrequency(planned.billingFrequency())
                    .quantity(planned.quantity())
                    .listPrice(planned.initialUnitPrice())
                    .unitPrice(pricedUnit)
                    .netPrice(pricedUnit)
                    .extendedAmount(extended)
                    .initialProrationJson(planned.plan().initialProration() == null
                            ? null : write(planned.plan().initialProration()))
                    .build();
            if (!planned.plan().periods().isEmpty()) {
                var steps = planned.plan().periods().stream()
                        .map(p -> RampStepDto.builder()
                                .sequence(p.sequence())
                                .startMonth(p.startMonth())
                                .months(p.months())
                                .quantity(p.quantity())
                                .priceBasis(RampPriceBasis.ABSOLUTE)
                                .unitPrice(p.unitPrice())
                                .build())
                        .toList();
                var prepared = attacher.prepare(quote, LineItemCreateRequest.builder()
                        .productExternalId(planned.productExternalId())
                        .lineItemType(planned.lineItemType())
                        .billingFrequency(planned.billingFrequency())
                        .quantity(planned.quantity())
                        .listPrice(planned.initialUnitPrice())
                        .schedule(RampScheduleDto.builder().steps(steps).build())
                        .build());
                attacher.attach(line, prepared);
            }
            line = lines.save(line);
            quote.getLineItems().add(line);
        }
        recordMultiLineContinuationDecision(quote, request, target, multiPlan, effective);
        return mapper.toDto(quote);
    }

    /**
     * DRG-956. Tenant for a new continuation draft: the verified user's {@code tid}, as on create and clone. Without
     * one (the renewal eligibility consumer, service tokens, dev mode), the tenant stored on the quote that sold the
     * source lines, when that quote has the subscription's customer and every source line gives the same value.
     * Otherwise null. Never read from the request or the event.
     */
    static String draftTenant(QuoteLineItemRepository lines, String customerId,
                              List<SubscriptionScheduleView.Line> sources) {
        String caller = QuoteTenantResolver.currentTenantId();
        if (caller != null) return caller;
        Set<String> sold = new HashSet<>();
        for (SubscriptionScheduleView.Line source : sources) {
            sold.add(lines.findByUuid(source.getAcceptedLineUuid())
                    .map(quoteLineItem -> quoteLineItem.getQuote())
                    .filter(quote -> Objects.equals(customerId, quote.getCustomerExternalId()))
                    .map(item -> item.getTenantId())
                    .filter(tenant -> !tenant.isBlank())
                    .orElse(null));
        }
        return sold.size() == 1 ? sold.iterator().next() : null;
    }

    /**
     * Opens one draft RENEWAL continuation for an eligibility event. Exit quantity and exit unit rate, zero uplift,
     * twelve months, starting the day after the target's inclusive end. {@code renewalDate} on the event is the
     * notice date, not the quote start. A live renewal quote for that window is returned unchanged.
     *
     * <p>No draft-quote event is published: the registry has no such contract, and this change does not add one.
     * The commercial decision is the {@code commercial_decision_audit} row written in this transaction.
     */
    @Transactional
    public QuoteDto draftRenewal(SubscriptionRenewalEligibleEvent event, String subscriptionNumber, String eventId,
                                 String dedupeKey) {
        if (event == null || event.getSubscriptionId() == null || event.getSubscriptionId().isBlank())
            throw new NonRetryableEventException("Renewal eligibility event lacks subscriptionId");
        SubscriptionScheduleView schedule = scheduleFor(event, subscriptionNumber);
        SubscriptionScheduleView.Line source = renewalSource(schedule);
        int quantity = exitQuantity(source);
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .targetSubscriptionNumber(schedule.getSubscriptionNumber())
                .sourceSubscriptionLineUuid(source.getAcceptedLineUuid())
                .observedRevision(schedule.getCommercialRevision())
                .customerExternalId(schedule.getCustomerId())
                .currency(schedule.getCurrencyCode())
                .quantity(quantity)
                .build();
        QuoteContinuationPolicy.Plan plan = QuoteContinuationPolicy.plan(request, schedule);
        Optional<Quote> existing = liveRenewal(schedule.getSubscriptionNumber(), plan.startDate());
        if (existing.isPresent()) return mapper.toDto(existing.get());
        QuoteDto draft = authorWithoutContinuationAudit(request);
        if (draft.getId() == null) throw new IllegalStateException("Renewal draft was not persisted");
        recordDecision(draft, event, schedule, source, plan, eventId, dedupeKey, quantity);
        return draft;
    }

    private SubscriptionScheduleView scheduleFor(SubscriptionRenewalEligibleEvent event, String subscriptionNumber) {
        if (subscriptionNumber != null && !subscriptionNumber.isBlank()) return schedules.byNumber(subscriptionNumber);
        String id = event.getSubscriptionId().trim();
        if (id.chars().allMatch(Character::isDigit)) return readById(id);
        return schedules.byNumber(id);
    }

    /** RenewalScheduler publishes the numeric primary key. The internal schedule route is by number only. */
    private SubscriptionScheduleView readById(String id) {
        try {
            String raw = scheduleHttp.get().uri("/api/v1/subscriptions/{id}/ramp-schedule", id).retrieve().body(String.class);
            ApiResponse<SubscriptionScheduleView> response = json.readValue(raw, new TypeReference<>() {});
            if (response == null || !response.isSuccess() || response.getData() == null)
                throw new NonRetryableEventException("Subscription " + id + " has no ramp schedule");
            return response.getData();
        } catch (NonRetryableEventException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is4xxClientError())
                throw new NonRetryableEventException("Subscription " + id + " schedule was rejected: " + ex.getStatusCode(), ex);
            throw unavailable();
        } catch (Exception ex) {
            throw unavailable();
        }
    }

    private SubscriptionScheduleView.Line renewalSource(SubscriptionScheduleView schedule) {
        List<SubscriptionScheduleView.Line> matches = schedule.getLines() == null ? List.of() : schedule.getLines().stream()
                .filter(Objects::nonNull)
                .filter(line -> "ACCEPTED_PRICED".equals(line.getProvenance()))
                .filter(line -> line.getPeriods() != null && line.getPeriods().stream().anyMatch(period -> period != null && !period.isRetired()))
                .filter(line -> AcceptedRampSnapshots.recurring(QuoteLineItem.builder().lineItemType(line.getLineItemType())
                        .productType(line.getProductType()).billingFrequency(line.getBillingFrequency()).build()))
                .toList();
        if (matches.size() != 1)
            throw new NonRetryableEventException("Renewal draft needs exactly one accepted recurring source line; found " + matches.size());
        return matches.getFirst();
    }

    private int exitQuantity(SubscriptionScheduleView.Line source) {
        List<SubscriptionScheduleView.Period> open = source.getPeriods().stream().filter(period -> period != null && !period.isRetired())
                .sorted(Comparator.comparing((SubscriptionScheduleView.Period item) -> item.getEndDate(), Comparator.nullsLast(Comparator.naturalOrder()))).toList();
        Integer quantity = open.isEmpty() ? null : open.getLast().getQuantity();
        if (quantity == null || quantity < 1)
            throw new NonRetryableEventException("Renewal draft source has no positive exit quantity");
        return quantity;
    }

    private Optional<Quote> liveRenewal(String subscriptionNumber, LocalDate start) {
        PageRequest page = PageRequest.of(0, 50, Sort.by(BaseEntity.Fields.id));
        while (true) {
            var candidates = quotes.findAll((root, _, cb) -> cb.and(
                cb.isFalse(root.get("deleted")),
                cb.equal(root.get("dealType"), DealType.RENEWAL),
                cb.or(cb.equal(root.get("continuationOperation"), QuoteContinuationRequest.Operation.RENEWAL),
                        cb.isNull(root.get("continuationOperation"))),
                cb.equal(root.get("targetSubscriptionNumber"), subscriptionNumber),
                cb.equal(root.get("startDate"), start),
                root.get("status").in(QuoteStatus.DRAFT, QuoteStatus.IN_REVIEW, QuoteStatus.PENDING_APPROVAL,
                        QuoteStatus.APPROVED, QuoteStatus.SENT, QuoteStatus.ACCEPTED)),
                page);
            var existing = candidates.stream()
                    .filter(quote -> continuationOperation(quote) == QuoteContinuationRequest.Operation.RENEWAL)
                    .findFirst();
            if (existing.isPresent() || !candidates.hasNext()) return existing;
            page = page.next();
        }
    }

    /** Old writers can leave the column null after V1_12; only explicit persisted JSON identifies them. */
    private QuoteContinuationRequest.Operation continuationOperation(Quote quote) {
        if (quote.getContinuationOperation() != null) return quote.getContinuationOperation();
        if (quote.getContinuationRequestJson() == null) return null;
        try {
            return json.readValue(quote.getContinuationRequestJson(), QuoteContinuationRequest.class).getOperation();
        } catch (Exception ex) {
            return null;
        }
    }

    private void recordDecision(QuoteDto draft, SubscriptionRenewalEligibleEvent event, SubscriptionScheduleView schedule,
                                SubscriptionScheduleView.Line source, QuoteContinuationPolicy.Plan plan, String eventId,
                                String dedupeKey, int quantity) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("subscriptionId", event.getSubscriptionId());
        inputs.put("renewalDate", event.getRenewalDate() == null ? null : event.getRenewalDate().toString());
        inputs.put("currentPlan", event.getCurrentPlan());
        inputs.put("usageBand", event.getUsageBand());
        inputs.put("subscriptionNumber", schedule.getSubscriptionNumber());
        inputs.put("observedRevision", schedule.getCommercialRevision());
        inputs.put("sourceSubscriptionLineUuid", source.getAcceptedLineUuid());
        inputs.put("exitQuantity", quantity);
        inputs.put("exitUnitPrice", plan.periods().getFirst().unitPrice().toPlainString());
        inputs.put("customerExternalId", schedule.getCustomerId());
        inputs.put("currency", schedule.getCurrencyCode());
        inputs.put("eventId", eventId);
        inputs.put("dedupeKey", dedupeKey);
        inputs.put("upliftPercent", "0");
        inputs.put("termMonths", plan.termMonths());
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("quoteId", draft.getId());
        outputs.put("quoteNumber", draft.getQuoteNumber());
        outputs.put("dealType", DealType.RENEWAL.name());
        outputs.put("status", QuoteStatus.DRAFT.name());
        outputs.put("startDate", plan.startDate().toString());
        outputs.put("endDate", plan.endDate().toString());
        outputs.put("termMonths", plan.termMonths());
        outputs.put("quantity", quantity);
        outputs.put("unitPrice", plan.periods().getFirst().unitPrice().toPlainString());
        int inserted = jdbc.update(AUDIT_INSERT, draft.getId(), draft.getQuoteNumber(), SYSTEM_RENEWAL_DRAFT, actor.self(),
                POLICY_ID, QuoteContinuationRequest.Operation.RENEWAL.name(), RENEWAL_EXIT_RATE,
                event.getSubscriptionId(), eventId, write(inputs), write(outputs));
        if (inserted != 1) throw new IllegalStateException("Renewal commercial decision was not recorded");
    }

    private void recordSingleLineContinuationDecision(Quote quote, QuoteContinuationRequest request,
                                                      SubscriptionScheduleView target,
                                                      QuoteContinuationPolicy.Plan plan,
                                                      LocalDate effective) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("targetSubscriptionNumber", request.getTargetSubscriptionNumber());
        inputs.put("observedRevision", target.getCommercialRevision());
        inputs.put("customerExternalId", target.getCustomerId());
        inputs.put("currency", target.getCurrencyCode());
        inputs.put("operation", request.getOperation().name());
        inputs.put("effectiveDate", effective == null ? null : effective.toString());
        inputs.put("termMonths", request.getTermMonths());
        inputs.put("upliftPercent", request.getUpliftPercent() == null ? null : request.getUpliftPercent().toPlainString());
        inputs.put("sourceSubscriptionLineUuid", request.getSourceSubscriptionLineUuid());
        inputs.put("quantity", request.getQuantity());
        inputs.put("renewalCreationMode", request.effectiveRenewalCreationMode().name());
        if (request.getPriorTermUsageContext() != null) {
            inputs.put("priorTermUsageContext", priorTermUsageAudit(request.getPriorTermUsageContext()));
        }

        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("quoteId", quote.getId());
        outputs.put("quoteNumber", quote.getQuoteNumber());
        outputs.put("dealType", quote.getDealType() == null ? null : quote.getDealType().name());
        outputs.put("status", quote.getStatus() == null ? QuoteStatus.DRAFT.name() : quote.getStatus().name());
        outputs.put("startDate", plan.startDate().toString());
        outputs.put("endDate", plan.endDate().toString());
        outputs.put("termMonths", plan.termMonths());
        outputs.put("tcv", plan.tcv() == null ? null : plan.tcv().toPlainString());
        outputs.put("initialProration", plan.initialProration());
        outputs.put("periods", plan.periods());

        int inserted = jdbc.update(AUDIT_INSERT,
                quote.getId(),
                quote.getQuoteNumber(),
                CONTINUATION_DRAFT,
                actor.self(),
                POLICY_ID,
                request.getOperation().name(),
                SINGLE_LINE_CONTINUATION,
                target.getSubscriptionNumber(),
                null,
                write(inputs),
                write(outputs));
        if (inserted != 1) {
            throw new IllegalStateException("Continuation commercial decision was not recorded");
        }
    }

    private void recordMultiLineContinuationDecision(Quote quote, QuoteContinuationRequest request,
                                                     SubscriptionScheduleView target,
                                                     QuoteContinuationPolicy.MultiLinePlan multiPlan,
                                                     LocalDate effective) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("targetSubscriptionNumber", request.getTargetSubscriptionNumber());
        inputs.put("observedRevision", target.getCommercialRevision());
        inputs.put("customerExternalId", target.getCustomerId());
        inputs.put("currency", target.getCurrencyCode());
        inputs.put("operation", request.getOperation().name());
        inputs.put("effectiveDate", effective == null ? null : effective.toString());
        inputs.put("termMonths", request.getTermMonths());
        inputs.put("upliftPercent", request.getUpliftPercent() == null ? null : request.getUpliftPercent().toPlainString());
        List<Map<String, Object>> lineInputs = new ArrayList<>();
        if (request.getLines() != null) {
            for (ContinuationLineItemRequest reqLine : request.getLines()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("action", reqLine.resolvedAction().name());
                entry.put("sourceSubscriptionLineUuid", reqLine.getSourceSubscriptionLineUuid());
                entry.put("productExternalId", reqLine.getProductExternalId());
                entry.put("quantity", reqLine.getQuantity());
                entry.put("unitPrice", reqLine.getUnitPrice() == null ? null : reqLine.getUnitPrice().toPlainString());
                entry.put("billingFrequency", reqLine.getBillingFrequency());
                lineInputs.add(entry);
            }
        }
        inputs.put("lines", lineInputs);
        inputs.put("renewalCreationMode", request.effectiveRenewalCreationMode().name());
        if (request.getPriorTermUsageContext() != null) {
            inputs.put("priorTermUsageContext", priorTermUsageAudit(request.getPriorTermUsageContext()));
        }

        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("quoteId", quote.getId());
        outputs.put("quoteNumber", quote.getQuoteNumber());
        outputs.put("dealType", quote.getDealType() == null ? null : quote.getDealType().name());
        outputs.put("status", quote.getStatus() == null ? QuoteStatus.DRAFT.name() : quote.getStatus().name());
        outputs.put("startDate", multiPlan.startDate().toString());
        outputs.put("endDate", multiPlan.endDate().toString());
        outputs.put("termMonths", multiPlan.termMonths());
        outputs.put("tcv", multiPlan.tcv() == null ? null : multiPlan.tcv().toPlainString());
        outputs.put("lineCount", multiPlan.lines().size());
        List<Map<String, Object>> lineOutputs = new ArrayList<>();
        for (QuoteContinuationPolicy.PlannedLine planned : multiPlan.lines()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("lineNumber", planned.lineNumber());
            entry.put("action", planned.action().name());
            entry.put("sourceSubscriptionLineUuid", planned.sourceSubscriptionLineUuid());
            entry.put("productExternalId", planned.productExternalId());
            entry.put("quantity", planned.quantity());
            entry.put("initialUnitPrice", planned.initialUnitPrice() == null ? null : planned.initialUnitPrice().toPlainString());
            entry.put("tcv", planned.plan().tcv() == null ? null : planned.plan().tcv().toPlainString());
            entry.put("initialProration", planned.plan().initialProration());
            entry.put("periodCount", planned.plan().periods().size());
            entry.put("periods", planned.plan().periods());
            lineOutputs.add(entry);
        }
        outputs.put("lines", lineOutputs);

        int inserted = jdbc.update(AUDIT_INSERT,
                quote.getId(),
                quote.getQuoteNumber(),
                MULTI_LINE_CONTINUATION_DRAFT,
                actor.self(),
                POLICY_ID,
                request.getOperation().name(),
                MULTI_LINE_CONTINUATION,
                target.getSubscriptionNumber(),
                null,
                write(inputs),
                write(outputs));
        if (inserted != 1) {
            throw new IllegalStateException("Multi-line continuation commercial decision was not recorded");
        }
    }

    private BusinessException unavailable() {
        return new BusinessException("Cannot read the target subscription schedule; retry or choose a valid target",
                HttpStatus.BAD_GATEWAY, "SUBSCRIPTION_SCHEDULE_UNAVAILABLE");
    }

    /** Reload target at calculate/accept; retained source identity never authorizes replacement except AMENDMENT. */
    public QuoteContinuationPolicy.Plan validate(Quote quote,List<QuoteLineItem> items) {
        if (quote.getDealType() == DealType.NEW) {
            if (quote.getTargetSubscriptionNumber() != null) throw invalid("A new quote cannot target an existing subscription");
            return null;
        }
        requireEnabled();
        if (quote.getTargetSubscriptionNumber() == null || quote.getContinuationRequestJson() == null)
            throw invalid("Use typed continuation authoring with a target subscription, source line and observed revision");
        QuoteContinuationRequest request;
        try { request=json.readValue(quote.getContinuationRequestJson(),QuoteContinuationRequest.class); }
        catch (Exception ex) { throw invalid("Unreadable continuation authoring context"); }
        if (fromActiveAssets(request)) return assetRenewals().validate(quote, items, request);
        if (!Objects.equals(quote.getTargetSubscriptionNumber(),request.getTargetSubscriptionNumber())
                || !Objects.equals(quote.getCustomerExternalId(),request.getCustomerExternalId())
                || !Objects.equals(quote.getCurrency(),request.getCurrency()) || !Objects.equals(quote.getObservedRevision(),request.getObservedRevision())
                || quote.getDealType() != dealType(request.getOperation())
                || (quote.getContinuationOperation() != null && quote.getContinuationOperation() != request.getOperation()))
            throw invalid("Continuation commercial identities have changed; author a fresh continuation");
        var target=schedules.byNumber(request.getTargetSubscriptionNumber());
        if (request.isStartFromScratch()) {
            return validateStartFromScratchQuote(quote, request, target);
        }
        if (request.isMultiLine()) {
            return validateMultiLine(quote, items, request, target);
        }
        var plan=QuoteContinuationPolicy.plan(request,target);
        var source=QuoteContinuationPolicy.source(request,target);
        var effective=request.getEffectiveDate() == null ? plan.startDate() : request.getEffectiveDate();
        if (!Objects.equals(quote.getSubscriptionEffectiveDate(),effective) || !Objects.equals(quote.getStartDate(),plan.startDate())
                || !Objects.equals(quote.getEndDate(),plan.endDate()) || quote.getDurationInMonths() != plan.termMonths())
            throw invalid("Continuation dates or term have changed; author a fresh continuation");
        List<QuoteLineItem> recurring=items.stream().filter(l -> !l.isDeleted()).filter(AcceptedRampSnapshots::recurring).toList();
        if (recurring.size() != 1 || items.stream().filter(l -> !l.isDeleted()).count() != 1)
            throw invalid("This continuation must retain only its one validated recurring source line; additional lines require a separate quote");
        QuoteLineItem line=recurring.getFirst();
        if (!Objects.equals(line.getSourceSubscriptionLineUuid(),source.getAcceptedLineUuid())
                || !Objects.equals(line.getProductExternalId(),source.getProductExternalId()) || line.getQuantity() != request.getQuantity()
                || !Objects.equals(source.getBillingFrequency(),line.getBillingFrequency()) || !Objects.equals(source.getLineItemType(),line.getLineItemType())
                || !Objects.equals(source.getProductType(),line.getProductType()) || line.getHybridMigrationJson() != null)
            throw invalid("Continuation source, quantity or product has changed; author a fresh continuation");
        var authored=RampScheduleViews.activeSteps(line);
        if (authored.size() != plan.periods().size()) throw invalid("Continuation schedule has changed; author a fresh continuation");
        for (int i=0;i<authored.size();i++) {
            var actual=authored.get(i);var expected=plan.periods().get(i);
            if (actual.getSequence() != expected.sequence() || actual.getStartMonth() != expected.startMonth()
                    || actual.getMonths() != expected.months() || actual.getQuantity() != expected.quantity()
                    || !"ABSOLUTE".equals(actual.getPriceBasis()) || actual.getUnitPrice() == null
                    || actual.getUnitPrice().compareTo(expected.unitPrice()) != 0)
                throw invalid("Continuation rates must match the current accepted source schedule");
        }
        if ((plan.initialProration() == null) != (line.getInitialProrationJson() == null))
            throw invalid("Continuation initial interval has changed; author a fresh continuation");
        if (plan.initialProration() != null) {
            com.opencrm.common.event.dto.QuoteAcceptedEvent.ProrationSnapshot actual;
            try { actual=json.readValue(line.getInitialProrationJson(),com.opencrm.common.event.dto.QuoteAcceptedEvent.ProrationSnapshot.class); }
            catch(Exception ex) {throw invalid("Unreadable continuation initial interval");}
            var expected=plan.initialProration();
            if (!Objects.equals(actual.getStartDate(),expected.getStartDate()) || !Objects.equals(actual.getEndDate(),expected.getEndDate())
                    || !Objects.equals(actual.getBillingPeriodStart(),expected.getBillingPeriodStart()) || !Objects.equals(actual.getBillingPeriodEnd(),expected.getBillingPeriodEnd())
                    || !Objects.equals(actual.getQuantity(),expected.getQuantity()) || !sameAmount(actual.getNetUnitPrice(),expected.getNetUnitPrice())
                    || !sameAmount(actual.getNetMonthly(),expected.getNetMonthly()) || !sameAmount(actual.getPeriodAmount(),expected.getPeriodAmount()))
                throw invalid("Continuation initial interval differs from the validated target rates");
        }
        // Repair only after every identity, revision, date and price check has passed.
        if (quote.getContinuationOperation() == null) quote.setContinuationOperation(request.getOperation());
        return plan;
    }

    private QuoteContinuationPolicy.Plan validateMultiLine(Quote quote, List<QuoteLineItem> items,
                                                           QuoteContinuationRequest request,
                                                           SubscriptionScheduleView target) {
        QuoteContinuationPolicy.MultiLinePlan multiPlan = QuoteContinuationPolicy.planMultiLine(request, target);
        LocalDate effective = request.getEffectiveDate() == null ? multiPlan.startDate() : request.getEffectiveDate();
        if (!Objects.equals(quote.getSubscriptionEffectiveDate(), effective)
                || !Objects.equals(quote.getStartDate(), multiPlan.startDate())
                || !Objects.equals(quote.getEndDate(), multiPlan.endDate())
                || quote.getDurationInMonths() != multiPlan.termMonths()) {
            throw invalid("Continuation dates or term have changed; author a fresh continuation");
        }
        List<QuoteLineItem> live = items == null ? List.of() : items.stream()
                .filter(l -> !l.isDeleted())
                .sorted(Comparator.comparing((QuoteLineItem l) -> l.getLineNumber() == null ? Integer.MAX_VALUE : l.getLineNumber())
                        .thenComparingInt(quoteLineItem -> quoteLineItem.getSortOrder()))
                .toList();
        List<QuoteLineItem> recurring = live.stream().filter(AcceptedRampSnapshots::recurring).toList();
        if (live.size() != multiPlan.lines().size() || recurring.size() != multiPlan.lines().size()) {
            throw invalid("This multi-line continuation must retain exactly its validated recurring lines");
        }
        Set<String> seenSources = new HashSet<>();
        for (int i = 0; i < multiPlan.lines().size(); i++) {
            QuoteLineItem line = live.get(i);
            QuoteContinuationPolicy.PlannedLine expected = multiPlan.lines().get(i);
            if (line.getSourceSubscriptionLineUuid() != null && !seenSources.add(line.getSourceSubscriptionLineUuid())) {
                throw invalid("Duplicate sourceSubscriptionLineUuid detected on continuation quote lines");
            }
            if (!Objects.equals(line.getSourceSubscriptionLineUuid(), expected.sourceSubscriptionLineUuid())
                    || !Objects.equals(line.getProductExternalId(), expected.productExternalId())
                    || line.getQuantity() != expected.quantity()
                    || !Objects.equals(expected.billingFrequency(), line.getBillingFrequency())
                    || !Objects.equals(expected.lineItemType(), line.getLineItemType())
                    || !Objects.equals(expected.productType(), line.getProductType())
                    || line.getHybridMigrationJson() != null) {
                throw invalid("Continuation source, quantity or product has changed; author a fresh continuation");
            }
            var authored = RampScheduleViews.activeSteps(line);
            if (authored.size() != expected.plan().periods().size()) {
                throw invalid("Continuation schedule has changed; author a fresh continuation");
            }
            for (int p = 0; p < authored.size(); p++) {
                var actual = authored.get(p);
                var expectedPeriod = expected.plan().periods().get(p);
                if (actual.getSequence() != expectedPeriod.sequence()
                        || actual.getStartMonth() != expectedPeriod.startMonth()
                        || actual.getMonths() != expectedPeriod.months()
                        || actual.getQuantity() != expectedPeriod.quantity()
                        || !"ABSOLUTE".equals(actual.getPriceBasis())
                        || actual.getUnitPrice() == null
                        || actual.getUnitPrice().compareTo(expectedPeriod.unitPrice()) != 0) {
                    throw invalid("Continuation rates must match the current accepted source schedule");
                }
            }
            if ((expected.plan().initialProration() == null) != (line.getInitialProrationJson() == null)) {
                throw invalid("Continuation initial interval has changed; author a fresh continuation");
            }
            if (expected.plan().initialProration() != null) {
                com.opencrm.common.event.dto.QuoteAcceptedEvent.ProrationSnapshot actual;
                try {
                    actual = json.readValue(line.getInitialProrationJson(),
                            com.opencrm.common.event.dto.QuoteAcceptedEvent.ProrationSnapshot.class);
                } catch (Exception ex) {
                    throw invalid("Unreadable continuation initial interval");
                }
                var expProration = expected.plan().initialProration();
                if (!Objects.equals(actual.getStartDate(), expProration.getStartDate())
                        || !Objects.equals(actual.getEndDate(), expProration.getEndDate())
                        || !Objects.equals(actual.getBillingPeriodStart(), expProration.getBillingPeriodStart())
                        || !Objects.equals(actual.getBillingPeriodEnd(), expProration.getBillingPeriodEnd())
                        || !Objects.equals(actual.getQuantity(), expProration.getQuantity())
                        || !sameAmount(actual.getNetUnitPrice(), expProration.getNetUnitPrice())
                        || !sameAmount(actual.getNetMonthly(), expProration.getNetMonthly())
                        || !sameAmount(actual.getPeriodAmount(), expProration.getPeriodAmount())) {
                    throw invalid("Continuation initial interval differs from the validated target rates");
                }
            }
        }
        if (quote.getContinuationOperation() == null) {
            quote.setContinuationOperation(request.getOperation());
        }
        return multiPlan.toSummaryPlan();
    }

    private void validateStartFromScratch(QuoteContinuationRequest request, boolean systemKickoffPath) {
        if (request.getOperation() != QuoteContinuationRequest.Operation.RENEWAL) {
            throw new BusinessException(
                    "START_FROM_SCRATCH renewal creation mode is allowed only for RENEWAL operations",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    START_FROM_SCRATCH_RENEWAL_ONLY);
        }
        if (request.getRenewalSourceMode() == QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS) {
            throw new BusinessException(
                    "START_FROM_SCRATCH renewal quotes cannot be combined with FROM_ACTIVE_ASSETS renewal policy pricing",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "START_FROM_SCRATCH_CONFLICTS_WITH_ASSET_RENEWAL");
        }
        if (systemKickoffPath || Boolean.TRUE.equals(request.getSystemInitiated())) {
            throw new BusinessException(
                    "START_FROM_SCRATCH renewal creation mode is rep-only and cannot run on automated kickoff paths",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    START_FROM_SCRATCH_REP_ONLY);
        }
        Optional<Caller> caller = actor.caller();
        if (caller.isPresent()) {
            if (!(caller.get() instanceof Caller.User)) {
                throw new BusinessException(
                        "START_FROM_SCRATCH renewal creation mode requires a human sales representative caller",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        START_FROM_SCRATCH_REP_ONLY);
            }
        } else if (!actor.unverifiedCallersAllowed()) {
            throw new BusinessException(
                    "START_FROM_SCRATCH renewal creation mode requires a verified human sales representative caller",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    START_FROM_SCRATCH_REP_ONLY);
        }
    }

    private QuoteContinuationPolicy.Plan previewStartFromScratchRenewal(QuoteContinuationRequest request,
                                                                        SubscriptionScheduleView target) {
        validateStartFromScratchTarget(request, target);
        LocalDate startDate = target.getEndDate().plusDays(1);
        int termMonths = request.getTermMonths() != null ? request.getTermMonths() : 12;
        if (termMonths < 1) {
            throw invalid("Renewal termMonths must be positive");
        }
        LocalDate endDate = startDate.plusMonths(termMonths).minusDays(1);
        return new QuoteContinuationPolicy.Plan(
                startDate, endDate, termMonths, List.of(), null, BigDecimal.ZERO.setScale(2), true);
    }

    private QuoteDto authorStartFromScratchRenewal(QuoteContinuationRequest request, SubscriptionScheduleView target) {
        QuoteContinuationPolicy.Plan plan = previewStartFromScratchRenewal(request, target);
        LocalDate effective = request.getEffectiveDate() == null ? plan.startDate() : request.getEffectiveDate();
        List<SubscriptionScheduleView.Line> tenantSources = target.getLines() == null
                ? List.of()
                : target.getLines().stream().filter(Objects::nonNull).toList();
        Quote quote = Quote.builder()
                .name(request.getName() == null ? request.getOperation() + " " + target.getSubscriptionNumber() : request.getName())
                .quoteNumber(numbers.generate())
                .customerExternalId(target.getCustomerId())
                .currency(target.getCurrencyCode())
                .dealType(DealType.RENEWAL)
                .continuationOperation(QuoteContinuationRequest.Operation.RENEWAL)
                .tenantId(draftTenant(lines, target.getCustomerId(), tenantSources))
                .targetSubscriptionNumber(target.getSubscriptionNumber())
                .observedRevision(target.getCommercialRevision())
                .subscriptionEffectiveDate(effective)
                .durationInMonths(plan.termMonths())
                .startDate(plan.startDate())
                .endDate(plan.endDate())
                .continuationRequestJson(write(request))
                .rampScheduleStale(true)
                .priceStale(true)
                .build();
        quote = quotes.save(quote);
        recordStartFromScratchRenewalDecision(quote, request, target, plan, effective);
        return mapper.toDto(quote);
    }

    private QuoteContinuationPolicy.Plan validateStartFromScratchQuote(Quote quote,
                                                                       QuoteContinuationRequest request,
                                                                       SubscriptionScheduleView target) {
        QuoteContinuationPolicy.Plan plan = previewStartFromScratchRenewal(request, target);
        LocalDate effective = request.getEffectiveDate() == null ? plan.startDate() : request.getEffectiveDate();
        if (!Objects.equals(quote.getSubscriptionEffectiveDate(), effective)
                || !Objects.equals(quote.getStartDate(), plan.startDate())
                || !Objects.equals(quote.getEndDate(), plan.endDate())
                || quote.getDurationInMonths() != plan.termMonths()) {
            throw invalid("Continuation dates or term have changed; author a fresh continuation");
        }
        if (quote.getContinuationOperation() == null) {
            quote.setContinuationOperation(request.getOperation());
        }
        return plan;
    }

    private void validateStartFromScratchTarget(QuoteContinuationRequest request, SubscriptionScheduleView target) {
        if (target == null
                || !Objects.equals(request.getTargetSubscriptionNumber(), target.getSubscriptionNumber())
                || !Objects.equals(request.getCustomerExternalId(), target.getCustomerId())
                || !Objects.equals(request.getCurrency(), target.getCurrencyCode())
                || !Objects.equals(request.getObservedRevision(), target.getCommercialRevision())
                || !"ACTIVE".equals(target.getStatus())
                || target.getStartDate() == null
                || target.getEndDate() == null
                || target.getEndDate().isBefore(target.getStartDate())) {
            throw invalid("Target subscription customer, currency, status or observed revision has changed");
        }
    }

    private void recordStartFromScratchRenewalDecision(Quote quote, QuoteContinuationRequest request,
                                                       SubscriptionScheduleView target,
                                                       QuoteContinuationPolicy.Plan plan,
                                                       LocalDate effective) {
        PriorTermUsageContext usage = request.getPriorTermUsageContext();
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("targetSubscriptionNumber", request.getTargetSubscriptionNumber());
        inputs.put("observedRevision", target.getCommercialRevision());
        inputs.put("customerExternalId", target.getCustomerId());
        inputs.put("currency", target.getCurrencyCode());
        inputs.put("operation", QuoteContinuationRequest.Operation.RENEWAL.name());
        inputs.put("renewalCreationMode", START_FROM_SCRATCH_MODE);
        inputs.put("effectiveDate", effective == null ? null : effective.toString());
        inputs.put("termMonths", plan.termMonths());
        inputs.put("priorTermUsageContext", priorTermUsageAudit(usage));

        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("quoteId", quote.getId());
        outputs.put("quoteNumber", quote.getQuoteNumber());
        outputs.put("dealType", DealType.RENEWAL.name());
        outputs.put("status", quote.getStatus() == null ? QuoteStatus.DRAFT.name() : quote.getStatus().name());
        outputs.put("renewalCreationMode", START_FROM_SCRATCH_MODE);
        outputs.put("copiedLineCount", 0);
        outputs.put("startDate", plan.startDate().toString());
        outputs.put("endDate", plan.endDate().toString());
        outputs.put("termMonths", plan.termMonths());
        outputs.put("priorTermUsageIncludedInPricingSnapshot", usage != null && usage.isIncludedInPricingSnapshot());

        int inserted = jdbc.update(AUDIT_INSERT,
                quote.getId(),
                quote.getQuoteNumber(),
                START_FROM_SCRATCH_RENEWAL_DRAFT,
                actor.id(),
                POLICY_ID,
                QuoteContinuationRequest.Operation.RENEWAL.name(),
                START_FROM_SCRATCH_MODE,
                target.getSubscriptionNumber(),
                null,
                write(inputs),
                write(outputs));
        if (inserted != 1) {
            throw new IllegalStateException("Start-from-scratch renewal commercial decision was not recorded");
        }
    }

    private static Map<String, Object> priorTermUsageAudit(PriorTermUsageContext usage) {
        Map<String, Object> entry = new LinkedHashMap<>();
        if (usage == null) {
            entry.put("optIn", false);
            entry.put("declaredInPricingPolicy", false);
            entry.put("includedInPricingSnapshot", false);
            return entry;
        }
        entry.put("optIn", usage.isOptIn());
        entry.put("metricCode", usage.getMetricCode());
        entry.put("measuredQuantity", usage.getMeasuredQuantity() == null ? null : usage.getMeasuredQuantity().toPlainString());
        entry.put("periodStart", usage.getPeriodStart() == null ? null : usage.getPeriodStart().toString());
        entry.put("periodEnd", usage.getPeriodEnd() == null ? null : usage.getPeriodEnd().toString());
        entry.put("declaredInPricingPolicy", usage.isDeclaredInPricingPolicy());
        entry.put("includedInPricingSnapshot", usage.isIncludedInPricingSnapshot());
        return entry;
    }
    private boolean fromActiveAssets(QuoteContinuationRequest request) {
        return request != null && request.getRenewalSourceMode() == QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS;
    }
    private AssetRenewalDrafts assetRenewals() {
        if (assetRenewals == null) throw new IllegalStateException("Asset renewal reads are not configured");
        return assetRenewals;
    }
    private boolean sameAmount(BigDecimal left,BigDecimal right) {return left != null && right != null && left.compareTo(right)==0;}
    private void requireRequest(QuoteContinuationRequest request) {
        requireEnabled();
        if (request == null) {
            throw invalid("A subscription continuation request is required");
        }
    }

    private void requireEnabled() { if (!properties.isEnabled()) throw RampScheduleException.notSupported(); }
    private String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception ex) { throw invalid("Cannot persist continuation context"); }
    }
    private DealType dealType(QuoteContinuationRequest.Operation operation) {
        if (operation == null) throw invalid("A typed continuation operation is required");
        return switch(operation) { case AMENDMENT -> DealType.AMENDMENT; case EXPANSION -> DealType.EXPANSION; case RENEWAL,EXTENSION -> DealType.RENEWAL; };
    }
    private BusinessException invalid(String message) { return new BusinessException(message,"SUBSCRIPTION_CONTINUATION_INVALID"); }
}

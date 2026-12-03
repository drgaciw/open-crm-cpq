package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.lines.PriceLinesCurrencyCheck;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * PriceOptimizationService (DRG-440 / BC-03-11): advice beside the deterministic price, never instead of it.
 *
 * <p>The current price and approval outcome come from {@code simulate}, which records nothing. The only thing written
 * is a BC-20 audit entry of the advice, with its model version; advice that cannot be recorded is not returned. No
 * price, quote, event or policy state changes.
 *
 * <p>Not transactional itself, so each audit append is its own serializable transaction and can be retried.
 */
@Service
@RequiredArgsConstructor
public class PriceOptimizationService {

    static final String AGGREGATE_TYPE = "PriceRecommendation";
    static final String ACTION = "PriceRecommended";
    static final String CURRENCY_MISMATCH = "PRICE_OPTIMIZATION_CURRENCY_MISMATCH";
    /** The account has a negotiated price for the line (DRG-436), which overrides list; no advice is given. */
    static final String CONTRACTED_PRICE_GOVERNS = "CONTRACTED_PRICE_GOVERNS";
    static final String CUSTOMER_SEGMENT_MISSING = "CUSTOMER_SEGMENT_MISSING";
    static final int ATTEMPTS = 3;

    private static final int UNIT_PRICE_SCALE = 6;

    private final PricingExecutionService pricingExecutionService;
    private final CustomerRepository customerRepository;
    private final GuidanceBandService guidanceBandService;
    private final CostBasisLookup costBasisLookup;
    private final ContractedPriceLookup contractedPriceLookup;
    private final AuditTrailService auditTrailService;
    private final CurrentActor currentActor;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public PriceOptimizationResponse optimize(PriceOptimizationRequest request) {
        PricingResult priced = pricingExecutionService.simulate(context(request), PriceLinesCurrencyCheck.requiring(
                request.currency(),
                request.lines().stream().map(PriceOptimizationRequest.Line::productExternalId).toList(),
                CURRENCY_MISMATCH));
        Customer customer = customerRepository.findByExternalIdAndDeletedFalse(request.customerExternalId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer with external ID: " + request.customerExternalId()));

        LocalDate today = LocalDate.now(clock);
        List<PriceOptimizationResponse.Line> lines = new ArrayList<>();
        for (int index = 0; index < priced.getLineResults().size(); index++) {
            lines.add(advise(index, request, customer, priced.getLineResults().get(index), today));
        }
        PriceOptimizationResponse response = new PriceOptimizationResponse(UUID.randomUUID().toString(),
                TargetMarginModel.VERSION, true, request.customerExternalId(), request.quoteExternalId(),
                request.currency(), request.pricingDate(), clock.instant().truncatedTo(ChronoUnit.MICROS),
                new PriceOptimizationResponse.CurrentPricing(priced.getApprovalState(), priced.getApprovalTier(),
                        priced.getExplanationCodes()),
                List.copyOf(lines));
        record(response);
        return response;
    }

    private PriceOptimizationResponse.Line advise(int index, PriceOptimizationRequest request, Customer customer,
                                                  PricingLineResult line, LocalDate today) {
        String product = line.getProductExternalId();
        BigDecimal current = line.getFinalPrice()
                .divide(BigDecimal.valueOf(line.getQuantity()), UNIT_PRICE_SCALE, RoundingMode.HALF_UP);
        TargetMarginModel.Outcome outcome;
        if (contractedPriceLookup.find(request.customerExternalId(), product, request.currency(),
                request.pricingDate()).isPresent()) {
            outcome = TargetMarginModel.Outcome.none(CONTRACTED_PRICE_GOVERNS);
        } else if (customer.getSegment() == null) {
            outcome = TargetMarginModel.Outcome.none(CUSTOMER_SEGMENT_MISSING);
        } else {
            // The band's volume is the line quantity. The cost is today's, as the margin calculation takes it.
            outcome = TargetMarginModel.recommend(line.getListPrice(), current, request.currency(),
                    costBasisLookup.find(product, today),
                    guidanceBandService.getGuidanceBand(customer.getSegment(), product,
                            BigDecimal.valueOf(line.getQuantity()), request.pricingDate()),
                    today);
        }
        return new PriceOptimizationResponse.Line(index, product, line.getQuantity(), line.getListPrice(), current,
                outcome.recommendation(), outcome.noRecommendationReason());
    }

    private void record(PriceOptimizationResponse response) {
        AppendAuditEntryCommand command = new AppendAuditEntryCommand(
                SecurityUtils.getCurrentUser().map(UserContext::getTenantId).orElse(null),
                AGGREGATE_TYPE,
                response.recommendationId(),
                currentActor.id(),
                ACTION,
                json(response),
                response.recommendedAt());
        ConcurrencyFailureException conflict = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                auditTrailService.append(command);
                return;
            } catch (ConcurrencyFailureException ex) {
                conflict = ex;
            }
        }
        throw new BusinessException("The recommendation could not be recorded ("
                + conflict.getClass().getSimpleName() + "); retry", HttpStatus.CONFLICT, "PRICE_OPTIMIZATION_CONFLICT");
    }

    private static PricingContext context(PriceOptimizationRequest request) {
        return PricingContext.builder()
                .customerExternalId(request.customerExternalId())
                .quoteExternalId(request.quoteExternalId())
                .region(request.region())
                .currency(request.currency())
                .durationInMonths(request.durationInMonths())
                .pricingDate(request.pricingDate())
                .subscriptionType(request.subscriptionType())
                .lineItems(request.lines().stream()
                        .map(line -> PricingLineRequest.builder()
                                .productExternalId(line.productExternalId())
                                .quantity(line.quantity())
                                .lineItemType(line.lineItemType())
                                .billingFrequency(line.billingFrequency())
                                .build())
                        .toList())
                .build();
    }

    private String json(PriceOptimizationResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new BusinessException("The recommendation could not be recorded", "PRICE_OPTIMIZATION_AUDIT_FAILED");
        }
    }
}

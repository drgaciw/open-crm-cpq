package com.opencrm.crm.event;

import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Idempotent processor for CAM {@link RenewalOpportunityCreatedEvent} messages inside {@code crm-service}
 * (DRG-462 / BC-07-05 Slice 3).
 *
 * <p>Guards deduplication inside the database transaction at two layers before delegating opportunity creation
 * to {@link DealService#createRenewalDeal(RenewalOpportunityCreatedEvent, String)}:
 * <ol>
 *   <li>{@link KafkaInbox#claimKey(String, String)} in {@code crm.processed_events} under {@link #CLAIM_NAMESPACE};</li>
 *   <li>{@link DealRepository#findByRenewalDedupeKeyAndDeletedFalse(String)} backed by partial unique index
 *       {@code uq_deals_renewal_dedupe_active} (Flyway {@code V27}).</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RenewalOpportunityDealProcessor {

    public static final String CLAIM_NAMESPACE = "crm-service-renewal-opportunity";

    private final DealRepository dealRepository;
    private final DealService dealService;
    private final KafkaInbox kafkaInbox;

    /**
     * Computes the deterministic dedupe key for a renewal opportunity event.
     * Prefers {@code renewal-opportunity:<renewalOpportunityId>} when present, falling back to
     * {@code <tenantId>:<contractId>:<currentEndDate>}.
     */
    public static String dedupeKey(RenewalOpportunityCreatedEvent event) {
        Objects.requireNonNull(event, "event");
        if (hasText(event.renewalOpportunityId())) {
            return "renewal-opportunity:" + event.renewalOpportunityId().trim();
        }
        String tenant = hasText(event.tenantId()) ? event.tenantId().trim() : "unknown-tenant";
        String contract = hasText(event.contractId()) ? event.contractId().trim() : "unknown-contract";
        String endDate = event.currentEndDate() != null ? event.currentEndDate().toString() : "unknown-end";
        return tenant + ":" + contract + ":" + endDate;
    }

    /**
     * Claims the dedupe key once per renewal opportunity and delegates creation to {@link DealService}.
     */
    @Transactional
    public RenewalOpportunityOutcome createRenewalDeal(RenewalOpportunityCreatedEvent event) {
        Objects.requireNonNull(event, "event");
        String key = dedupeKey(event);

        if (!kafkaInbox.claimKey(CLAIM_NAMESPACE, key)) {
            log.info("Renewal opportunity {} already claimed in inbox; skipping duplicate delivery", key);
            return RenewalOpportunityOutcome.DUPLICATE;
        }
        if (dealRepository.findByRenewalDedupeKeyAndDeletedFalse(key).isPresent()) {
            log.info("Active renewal deal already exists for dedupe key {}; skipping duplicate delivery", key);
            return RenewalOpportunityOutcome.DUPLICATE;
        }

        dealService.createRenewalDeal(event, key);
        return RenewalOpportunityOutcome.CREATED;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}

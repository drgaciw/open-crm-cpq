package com.opencrm.contract.renewal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

/**
 * Default local no-op/logging {@link RenewalOpportunityEventPort} for Wave 03 staging
 * (prior to Wave 04's {@code OutboxEventPublisher} adapter promotion per {@code DEC-006 OD-W03-3(d)}).
 */
@Component
@ConditionalOnMissingBean(RenewalOpportunityEventPort.class)
public class LoggingRenewalOpportunityEventPort implements RenewalOpportunityEventPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingRenewalOpportunityEventPort.class);

    @Override
    public void publishCreated(RenewalOpportunityCreatedPayload payload) {
        log.info("Recorded {} v{} on topic {} for renewalOpportunityId={} contractId={} tenantId={}",
                RenewalOpportunityCreatedPayload.EVENT_TYPE,
                RenewalOpportunityCreatedPayload.EVENT_VERSION,
                RenewalOpportunityCreatedPayload.TOPIC,
                payload.renewalOpportunityId(),
                payload.contractId(),
                payload.tenantId());
    }
}

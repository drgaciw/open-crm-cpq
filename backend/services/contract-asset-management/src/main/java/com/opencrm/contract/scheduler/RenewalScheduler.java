package com.opencrm.contract.scheduler;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SubscriptionRenewalEligibleEvent;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.renewalsettings.ContractRenewalSettings;
import com.opencrm.contract.renewalsettings.ContractRenewalSettingsRepository;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityStatus;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsService;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.service.SubscriptionRenewalModePolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Nightly scan with a durable, atomic publication claim per subscription term and renewal window.
 *
 * <p>DRG-596: a term is published only when its contract has opted in to auto kickoff and today is inside the
 * lead window {@code [endDate - autoKickoffLeadDays, endDate)}. A missing tenant, contract or settings row means
 * the safe defaults (kickoff off): the term is skipped without taking the claim, so a later opt-in still publishes.
 */
@Component
@Slf4j
public class RenewalScheduler {

    static final String AGGREGATE_TYPE = "Subscription";
    /** Largest {@code auto_kickoff_lead_days} the settings allow (V1_34 check constraint). */
    static final int MAX_LEAD_DAYS = 365;
    private static final String CLAIM = """
            INSERT INTO renewal_eligibility_publications (dedupe_key, subscription_id, term_end, renewal_window)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (dedupe_key) DO NOTHING
            """;

    private final SubscriptionRepository subscriptionRepository;
    private final ContractRenewalSettingsRepository renewalSettingsRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    @Autowired
    public RenewalScheduler(SubscriptionRepository subscriptionRepository,
                            ContractRenewalSettingsRepository renewalSettingsRepository,
                            OutboxEventPublisher outboxEventPublisher,
                            JdbcTemplate jdbc,
                            PlatformTransactionManager transactions) {
        this(subscriptionRepository, renewalSettingsRepository, outboxEventPublisher, jdbc, transactions,
                Clock.systemUTC());
    }

    RenewalScheduler(SubscriptionRepository subscriptionRepository,
                     ContractRenewalSettingsRepository renewalSettingsRepository,
                     OutboxEventPublisher outboxEventPublisher,
                     JdbcTemplate jdbc,
                     PlatformTransactionManager transactions,
                     Clock clock) {
        this.subscriptionRepository = subscriptionRepository;
        this.renewalSettingsRepository = renewalSettingsRepository;
        this.outboxEventPublisher = outboxEventPublisher;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 2 * * *")
    public void checkRenewalEligibility() {
        LocalDate today = LocalDate.now(clock);
        List<Subscription> candidates =
                subscriptionRepository.findKickoffCandidates(today, today.plusDays(MAX_LEAD_DAYS));
        TransactionTemplate publication = new TransactionTemplate(transactions);
        publication.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        for (Subscription subscription : candidates) {
            try {
                if (!kickoffDue(subscription, today)) {
                    continue;
                }
                publication.executeWithoutResult(status -> publishOnce(subscription));
            } catch (RuntimeException failure) {
                // A failed outbox write rolls its claim back before the next subscription is attempted.
                log.error("Error publishing renewal eligibility for {}", subscription.getSubscriptionNumber(), failure);
            }
        }
    }

    private boolean kickoffDue(Subscription subscription, LocalDate today) {
        if (subscription.getTenantId() == null || subscription.getContractId() == null
                || subscription.getEndDate() == null) {
            return false;
        }
        Optional<ContractRenewalSettings> settings = renewalSettingsRepository
                .findByTenantIdAndContractId(subscription.getTenantId(), subscription.getContractId());
        if (settings.isEmpty()) {
            return false;
        }
        // hasOpenRenewalDraft=false: the quote-service consumer is idempotent (inbox + dedupe key).
        KickoffEligibilityStatus status = RenewalAutomationSettingsService.kickoffStatus(
                settings.get().isAutoKickoffEnabled(), settings.get().getAutoKickoffLeadDays(),
                subscription.getEndDate(), today, false);
        return status == KickoffEligibilityStatus.ELIGIBLE_FOR_DRAFT;
    }

    private void publishOnce(Subscription subscription) {
        // DRG-664: read renewal_mode. Eligibility publication is unchanged; AUTO_ROLL does not
        // invent an unattended term roll in this slice (fail-safe = today's behaviour).
        SubscriptionRenewalModePolicy.allowsAutoRoll(subscription);
        String key = SubscriptionRenewalEligibleEvent.dedupeKey(subscription.getId().toString(),
                subscription.getEndDate(), subscription.getRenewalDate());
        if (jdbc.update(CLAIM, key, subscription.getId(), subscription.getEndDate(), subscription.getRenewalDate()) == 0) {
            return;
        }
        SubscriptionRenewalEligibleEvent event = new SubscriptionRenewalEligibleEvent(
                subscription.getId().toString(), subscription.getRenewalDate(), subscription.getPlanName(),
                subscription.getUsageBand(), key);
        outboxEventPublisher.publish(AGGREGATE_TYPE, key,
                EventContractRegistry.SUBSCRIPTION_RENEWAL_ELIGIBLE_V1, event);
    }
}

package com.opencrm.contract.service;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.acl.ErpAdapter;
import com.opencrm.contract.acl.ErpSyncException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.mapper.SubscriptionMapper;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.security.CallerTenant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Service layer for subscription lifecycle management.
 * Authoritative source for subscription/asset state.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SubscriptionService {

    private final SubscriptionRepository subscriptionRepository;
    private final ErpAdapter erpAdapter;
    private final SubscriptionMapper subscriptionMapper;
    private final SubscriptionRateApplyService rateApply;
    private final CancellationNoticePolicy cancellationNotice;
    private final SubscriptionActivationService activation;

    @Transactional(readOnly = true)
    public SubscriptionDto getById(Long id) {
        return subscriptionMapper.toDto(findEntityById(id));
    }

    @Transactional(readOnly = true)
    public Page<SubscriptionDto> list(Pageable pageable) {
        UUID tenant = CallerTenant.currentOrNull();
        Page<Subscription> page = tenant == null
                ? subscriptionRepository.findAll(pageable)
                : subscriptionRepository.findByTenantId(tenant, pageable);
        return page.map(subscriptionMapper::toDto);
    }

    @Transactional(readOnly = true)
    public List<SubscriptionDto> getByCustomerId(String customerId) {
        UUID tenant = CallerTenant.currentOrNull();
        return subscriptionMapper.toDtoList(tenant == null
                ? subscriptionRepository.findByCustomerId(customerId)
                : subscriptionRepository.findByCustomerIdAndTenantId(customerId, tenant));
    }

    @Transactional(readOnly = true)
    public List<SubscriptionDto> getByStatus(SubscriptionStatus status) {
        UUID tenant = CallerTenant.currentOrNull();
        return subscriptionMapper.toDtoList(tenant == null
                ? subscriptionRepository.findByStatus(status)
                : subscriptionRepository.findByStatusAndTenantId(status, tenant));
    }

    public SubscriptionDto activate(Long id) {
        UUID tenant = CallerTenant.currentOrNull();
        Subscription subscription = (tenant == null
                ? subscriptionRepository.findByIdForUpdate(id)
                : subscriptionRepository.findByIdAndTenantIdForUpdate(id, tenant))
                .orElseThrow(() -> new ResourceNotFoundException("Subscription", id));
        // DRG-469: the shared PENDING to ACTIVE transition writes SubscriptionActivated in this transaction.
        activation.activate(subscription, SubscriptionActivationService.Source.API);
        rateApply.applyLocked(subscription);

        // Sync to ERP on activation — do not remove or bypass ErpAdapter
        try {
            String erpId = erpAdapter.syncToErp(subscription);
            if (erpId == null || erpId.isBlank()) {
                throw new ErpSyncException("ERP sync did not return a subscription ID");
            }
            subscription.setErpSubscriptionId(erpId);
            subscription.setErpSyncStatus("SYNCED");
        } catch (Exception e) {
            log.error("Failed to sync subscription {} to ERP", subscription.getSubscriptionNumber(), e);
            subscription.setErpSyncStatus("FAILED");
        }

        Subscription saved = subscriptionRepository.save(subscription);
        log.info("Activated subscription: {}", saved.getSubscriptionNumber());
        return subscriptionMapper.toDto(saved);
    }

    public SubscriptionDto suspend(Long id) {
        Subscription subscription = findEntityById(id);
        subscription.suspend();
        Subscription saved = subscriptionRepository.save(subscription);
        log.info("Suspended subscription: {}", saved.getSubscriptionNumber());
        return subscriptionMapper.toDto(saved);
    }

    public SubscriptionDto cancel(Long id) {
        Subscription subscription = findEntityById(id);
        cancellationNotice.enforce(subscription);
        subscription.cancel();
        Subscription saved = subscriptionRepository.save(subscription);
        log.info("Cancelled subscription: {}", saved.getSubscriptionNumber());
        return subscriptionMapper.toDto(saved);
    }

    private Subscription findEntityById(Long id) {
        UUID tenant = CallerTenant.currentOrNull();
        return (tenant == null
                ? subscriptionRepository.findById(id)
                : subscriptionRepository.findByIdAndTenantId(id, tenant))
                .orElseThrow(() -> new ResourceNotFoundException("Subscription", id));
    }
}

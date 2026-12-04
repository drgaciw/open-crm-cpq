package com.opencrm.contract.service;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.mapper.SubscriptionMapper;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.documents.ContractLineRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * DRG-469 AC-2 read model for GET /api/v1/subscriptions/{id}. RED stub: no enrichment yet.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SubscriptionDetailService {

    private final SubscriptionRepository subscriptions;
    private final SubscriptionMapper mapper;
    private final RampScheduleService rampSchedules;
    private final ContractLineRepository contractLines;

    public SubscriptionDto getById(Long id) {
        return mapper.toDto(subscriptions.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Subscription", id)));
    }

    static Integer termMonths(LocalDate start, LocalDate end) {
        return null;
    }
}

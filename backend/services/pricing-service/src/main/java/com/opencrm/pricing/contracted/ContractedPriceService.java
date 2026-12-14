package com.opencrm.pricing.contracted;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ContractedPriceRecordedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.customer.CustomerRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** RecordContractedPrice and GetContractedPrice (DRG-436). Contracted prices are append-only. */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ContractedPriceService implements ContractedPriceLookup {

    static final String INVALID_CODE = "INVALID_CONTRACTED_PRICE";
    static final String OVERLAP_CODE = "CONTRACTED_PRICE_OVERLAP";
    static final String CONFLICT_CODE = "CONTRACTED_PRICE_CONFLICT";
    private static final String OVERLAP_CONSTRAINT = "contracted_prices_no_overlap";
    private static final int PRICE_SCALE = 6;

    private final ContractedPriceRepository repository;
    private final CustomerRepository customerRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final Clock clock;

    /** Records a price and writes ContractedPriceRecorded to the outbox in the same transaction. */
    public ContractedPriceDto record(RecordContractedPriceRequest request) {
        if (request.validTo() != null && request.validTo().isBefore(request.validFrom())) {
            throw invalid("validTo must not be before validFrom");
        }
        if (request.unitPrice().stripTrailingZeros().scale() > PRICE_SCALE) {
            throw invalid("unitPrice must have at most " + PRICE_SCALE + " decimal places");
        }
        ContractedPriceApplicationMode mode = request.applicationMode() == null
                ? ContractedPriceApplicationMode.FINAL
                : request.applicationMode();
        List<String> normalizedAdjustments = normalizeAdjustments(request.allowedAdjustments());
        if (mode == ContractedPriceApplicationMode.FINAL && !normalizedAdjustments.isEmpty()) {
            throw invalid("allowedAdjustments must be empty when applicationMode is FINAL");
        }
        customerRepository.findByExternalIdAndDeletedFalse(request.customerExternalId())
                .orElseThrow(() -> new ResourceNotFoundException("Customer", request.customerExternalId()));
        boolean overlapping = repository
                .findLiveByKey(request.customerExternalId(), request.productExternalId(), request.currency())
                .stream()
                .anyMatch(existing -> overlaps(existing, request));
        if (overlapping) {
            throw overlap(request);
        }
        ContractedPrice price = ContractedPrice.builder()
                .customerExternalId(request.customerExternalId())
                .productExternalId(request.productExternalId())
                .currencyCode(request.currency())
                .unitPrice(request.unitPrice().setScale(PRICE_SCALE, RoundingMode.UNNECESSARY))
                .validFrom(request.validFrom())
                .validTo(request.validTo())
                .agreementReference(request.agreementReference())
                .recordedAt(clock.instant().truncatedTo(ChronoUnit.MICROS))
                .applicationMode(mode)
                .allowedAdjustments(serializeAdjustments(normalizedAdjustments))
                .build();
        ContractedPrice saved;
        try {
            saved = repository.saveAndFlush(price);
        } catch (DataIntegrityViolationException ex) {
            // A concurrent writer slipped past the application check; the V17 exclusion constraint caught it.
            if (String.valueOf(ex.getMostSpecificCause().getMessage()).contains(OVERLAP_CONSTRAINT)) {
                throw overlap(request);
            }
            throw ex;
        } catch (ConcurrencyFailureException ex) {
            // Two conflicting inserts can deadlock on the exclusion constraint instead of violating it.
            throw new BusinessException("Recording conflicted with a concurrent request; retry",
                    HttpStatus.CONFLICT, CONFLICT_CODE);
        }
        outboxEventPublisher.publish("ContractedPrice", saved.getUuid(),
                EventContractRegistry.CONTRACTED_PRICE_RECORDED_V1,
                new ContractedPriceRecordedEvent(saved.getUuid(), saved.getCustomerExternalId(),
                        saved.getProductExternalId(), saved.getCurrencyCode(), saved.getUnitPrice(),
                        saved.getValidFrom(), saved.getValidTo(), saved.getAgreementReference(),
                        saved.getRecordedAt()));
        log.info("Recorded contracted price {}", saved.getUuid());
        return toDto(saved);
    }

    /** The price effective on {@code asOf} (today when null); not found when there is none. */
    @Transactional(readOnly = true)
    public ContractedPriceDto get(String customerExternalId, String productExternalId, String currency,
                                  LocalDate asOf) {
        LocalDate date = effectiveDate(asOf);
        return lookup(customerExternalId, productExternalId, currency, date)
                .orElseThrow(() -> new ResourceNotFoundException("Contracted price for customer "
                        + customerExternalId + ", product " + productExternalId + ", currency " + currency
                        + " as of " + date + " not found"));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ContractedPriceDto> find(String customerExternalId, String productExternalId, String currency,
                                             LocalDate asOf) {
        return lookup(customerExternalId, productExternalId, currency, effectiveDate(asOf));
    }

    private Optional<ContractedPriceDto> lookup(String customerExternalId, String productExternalId,
                                                String currency, LocalDate date) {
        return repository.findEffective(customerExternalId, productExternalId, currency, date)
                .map(ContractedPriceService::toDto);
    }

    private LocalDate effectiveDate(LocalDate asOf) {
        return asOf != null ? asOf : LocalDate.now(clock);
    }

    /** Windows are inclusive; a null end is unbounded. */
    private static boolean overlaps(ContractedPrice existing, RecordContractedPriceRequest request) {
        return (existing.getValidTo() == null || !request.validFrom().isAfter(existing.getValidTo()))
                && (request.validTo() == null || !existing.getValidFrom().isAfter(request.validTo()));
    }

    private static ContractedPriceDto toDto(ContractedPrice price) {
        ContractedPriceApplicationMode mode = price.getApplicationMode() == null
                ? ContractedPriceApplicationMode.FINAL
                : price.getApplicationMode();
        return new ContractedPriceDto(price.getUuid(), price.getCustomerExternalId(), price.getProductExternalId(),
                price.getCurrencyCode(), price.getUnitPrice(), price.getValidFrom(), price.getValidTo(),
                price.getAgreementReference(), price.getRecordedAt(), mode,
                parseAdjustments(price.getAllowedAdjustments()));
    }

    private static List<String> normalizeAdjustments(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(text -> text.trim())
                .distinct()
                .toList();
    }

    private static String serializeAdjustments(List<String> normalized) {
        return normalized.isEmpty() ? null : String.join(",", normalized);
    }

    private static List<String> parseAdjustments(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(text -> text.trim())
                .filter(s -> !s.isEmpty())
                .distinct()
                .collect(Collectors.toList());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(message, INVALID_CODE);
    }

    private static BusinessException overlap(RecordContractedPriceRequest request) {
        return new BusinessException("A contracted price for customer " + request.customerExternalId()
                + ", product " + request.productExternalId() + ", currency " + request.currency()
                + " already covers part of this validity window", HttpStatus.CONFLICT, OVERLAP_CODE);
    }
}

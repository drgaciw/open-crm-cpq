package com.opencrm.pricing.ratetier;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Tenant-scoped persistence, lookup, and deterministic quoting-time evaluation for DRG-337 (BC-03-12)
 * usage rate-tier schedules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class RateTierService {

    public static final String TENANT_REQUIRED_CODE = "TENANT_REQUIRED";
    public static final String OVERLAP_CODE = "RATE_TIER_SCHEDULE_OVERLAP";
    public static final String CONFLICT_CODE = "RATE_TIER_SCHEDULE_CONFLICT";
    public static final String QUERY_INVALID_CODE = "RATE_TIER_QUERY_INVALID";

    private static final String OVERLAP_CONSTRAINT = "rate_tier_schedules_no_overlap";
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private final RateTierScheduleRepository repository;
    private final Clock clock;

    /**
     * Creates a tenant-scoped immutable rate-tier schedule after validating contiguity, bounds,
     * validity window, and non-overlap within the caller's verified JWT tenant.
     */
    public RateTierScheduleDto create(String tenantId, CreateRateTierScheduleRequest request) {
        String normalizedTenant = requireTenant(tenantId);
        if (request.validTo() != null && request.validTo().isBefore(request.validFrom())) {
            throw new BusinessException("validTo must not be before validFrom",
                    HttpStatus.BAD_REQUEST, RateTierEvaluator.INVALID_SCHEDULE_CODE);
        }

        String product = request.productExternalId().trim();
        String metric = request.metricCode().trim();
        String currency = request.currencyCode().trim();
        String roundingPolicyVersion = RateTierEvaluator.normalizeRoundingPolicyVersion(request.roundingPolicyVersion());
        int amountScale = RateTierEvaluator.resolveNewScheduleAmountScale(currency, roundingPolicyVersion);

        List<RateTierEvaluator.TierSpec> validatedTiers = RateTierEvaluator.validateAndNormalizeTiers(
                request.tiers().stream()
                        .map(t -> new RateTierEvaluator.TierSpec(
                                t.tierOrder(),
                                t.lowerBound(),
                                t.upperBound(),
                                t.unitRate(),
                                t.flatFee()))
                        .toList(),
                amountScale);

        boolean overlapping = repository.findLiveByKey(normalizedTenant, product, metric, currency)
                .stream()
                .anyMatch(existing -> overlaps(existing, request.validFrom(), request.validTo()));
        if (overlapping) {
            throw overlap(product, metric, currency);
        }

        RateTierSchedule schedule = RateTierSchedule.builder()
                .tenantId(normalizedTenant)
                .productExternalId(product)
                .metricCode(metric)
                .currencyCode(currency)
                .tierModel(request.tierModel())
                .unitOfMeasure(trimToNull(request.unitOfMeasure()))
                .validFrom(request.validFrom())
                .validTo(request.validTo())
                .scheduleVersion(request.scheduleVersion() == null ? 1 : request.scheduleVersion())
                .description(trimToNull(request.description()))
                .roundingPolicyVersion(roundingPolicyVersion)
                .build();

        for (RateTierEvaluator.TierSpec tierSpec : validatedTiers) {
            schedule.addTier(RateTier.builder()
                    .tierOrder(tierSpec.tierOrder())
                    .lowerBound(tierSpec.lowerBound())
                    .upperBound(tierSpec.upperBound())
                    .unitRate(tierSpec.unitRate())
                    .flatFee(tierSpec.flatFee())
                    .build());
        }

        RateTierSchedule saved;
        try {
            saved = repository.saveAndFlush(schedule);
        } catch (DataIntegrityViolationException ex) {
            if (String.valueOf(ex.getMostSpecificCause().getMessage()).contains(OVERLAP_CONSTRAINT)) {
                throw overlap(product, metric, currency);
            }
            throw ex;
        } catch (ConcurrencyFailureException ex) {
            throw new BusinessException("Rate tier schedule creation conflicted with a concurrent request; retry",
                    HttpStatus.CONFLICT, CONFLICT_CODE);
        }

        log.info("Created rate tier schedule {} (tenant={}, product={}, metric={}, currency={}, model={})",
                saved.getUuid(), normalizedTenant, product, metric, currency, saved.getTierModel());
        return toDto(saved);
    }

    /** Loads a schedule by UUID strictly within the caller's tenant (cross-tenant returns 404). */
    @Transactional(readOnly = true)
    public RateTierScheduleDto getByUuid(String tenantId, String uuid) {
        String normalizedTenant = requireTenant(tenantId);
        if (uuid == null || uuid.isBlank()) {
            throw new BusinessException("uuid is required", HttpStatus.BAD_REQUEST, QUERY_INVALID_CODE);
        }
        RateTierSchedule schedule = repository.findByUuidAndTenantIdAndDeletedFalse(uuid.trim(), normalizedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("RateTierSchedule", uuid));
        return toDto(schedule);
    }

    /** Resolves the active schedule on {@code asOfDate} (defaults to today) within the caller's tenant. */
    @Transactional(readOnly = true)
    public RateTierScheduleDto resolve(
            String tenantId,
            String productExternalId,
            String metricCode,
            String currencyCode,
            LocalDate asOfDate) {
        String normalizedTenant = requireTenant(tenantId);
        LocalDate date = effectiveDate(asOfDate);
        RateTierSchedule schedule = findEffectiveOrThrow(
                normalizedTenant, productExternalId, metricCode, currencyCode, date);
        return toDto(schedule);
    }

    /**
     * Evaluates an estimated usage volume against an explicit {@code scheduleUuid} or the resolved active
     * schedule within the caller's verified JWT tenant.
     */
    @Transactional(readOnly = true)
    public RateTierEvaluationResponse evaluate(String tenantId, EvaluateRateTierRequest request) {
        String normalizedTenant = requireTenant(tenantId);
        LocalDate date = effectiveDate(request.asOfDate());

        RateTierSchedule schedule;
        if (request.scheduleUuid() != null && !request.scheduleUuid().isBlank()) {
            String uuid = request.scheduleUuid().trim();
            schedule = repository.findByUuidAndTenantIdAndDeletedFalse(uuid, normalizedTenant)
                    .orElseThrow(() -> new ResourceNotFoundException("RateTierSchedule", uuid));
        } else {
            if (request.productExternalId() == null || request.productExternalId().isBlank()) {
                throw invalidQuery("productExternalId is required when scheduleUuid is not provided");
            }
            if (request.metricCode() == null || request.metricCode().isBlank()) {
                throw invalidQuery("metricCode is required when scheduleUuid is not provided");
            }
            if (request.currencyCode() == null || !CURRENCY_PATTERN.matcher(request.currencyCode().trim()).matches()) {
                throw invalidQuery("currencyCode must be three upper-case letters when scheduleUuid is not provided");
            }
            schedule = findEffectiveOrThrow(
                    normalizedTenant,
                    request.productExternalId().trim(),
                    request.metricCode().trim(),
                    request.currencyCode().trim(),
                    date);
        }

        return RateTierEvaluator.evaluate(toSnapshot(schedule), request.estimatedQuantity(), date);
    }

    private RateTierSchedule findEffectiveOrThrow(
            String tenantId,
            String productExternalId,
            String metricCode,
            String currencyCode,
            LocalDate date) {
        return repository.findEffective(tenantId, productExternalId, metricCode, currencyCode, date)
                .orElseThrow(() -> new ResourceNotFoundException("Rate tier schedule for product "
                        + productExternalId + ", metric " + metricCode + ", currency " + currencyCode
                        + " as of " + date + " not found"));
    }

    private LocalDate effectiveDate(LocalDate asOfDate) {
        return asOfDate != null ? asOfDate : LocalDate.now(clock);
    }

    private static boolean overlaps(RateTierSchedule existing, LocalDate validFrom, LocalDate validTo) {
        return (existing.getValidTo() == null || !validFrom.isAfter(existing.getValidTo()))
                && (validTo == null || !existing.getValidFrom().isAfter(validTo));
    }

    private static RateTierScheduleDto toDto(RateTierSchedule schedule) {
        List<RateTierDto> tierDtos = schedule.getTiers().stream()
                .map(t -> new RateTierDto(
                        t.getTierOrder(),
                        t.getLowerBound(),
                        t.getUpperBound(),
                        t.getUnitRate(),
                        t.getFlatFee()))
                .toList();
        return new RateTierScheduleDto(
                schedule.getUuid(),
                schedule.getTenantId(),
                schedule.getProductExternalId(),
                schedule.getMetricCode(),
                schedule.getCurrencyCode(),
                schedule.getTierModel(),
                schedule.getUnitOfMeasure(),
                schedule.getValidFrom(),
                schedule.getValidTo(),
                schedule.getScheduleVersion(),
                schedule.getDescription(),
                tierDtos,
                schedule.getCreatedAt(),
                schedule.getRoundingPolicyVersion() == null
                        ? RateTierEvaluator.DEFAULT_ROUNDING_POLICY_VERSION
                        : schedule.getRoundingPolicyVersion());
    }

    private static RateTierEvaluator.ScheduleSnapshot toSnapshot(RateTierSchedule schedule) {
        List<RateTierEvaluator.TierSpec> specs = schedule.getTiers().stream()
                .map(t -> new RateTierEvaluator.TierSpec(
                        t.getTierOrder(),
                        t.getLowerBound(),
                        t.getUpperBound(),
                        t.getUnitRate(),
                        t.getFlatFee()))
                .toList();
        return new RateTierEvaluator.ScheduleSnapshot(
                schedule.getUuid(),
                schedule.getScheduleVersion(),
                schedule.getTenantId(),
                schedule.getProductExternalId(),
                schedule.getMetricCode(),
                schedule.getCurrencyCode(),
                schedule.getTierModel(),
                schedule.getUnitOfMeasure(),
                schedule.getValidFrom(),
                schedule.getValidTo(),
                specs,
                schedule.getRoundingPolicyVersion());
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED_CODE);
        }
        return tenantId.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static BusinessException invalidQuery(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, QUERY_INVALID_CODE);
    }

    private static BusinessException overlap(String product, String metric, String currency) {
        return new BusinessException("An active rate tier schedule for product " + product
                + ", metric " + metric + ", currency " + currency
                + " already covers part of this validity window", HttpStatus.CONFLICT, OVERLAP_CODE);
    }
}

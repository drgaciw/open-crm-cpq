package com.opencrm.crm.deal.registration;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.DealRegisteredEvent;
import com.opencrm.common.event.dto.RegistrationApprovedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.ApproveRegistrationRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.DealRegistrationResponse;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RegisterDealRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RejectRegistrationRequest;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * DRG-498 / BC-16-03 Partner Deal Registration service ({@code RegisterDeal}, {@code ApproveRegistration},
 * {@code RejectRegistration}) with duplicate-account conflict detection and single-emitter outbox publishing.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class DealRegistrationService {

    public static final String AUTHENTICATION_REQUIRED = "AUTHENTICATION_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String INVALID_DEAL_REGISTRATION = "INVALID_DEAL_REGISTRATION";
    public static final String INVALID_REGISTRATION_STATE = "INVALID_REGISTRATION_STATE";
    public static final String CONFLICT_NOTES_REQUIRED = "CONFLICT_NOTES_REQUIRED";

    private static final String DEFAULT_CURRENCY = "USD";
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");
    private static final Set<DealRegistrationStatus> ACTIVE_CONFLICT_STATUSES = EnumSet.of(
            DealRegistrationStatus.SUBMITTED,
            DealRegistrationStatus.CONFLICT_FLAGGED,
            DealRegistrationStatus.APPROVED);

    private final DealRegistrationRepository repository;
    private final DealRegistrationAccountLookup accountLookup;
    private final OutboxEventPublisher outboxEventPublisher;
    private final Clock clock;

    public DealRegistrationResponse registerDeal(RegisterDealRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        if (request == null || request.accountId() == null) {
            throw new BusinessException("accountId is required",
                    HttpStatus.BAD_REQUEST, INVALID_DEAL_REGISTRATION);
        }
        String partnerId = requireNonBlank(request.partnerId(), "partnerId", 128);
        String dealName = requireNonBlank(request.dealName(), "dealName", 255);
        BigDecimal estimatedAmount = request.estimatedAmount();
        if (estimatedAmount != null && estimatedAmount.signum() < 0) {
            throw new BusinessException("estimatedAmount must be non-negative",
                    HttpStatus.BAD_REQUEST, INVALID_DEAL_REGISTRATION);
        }
        String currencyCode = normalizeCurrency(request.currencyCode());

        if (!accountLookup.existsActiveAccount(request.accountId())) {
            throw new ResourceNotFoundException("Organization", request.accountId());
        }

        List<DealRegistration> activeOnAccount = repository
                .findByTenantIdAndAccountIdAndDeletedFalseAndStatusInOrderByRegisteredAtAscIdAsc(
                        actor.tenantId(), request.accountId(), ACTIVE_CONFLICT_STATUSES);

        boolean conflictFlagged = !activeOnAccount.isEmpty();
        DealRegistrationStatus initialStatus = conflictFlagged
                ? DealRegistrationStatus.CONFLICT_FLAGGED
                : DealRegistrationStatus.SUBMITTED;
        String conflictingIds = conflictFlagged
                ? activeOnAccount.stream()
                        .map(existing -> existing.getId().toString())
                        .collect(Collectors.joining(","))
                : null;

        Instant now = clock.instant();
        DealRegistration entity = DealRegistration.builder()
                .id(UUID.randomUUID())
                .tenantId(actor.tenantId())
                .accountId(request.accountId())
                .partnerId(partnerId)
                .dealName(dealName)
                .estimatedAmount(estimatedAmount)
                .currencyCode(currencyCode)
                .status(initialStatus)
                .conflictFlagged(conflictFlagged)
                .conflictingRegistrationIds(conflictingIds)
                .registeredBy(actor.actorId())
                .registeredAt(now)
                .createdAt(now)
                .deleted(false)
                .build();

        DealRegistration saved = repository.saveAndFlush(entity);
        outboxEventPublisher.publish(
                "DealRegistration",
                saved.getId().toString(),
                EventContractRegistry.DEAL_REGISTERED_V1,
                new DealRegisteredEvent(
                        saved.getId(),
                        saved.getTenantId(),
                        saved.getAccountId(),
                        saved.getPartnerId(),
                        saved.getDealName(),
                        saved.getEstimatedAmount(),
                        saved.getCurrencyCode(),
                        saved.isConflictFlagged(),
                        saved.getRegisteredBy(),
                        saved.getRegisteredAt()));
        return DealRegistrationResponse.from(saved);
    }

    public DealRegistrationResponse approveRegistration(UUID registrationId, ApproveRegistrationRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        DealRegistration entity = loadScoped(registrationId, actor.tenantId());
        if (entity.getStatus() == DealRegistrationStatus.APPROVED
                || entity.getStatus() == DealRegistrationStatus.REJECTED) {
            throw new BusinessException(
                    "Deal registration is already finalized in status " + entity.getStatus(),
                    HttpStatus.CONFLICT,
                    INVALID_REGISTRATION_STATE);
        }
        String notes = request == null ? null : blankToNull(request.notes());
        if (entity.getStatus() == DealRegistrationStatus.CONFLICT_FLAGGED && notes == null) {
            throw new BusinessException(
                    "Conflict resolution notes are required to approve a conflict-flagged deal registration",
                    HttpStatus.BAD_REQUEST,
                    CONFLICT_NOTES_REQUIRED);
        }

        Instant now = clock.instant();
        entity.setStatus(DealRegistrationStatus.APPROVED);
        entity.setApprovedBy(actor.actorId());
        entity.setDecisionNotes(notes);
        entity.setDecidedAt(now);
        entity.setUpdatedAt(now);

        DealRegistration saved = repository.saveAndFlush(entity);
        outboxEventPublisher.publish(
                "DealRegistration",
                saved.getId().toString(),
                EventContractRegistry.REGISTRATION_APPROVED_V1,
                new RegistrationApprovedEvent(
                        saved.getId(),
                        saved.getTenantId(),
                        saved.getAccountId(),
                        saved.getPartnerId(),
                        saved.getApprovedBy(),
                        saved.getDecisionNotes(),
                        saved.getDecidedAt()));
        return DealRegistrationResponse.from(saved);
    }

    public DealRegistrationResponse rejectRegistration(UUID registrationId, RejectRegistrationRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        DealRegistration entity = loadScoped(registrationId, actor.tenantId());
        if (entity.getStatus() == DealRegistrationStatus.APPROVED
                || entity.getStatus() == DealRegistrationStatus.REJECTED) {
            throw new BusinessException(
                    "Deal registration is already finalized in status " + entity.getStatus(),
                    HttpStatus.CONFLICT,
                    INVALID_REGISTRATION_STATE);
        }
        String notes = request == null ? null : blankToNull(request.notes());
        if (notes == null) {
            throw new BusinessException(
                    "Rejection notes are required",
                    HttpStatus.BAD_REQUEST,
                    INVALID_DEAL_REGISTRATION);
        }

        Instant now = clock.instant();
        entity.setStatus(DealRegistrationStatus.REJECTED);
        entity.setDecisionNotes(notes);
        entity.setDecidedAt(now);
        entity.setUpdatedAt(now);

        DealRegistration saved = repository.saveAndFlush(entity);
        return DealRegistrationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public DealRegistrationResponse getRegistration(UUID registrationId) {
        AuthenticatedActor actor = requireHumanWithTenant();
        return DealRegistrationResponse.from(loadScoped(registrationId, actor.tenantId()));
    }

    @Transactional(readOnly = true)
    public List<DealRegistrationResponse> listRegistrations(Long accountId, DealRegistrationStatus status) {
        AuthenticatedActor actor = requireHumanWithTenant();
        return repository.findScoped(actor.tenantId(), accountId, status).stream()
                .map(DealRegistrationResponse::from)
                .toList();
    }

    private DealRegistration loadScoped(UUID registrationId, String tenantId) {
        if (registrationId == null) {
            throw new ResourceNotFoundException("DealRegistration", "null");
        }
        return repository.findByIdAndTenantIdAndDeletedFalse(registrationId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("DealRegistration", registrationId.toString()));
    }

    private AuthenticatedActor requireHumanWithTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for deal registration operations",
                        HttpStatus.UNAUTHORIZED,
                        AUTHENTICATION_REQUIRED));
        String tenantId = blankToNull(user.getTenantId());
        if (tenantId == null) {
            throw new BusinessException(
                    "Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN,
                    TENANT_REQUIRED);
        }
        String actorId = blankToNull(user.getUserId());
        if (actorId == null) {
            throw new BusinessException(
                    "Authenticated user identity is required",
                    HttpStatus.UNAUTHORIZED,
                    AUTHENTICATION_REQUIRED);
        }
        return new AuthenticatedActor(tenantId, actorId);
    }

    private static String requireNonBlank(String value, String field, int maxLength) {
        String normalized = blankToNull(value);
        if (normalized == null || normalized.length() > maxLength) {
            throw new BusinessException(
                    field + " is required and must be at most " + maxLength + " characters",
                    HttpStatus.BAD_REQUEST,
                    INVALID_DEAL_REGISTRATION);
        }
        return normalized;
    }

    private static String normalizeCurrency(String value) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            return DEFAULT_CURRENCY;
        }
        String upper = normalized.toUpperCase(Locale.ROOT);
        if (!CURRENCY_PATTERN.matcher(upper).matches()) {
            throw new BusinessException(
                    "currencyCode must be a 3-letter ISO currency code",
                    HttpStatus.BAD_REQUEST,
                    INVALID_DEAL_REGISTRATION);
        }
        return upper;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private record AuthenticatedActor(String tenantId, String actorId) {
    }
}

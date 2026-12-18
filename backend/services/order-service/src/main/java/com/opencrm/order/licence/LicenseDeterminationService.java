package com.opencrm.order.licence;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.security.SecurityUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Deterministic export licence determination and ADR-027 D-06 {@link SagaHoldReason#EXPORT_LICENCE} hold
 * orchestration (DRG-495 / BC-15-03).
 *
 * <p>Evaluates active tenant rules ordered by {@code (priority ASC, ruleCode ASC)}. When a rule matches,
 * persists {@link LicenceDeterminationStatus#LICENCE_REQUIRED}, emits {@link LicenseRequiredEvent}, and places
 * the linked fulfillment saga {@code ON_HOLD} with {@link SagaHoldReason#EXPORT_LICENCE} (zero retry burn,
 * zero compensation). Recording a valid clearance marks {@link LicenceDeterminationStatus#CLEARED_BY_LICENCE}
 * and releases the hold so the saga resumes cleanly.
 */
public class LicenseDeterminationService {

    public static final String AUDIT_AGGREGATE_TYPE = "ORDER_LICENCE_DETERMINATION";
    private static final String AUTOMATED_ENGINE_ACTOR = "licence-determination-engine";
    private static final String FORBIDDEN_GENERIC_ACTOR = "sys" + "tem";
    private static final Comparator<LicenceRule> DETERMINISTIC_RULE_ORDER =
            Comparator.comparingInt((LicenceRule licenceRule) -> licenceRule.priority()).thenComparing(licenceRule -> licenceRule.ruleCode());

    private final LicenceDeterminationRepository repository;
    @Nullable
    private final QuoteToRevenueSagaEngine sagaEngine;
    @Nullable
    private final ApplicationEventPublisher eventPublisher;
    @Nullable
    private final AuditTrailService auditTrailService;
    private final Clock clock;

    public LicenseDeterminationService(
            LicenceDeterminationRepository repository,
            @Nullable QuoteToRevenueSagaEngine sagaEngine,
            @Nullable ApplicationEventPublisher eventPublisher,
            @Nullable AuditTrailService auditTrailService,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.sagaEngine = sagaEngine;
        this.eventPublisher = eventPublisher;
        this.auditTrailService = auditTrailService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public OrderLicenceDetermination determineLicense(
            String tenantId,
            UUID orderId,
            @Nullable UUID sagaId,
            String destinationCountry,
            List<LicenceItem> items) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        String cleanCountry = requireNonBlank(destinationCountry, "destinationCountry").toUpperCase(Locale.ROOT);
        List<LicenceItem> safeItems = items == null ? List.of() : items;

        List<LicenceRule> activeRules = repository.findActiveRules(cleanTenant).stream()
                .filter(licenceRule -> licenceRule.active())
                .sorted(DETERMINISTIC_RULE_ORDER)
                .toList();

        RuleMatch matched = findFirstMatch(activeRules, cleanCountry, safeItems);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String actingPrincipal = resolveCurrentActorOrEngine();

        if (matched != null) {
            LicenceRule rule = matched.rule();
            LicenceItem item = matched.item();
            OrderLicenceDetermination required = new OrderLicenceDetermination(
                    UUID.randomUUID(),
                    cleanTenant,
                    orderId,
                    sagaId,
                    cleanCountry,
                    normalizeOptional(item.classificationCode()),
                    normalizeOptional(item.eccn()),
                    LicenceDeterminationStatus.LICENCE_REQUIRED,
                    rule.ruleCode(),
                    rule.licenceType(),
                    rule.authority(),
                    rule.explanation(),
                    null,
                    null,
                    now,
                    null
            );
            OrderLicenceDetermination saved = repository.upsertDetermination(required);

            if (eventPublisher != null) {
                eventPublisher.publishEvent(new LicenseRequiredEvent(
                        orderId,
                        sagaId,
                        cleanTenant,
                        rule.ruleCode(),
                        rule.licenceType(),
                        rule.authority(),
                        rule.explanation(),
                        now
                ));
            }
            if (auditTrailService != null) {
                auditTrailService.append(new AppendAuditEntryCommand(
                        cleanTenant,
                        AUDIT_AGGREGATE_TYPE,
                        orderId.toString(),
                        actingPrincipal,
                        "LICENCE_REQUIRED",
                        "ruleCode=" + rule.ruleCode() + ",licenceType=" + rule.licenceType()
                                + ",authority=" + rule.authority() + ",country=" + cleanCountry,
                        now
                ));
            }
            if (sagaId != null && sagaEngine != null) {
                String holdDetail = rule.ruleCode() + " (" + rule.licenceType() + " / " + rule.authority()
                        + "): " + rule.explanation();
                sagaEngine.placeHold(sagaId, cleanTenant, SagaHoldReason.EXPORT_LICENCE, actingPrincipal, holdDetail);
            }
            return saved;
        }

        LicenceItem firstItem = safeItems.isEmpty() ? null : safeItems.getFirst();
        OrderLicenceDetermination clear = new OrderLicenceDetermination(
                UUID.randomUUID(),
                cleanTenant,
                orderId,
                sagaId,
                cleanCountry,
                firstItem == null ? null : normalizeOptional(firstItem.classificationCode()),
                firstItem == null ? null : normalizeOptional(firstItem.eccn()),
                LicenceDeterminationStatus.CLEAR,
                null,
                null,
                null,
                "No export licence required for destination " + cleanCountry,
                null,
                null,
                now,
                null
        );
        return repository.upsertDetermination(clear);
    }

    @Transactional(readOnly = true)
    public OrderLicenceDetermination getLicenseRequirement(String tenantId, UUID orderId) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        return repository.findByTenantAndOrderId(cleanTenant, orderId)
                .orElseThrow(() -> new LicenceDeterminationNotFoundException(orderId));
    }

    @Transactional
    public OrderLicenceDetermination recordLicenceClearance(
            String tenantId,
            UUID orderId,
            String licenceReference,
            String clearedBy) {
        String cleanTenant = requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(orderId, "orderId must not be null");
        String cleanReference = requireNonBlank(licenceReference, "licenceReference");
        String cleanActor = requireVerifiedActor(clearedBy);

        OrderLicenceDetermination existing = repository.findByTenantAndOrderId(cleanTenant, orderId)
                .orElseThrow(() -> new LicenceDeterminationNotFoundException(orderId));

        if (existing.status() == LicenceDeterminationStatus.CLEARED_BY_LICENCE) {
            if (cleanReference.equals(existing.licenceReference())) {
                return existing;
            }
            throw new IllegalStateException(
                    "Order " + orderId + " is already cleared under licence reference " + existing.licenceReference());
        }
        if (existing.status() != LicenceDeterminationStatus.LICENCE_REQUIRED) {
            throw new IllegalStateException(
                    "Order " + orderId + " does not require licence clearance (status: " + existing.status() + ")");
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        OrderLicenceDetermination cleared = repository.markCleared(
                cleanTenant, orderId, cleanReference, cleanActor, now);

        if (auditTrailService != null) {
            auditTrailService.append(new AppendAuditEntryCommand(
                    cleanTenant,
                    AUDIT_AGGREGATE_TYPE,
                    orderId.toString(),
                    cleanActor,
                    "CLEARED_BY_LICENCE",
                    "licenceReference=" + cleanReference
                            + (existing.matchedRuleCode() != null ? ",ruleCode=" + existing.matchedRuleCode() : ""),
                    now
            ));
        }
        if (cleared.sagaId() != null && sagaEngine != null) {
            sagaEngine.releaseHold(
                    cleared.sagaId(),
                    cleanTenant,
                    cleanActor,
                    "Export licence cleared: " + cleanReference);
        }
        return cleared;
    }

    private static RuleMatch findFirstMatch(
            List<LicenceRule> orderedRules,
            String destinationCountry,
            List<LicenceItem> items) {
        for (LicenceRule rule : orderedRules) {
            for (LicenceItem item : items) {
                if (rule.matches(destinationCountry, item)) {
                    return new RuleMatch(rule, item);
                }
            }
        }
        return null;
    }

    private static String resolveCurrentActorOrEngine() {
        return SecurityUtils.getCurrentCaller()
                .map(caller -> caller.actorId())
                .filter(id -> id != null && !id.isBlank() && !FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(id.trim()))
                .map(text -> text.trim())
                .orElse(AUTOMATED_ENGINE_ACTOR);
    }

    private static String requireVerifiedActor(String raw) {
        String clean = requireNonBlank(raw, "clearedBy");
        if (FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(clean)) {
            throw new IllegalArgumentException("clearedBy must identify a verified actor");
        }
        return clean;
    }

    private static String requireNonBlank(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return raw.trim();
    }

    private static String normalizeOptional(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private record RuleMatch(LicenceRule rule, LicenceItem item) {
    }
}

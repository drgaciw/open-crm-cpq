package com.opencrm.pricing.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.decision.CommercialDecisionDtos.CommercialDecisionSnapshotDto;
import com.opencrm.pricing.decision.CommercialDecisionDtos.ConfirmCommercialDecisionRequest;
import com.opencrm.pricing.decision.CommercialDecisionDtos.DigestVerificationDto;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * DRG-612 append-only commercial decision confirmation service.
 *
 * <p>Enforces idempotent confirmation keyed by {@code (tenantId, idempotencyKey)} with canonical
 * SHA-256 digest verification, rejects preview-only inputs ({@code 422 PREVIEW_CANNOT_CONFIRM}),
 * rejects missing tenant/actor or generic non-principal actor tokens, and provides tenant-scoped
 * read and digest verification endpoints.</p>
 */
@Service
public class CommercialDecisionSnapshotService {

    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String PREVIEW_CANNOT_CONFIRM = "PREVIEW_CANNOT_CONFIRM";
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String INVALID_JSON = "INVALID_JSON";
    public static final int DEFAULT_RETENTION_DAYS = 2555;

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private final CommercialDecisionSnapshotRepository repository;
    private final Clock clock;
    private final ObjectProvider<PlatformTransactionManager> transactionManagerProvider;
    private final ObjectMapper canonicalMapper;

    @Autowired
    public CommercialDecisionSnapshotService(
            CommercialDecisionSnapshotRepository repository,
            Clock clock,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this.repository = repository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.transactionManagerProvider = transactionManagerProvider;
        this.canonicalMapper = new ObjectMapper();
    }

    public CommercialDecisionSnapshotService(CommercialDecisionSnapshotRepository repository, Clock clock) {
        this(repository, clock, null);
    }

    public CommercialDecisionSnapshotDto confirm(
            String tenantId,
            String actorId,
            ConfirmCommercialDecisionRequest request) {
        String normalizedTenant = requireTenant(tenantId);
        String normalizedActor = requireActor(actorId);
        if (request == null) {
            throw new BusinessException("Confirmation request is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        if (Boolean.TRUE.equals(request.previewOnly())) {
            throw new BusinessException("Preview output cannot be confirmed as a commercial decision",
                    HttpStatus.UNPROCESSABLE_CONTENT, PREVIEW_CANNOT_CONFIRM);
        }

        String idempotencyKey = requireText(request.idempotencyKey(), "idempotencyKey");
        String quoteId = requireText(request.quoteId(), "quoteId");
        String quoteLineId = requireText(request.quoteLineId(), "quoteLineId");
        String policyId = requireText(request.policyId(), "policyId");
        String policyVersion = requireText(request.policyVersion(), "policyVersion");
        String pricingMode = requireText(request.pricingMode(), "pricingMode");
        if (request.scheduleRevision() == null) {
            throw new BusinessException("scheduleRevision is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        long scheduleRevision = request.scheduleRevision();
        String currencyCode = requireText(request.currencyCode(), "currencyCode");
        if (!CURRENCY_PATTERN.matcher(currencyCode).matches()) {
            throw new BusinessException("currencyCode must be three upper-case ISO letters",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        if (request.confirmedUnitPrice() == null || request.confirmedExtendedAmount() == null) {
            throw new BusinessException("confirmedUnitPrice and confirmedExtendedAmount are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        BigDecimal unitPrice = request.confirmedUnitPrice().setScale(4, RoundingMode.HALF_UP);
        BigDecimal extendedAmount = request.confirmedExtendedAmount().setScale(4, RoundingMode.HALF_UP);

        int retentionDays = request.retentionDays() != null ? request.retentionDays() : DEFAULT_RETENTION_DAYS;
        if (retentionDays < 1) {
            throw new BusinessException("retentionDays must be at least 1",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }

        String canonicalInputs = canonicalizeJson(request.inputsJson(), "inputsJson");
        String canonicalOutputs = canonicalizeJson(request.outputsJson(), "outputsJson");
        String canonicalExplanations = canonicalizeJson(request.explanationsJson(), "explanationsJson");

        String digest = computeSnapshotDigest(
                normalizedTenant,
                quoteId,
                quoteLineId,
                policyId,
                policyVersion,
                pricingMode,
                scheduleRevision,
                currencyCode,
                unitPrice,
                extendedAmount,
                canonicalInputs,
                canonicalOutputs,
                canonicalExplanations
        );

        Optional<CommercialDecisionSnapshot> existing =
                findExistingInFreshReadOnlyTx(normalizedTenant, idempotencyKey);
        if (existing.isPresent()) {
            return resolveExisting(existing.get(), digest);
        }

        Instant confirmedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant retentionUntil = confirmedAt.plus(retentionDays, ChronoUnit.DAYS);

        CommercialDecisionSnapshot entity = CommercialDecisionSnapshot.builder()
                .id(UUID.randomUUID())
                .tenantId(normalizedTenant)
                .idempotencyKey(idempotencyKey)
                .quoteId(quoteId)
                .quoteLineId(quoteLineId)
                .policyId(policyId)
                .policyVersion(policyVersion)
                .pricingMode(pricingMode)
                .scheduleRevision(scheduleRevision)
                .currencyCode(currencyCode)
                .confirmedUnitPrice(unitPrice)
                .confirmedExtendedAmount(extendedAmount)
                .inputsJson(canonicalInputs)
                .outputsJson(canonicalOutputs)
                .explanationsJson(canonicalExplanations)
                .snapshotDigest(digest)
                .actorId(normalizedActor)
                .confirmedAt(confirmedAt)
                .retentionUntil(retentionUntil)
                .build();

        try {
            CommercialDecisionSnapshot saved = saveInNewTx(entity);
            return toDto(saved, false);
        } catch (DataIntegrityViolationException ex) {
            Optional<CommercialDecisionSnapshot> raced =
                    findExistingInFreshReadOnlyTx(normalizedTenant, idempotencyKey);
            if (raced.isPresent()) {
                return resolveExisting(raced.get(), digest);
            }
            throw ex;
        }
    }

    private CommercialDecisionSnapshot saveInNewTx(CommercialDecisionSnapshot entity) {
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null
                : transactionManagerProvider.getIfAvailable();
        if (txManager == null) {
            return repository.saveAndFlush(entity);
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> repository.saveAndFlush(entity));
    }

    private Optional<CommercialDecisionSnapshot> findExistingInFreshReadOnlyTx(
            String tenantId,
            String idempotencyKey) {
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null
                : transactionManagerProvider.getIfAvailable();
        if (txManager == null) {
            return repository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey);
        }
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        Optional<CommercialDecisionSnapshot> found =
                template.execute(status -> repository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey));
        return found != null ? found : Optional.empty();
    }

    @Transactional(readOnly = true)
    public CommercialDecisionSnapshotDto getById(String tenantId, UUID id) {
        String normalizedTenant = requireTenant(tenantId);
        CommercialDecisionSnapshot snapshot = repository.findByIdAndTenantId(id, normalizedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialDecisionSnapshot", String.valueOf(id)));
        return toDto(snapshot, false);
    }

    @Transactional(readOnly = true)
    public DigestVerificationDto verifyDigest(String tenantId, UUID id) {
        String normalizedTenant = requireTenant(tenantId);
        CommercialDecisionSnapshot snapshot = repository.findByIdAndTenantId(id, normalizedTenant)
                .orElseThrow(() -> new ResourceNotFoundException("CommercialDecisionSnapshot", String.valueOf(id)));

        String canonicalInputs = canonicalizeJson(snapshot.getInputsJson(), "inputsJson");
        String canonicalOutputs = canonicalizeJson(snapshot.getOutputsJson(), "outputsJson");
        String canonicalExplanations = canonicalizeJson(snapshot.getExplanationsJson(), "explanationsJson");

        String recomputed = computeSnapshotDigest(
                snapshot.getTenantId(),
                snapshot.getQuoteId(),
                snapshot.getQuoteLineId(),
                snapshot.getPolicyId(),
                snapshot.getPolicyVersion(),
                snapshot.getPricingMode(),
                snapshot.getScheduleRevision(),
                snapshot.getCurrencyCode(),
                snapshot.getConfirmedUnitPrice().setScale(4, RoundingMode.HALF_UP),
                snapshot.getConfirmedExtendedAmount().setScale(4, RoundingMode.HALF_UP),
                canonicalInputs,
                canonicalOutputs,
                canonicalExplanations
        );

        boolean valid = recomputed.equals(snapshot.getSnapshotDigest());
        return new DigestVerificationDto(
                snapshot.getId(),
                snapshot.getTenantId(),
                valid,
                snapshot.getSnapshotDigest(),
                recomputed
        );
    }

    private CommercialDecisionSnapshotDto resolveExisting(CommercialDecisionSnapshot existing, String digest) {
        if (!digest.equals(existing.getSnapshotDigest())) {
            throw new BusinessException(
                    "Idempotency key '" + existing.getIdempotencyKey()
                            + "' is already bound to a different commercial decision snapshot digest",
                    HttpStatus.CONFLICT, IDEMPOTENCY_CONFLICT);
        }
        return toDto(existing, true);
    }

    String canonicalizeJson(Object raw, String fieldName) {
        if (raw == null) {
            throw new BusinessException(fieldName + " is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        try {
            JsonNode tree;
            if (raw instanceof String text) {
                if (text.isBlank()) {
                    throw new BusinessException(fieldName + " must be valid JSON",
                            HttpStatus.UNPROCESSABLE_CONTENT, INVALID_JSON);
                }
                tree = canonicalMapper.readTree(text);
            } else {
                tree = canonicalMapper.valueToTree(raw);
            }
            if (tree == null || tree.isMissingNode()) {
                throw new BusinessException(fieldName + " must be valid JSON",
                        HttpStatus.UNPROCESSABLE_CONTENT, INVALID_JSON);
            }
            JsonNode canonical = canonicalizeNode(tree);
            return canonicalMapper.writeValueAsString(canonical);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw new BusinessException(fieldName + " must be valid JSON: " + ex.getMessage(),
                    HttpStatus.UNPROCESSABLE_CONTENT, INVALID_JSON);
        }
    }

    private JsonNode canonicalizeNode(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            List<String> keys = new ArrayList<>();
            Iterator<String> fieldNames = node.fieldNames();
            while (fieldNames.hasNext()) {
                keys.add(fieldNames.next());
            }
            Collections.sort(keys);
            for (String key : keys) {
                sorted.set(key, canonicalizeNode(node.get(key)));
            }
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode arr = JsonNodeFactory.instance.arrayNode();
            for (JsonNode child : node) {
                arr.add(canonicalizeNode(child));
            }
            return arr;
        }
        if (node.isNumber() && node.isFloatingPointNumber()) {
            BigDecimal normalized = node.decimalValue().stripTrailingZeros();
            if (normalized.scale() < 0) {
                normalized = normalized.setScale(0, RoundingMode.UNNECESSARY);
            }
            return DecimalNode.valueOf(normalized);
        }
        return node;
    }

    String computeSnapshotDigest(
            String tenantId,
            String quoteId,
            String quoteLineId,
            String policyId,
            String policyVersion,
            String pricingMode,
            long scheduleRevision,
            String currencyCode,
            BigDecimal confirmedUnitPrice,
            BigDecimal confirmedExtendedAmount,
            String canonicalInputsJson,
            String canonicalOutputsJson,
            String canonicalExplanationsJson) {
        try {
            ArrayNode payload = JsonNodeFactory.instance.arrayNode();
            payload.add(tenantId);
            payload.add(quoteId);
            payload.add(quoteLineId);
            payload.add(policyId);
            payload.add(policyVersion);
            payload.add(pricingMode);
            payload.add(scheduleRevision);
            payload.add(currencyCode);
            payload.add(confirmedUnitPrice.setScale(4, RoundingMode.HALF_UP).toPlainString());
            payload.add(confirmedExtendedAmount.setScale(4, RoundingMode.HALF_UP).toPlainString());
            payload.add(canonicalInputsJson);
            payload.add(canonicalOutputsJson);
            payload.add(canonicalExplanationsJson);

            byte[] bytes = canonicalMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(bytes));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Failed to compute commercial decision snapshot digest", ex);
        }
    }

    private static CommercialDecisionSnapshotDto toDto(CommercialDecisionSnapshot s, boolean replay) {
        return new CommercialDecisionSnapshotDto(
                s.getId(),
                s.getTenantId(),
                s.getIdempotencyKey(),
                s.getQuoteId(),
                s.getQuoteLineId(),
                s.getPolicyId(),
                s.getPolicyVersion(),
                s.getPricingMode(),
                s.getScheduleRevision(),
                s.getCurrencyCode(),
                s.getConfirmedUnitPrice(),
                s.getConfirmedExtendedAmount(),
                s.getInputsJson(),
                s.getOutputsJson(),
                s.getExplanationsJson(),
                s.getSnapshotDigest(),
                s.getActorId(),
                s.getConfirmedAt(),
                s.getRetentionUntil(),
                replay
        );
    }

    private static String requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return tenantId.trim();
    }

    private static String requireActor(String actorId) {
        if (actorId == null || actorId.isBlank() || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actorId.trim())) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        return actorId.trim();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(field + " is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_ERROR);
        }
        return value.trim();
    }
}

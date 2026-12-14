package com.opencrm.quote.continuation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentApplyResult;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentLineMapping;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryEventType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryRecord;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.MappingStatus;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.PreviewLineMappingInput;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RevalidationRefreshResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * DRG-599 (Catalog A7.2) amendment SKU mapping dispute workflow &amp; whole-amendment
 * {@code MAPPING_CONTESTED} hold service.
 *
 * <p>Enforces strict role separation (Sales initiates disputes; Product Admin resolves disputes and
 * cannot self-resolve), whole-amendment 0-line hold whenever any line is contested (blocking both full
 * and partial application), mandatory full revalidation/reprice/approval refresh after resolution,
 * and append-only immutable dispute history.</p>
 */
@Service
public class AmendmentMappingDisputeService {

    public static final String MAPPING_CONTESTED = "MAPPING_CONTESTED";
    public static final String PRODUCT_ADMIN_REQUIRED = "PRODUCT_ADMIN_REQUIRED";
    public static final String SALES_ROLE_REQUIRED = "SALES_ROLE_REQUIRED";
    public static final String SELF_RESOLUTION_FORBIDDEN = "SELF_RESOLUTION_FORBIDDEN";
    public static final String REVALIDATION_REPRICE_APPROVAL_REFRESH_REQUIRED = "REVALIDATION_REPRICE_APPROVAL_REFRESH_REQUIRED";
    public static final String DISPUTE_NOT_CONTESTED = "DISPUTE_NOT_CONTESTED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private static final Set<String> SALES_ROLES = Set.of("CPQ.USER", "SALES", "SALESREP", "SALESVP", "DEALDESK");
    private static final Set<String> PRODUCT_ADMIN_ROLES = Set.of("PRODUCTADMIN", "PRODUCT_ADMIN", "ADMIN");

    private final ObjectProvider<ContinuationRelationshipRepository> repositoryProvider;
    private final Clock clock;

    private final Map<String, Map<Integer, AmendmentLineMapping>> memMappings = new ConcurrentHashMap<>();
    private final Map<String, List<DisputeHistoryRecord>> memHistory = new ConcurrentHashMap<>();
    private final Map<String, BigDecimal> memRepricedTotals = new ConcurrentHashMap<>();
    private final Map<String, List<Integer>> memAppliedLines = new ConcurrentHashMap<>();

    @Autowired
    public AmendmentMappingDisputeService(ObjectProvider<ContinuationRelationshipRepository> repositoryProvider) {
        this(repositoryProvider, Clock.systemUTC());
    }

    AmendmentMappingDisputeService(
            ObjectProvider<ContinuationRelationshipRepository> repositoryProvider,
            Clock clock) {
        this.repositoryProvider = repositoryProvider;
        this.clock = clock;
    }

    /**
     * Registers all previewed lines of an amendment (e.g. a 3-line amendment) in initial {@code MAPPED} state.
     */
    public List<AmendmentLineMapping> registerPreviewMappings(
            String tenantId,
            String amendmentId,
            List<PreviewLineMappingInput> lines) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String amdId = requireNonBlank(amendmentId, "AMENDMENT_ID_REQUIRED", "amendmentId is required");
        if (lines == null || lines.isEmpty()) {
            throw new BusinessException("At least one preview mapping line is required",
                    HttpStatus.BAD_REQUEST, "MAPPING_LINES_REQUIRED");
        }
        Instant now = clock.instant();
        List<AmendmentLineMapping> created = new ArrayList<>();
        for (PreviewLineMappingInput line : lines) {
            AmendmentLineMapping mapping = new AmendmentLineMapping(
                    UUID.randomUUID(),
                    tenant,
                    amdId,
                    line.lineNumber(),
                    requireNonBlank(line.sourceSku(), "SOURCE_SKU_REQUIRED", "sourceSku is required"),
                    requireNonBlank(line.proposedTargetSku(), "TARGET_SKU_REQUIRED", "proposedTargetSku is required"),
                    null,
                    requireNonBlank(line.mappingVersion(), "MAPPING_VERSION_REQUIRED", "mappingVersion is required"),
                    MappingStatus.MAPPED,
                    null, null, null, null,
                    true, true, true,
                    now);
            saveMapping(mapping);
            created.add(mapping);
        }
        return List.copyOf(created);
    }

    /**
     * A7.2: Sales disputes a single line's SKU mapping after preview, placing the ENTIRE amendment
     * under a {@code MAPPING_CONTESTED} hold and recording an immutable {@code DISPUTED} history event.
     */
    public AmendmentLineMapping disputeMapping(
            String tenantId,
            String amendmentId,
            int lineNumber,
            String actorId,
            String actorRole,
            String reason) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String amdId = requireNonBlank(amendmentId, "AMENDMENT_ID_REQUIRED", "amendmentId is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified actor is required");
        String role = requireNonBlank(actorRole, SALES_ROLE_REQUIRED, "Sales role is required");
        String disputeReason = requireNonBlank(reason, "DISPUTE_REASON_REQUIRED", "Dispute reason is required");

        if (!SALES_ROLES.contains(role.toUpperCase(Locale.ROOT))) {
            throw new BusinessException("Only Sales roles may initiate a SKU mapping dispute: " + role,
                    HttpStatus.FORBIDDEN, SALES_ROLE_REQUIRED);
        }

        List<AmendmentLineMapping> allLines = listMappings(tenant, amdId);
        AmendmentLineMapping target = allLines.stream()
                .filter(l -> l.lineNumber() == lineNumber)
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentLineMapping", amdId + "#" + lineNumber));

        Instant now = clock.instant();
        AmendmentLineMapping contested = new AmendmentLineMapping(
                target.id(), tenant, amdId, lineNumber,
                target.sourceSku(), target.proposedTargetSku(), target.resolvedTargetSku(),
                target.mappingVersion(), MappingStatus.CONTESTED,
                actor, disputeReason, null, null,
                false, false, false,
                now);
        saveMapping(contested);

        // Clear revalidation/reprice/approval flags across ALL lines of the amendment
        for (AmendmentLineMapping other : allLines) {
            if (other.lineNumber() != lineNumber) {
                saveMapping(new AmendmentLineMapping(
                        other.id(), other.tenantId(), other.amendmentId(), other.lineNumber(),
                        other.sourceSku(), other.proposedTargetSku(), other.resolvedTargetSku(),
                        other.mappingVersion(), other.status(), other.disputedBy(), other.disputeReason(),
                        other.resolvedBy(), other.resolutionReason(),
                        false, false, false, now));
            }
        }

        appendHistory(new DisputeHistoryRecord(
                UUID.randomUUID(), tenant, amdId, lineNumber,
                DisputeHistoryEventType.DISPUTED, actor, role,
                target.mappingVersion(), target.effectiveTargetSku(), target.effectiveTargetSku(),
                disputeReason, now));
        return contested;
    }

    /**
     * A7.2: Product Admin resolves a contested line with a new target SKU &amp; version.
     * Enforces strict role separation ({@code ProductAdmin}/{@code Admin} only, zero self-resolution),
     * appends an immutable {@code RESOLVED} audit entry, and requires full revalidation, repricing,
     * and approval refresh across the whole amendment before application can proceed.
     */
    public AmendmentLineMapping resolveDispute(
            String tenantId,
            String amendmentId,
            int lineNumber,
            String actorId,
            String actorRole,
            String newTargetSku,
            String newMappingVersion,
            String resolutionReason) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String amdId = requireNonBlank(amendmentId, "AMENDMENT_ID_REQUIRED", "amendmentId is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified actor is required");
        String role = requireNonBlank(actorRole, PRODUCT_ADMIN_REQUIRED, "Product Admin role is required");
        String resolvedSku = requireNonBlank(newTargetSku, "TARGET_SKU_REQUIRED", "newTargetSku is required");
        String resolvedVersion = requireNonBlank(newMappingVersion, "MAPPING_VERSION_REQUIRED", "newMappingVersion is required");
        String reason = requireNonBlank(resolutionReason, "RESOLUTION_REASON_REQUIRED", "resolutionReason is required");

        if (!PRODUCT_ADMIN_ROLES.contains(role.toUpperCase(Locale.ROOT))) {
            throw new BusinessException("Only Product Admin may resolve a contested SKU mapping (caller role: " + role + ")",
                    HttpStatus.FORBIDDEN, PRODUCT_ADMIN_REQUIRED);
        }

        List<AmendmentLineMapping> allLines = listMappings(tenant, amdId);
        AmendmentLineMapping target = allLines.stream()
                .filter(l -> l.lineNumber() == lineNumber)
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("AmendmentLineMapping", amdId + "#" + lineNumber));

        if (target.status() != MappingStatus.CONTESTED) {
            throw new BusinessException("Line " + lineNumber + " is not currently CONTESTED",
                    HttpStatus.CONFLICT, DISPUTE_NOT_CONTESTED);
        }
        if (target.disputedBy() != null && target.disputedBy().equalsIgnoreCase(actor)) {
            throw new BusinessException("Disputing actor cannot self-resolve their own SKU mapping dispute",
                    HttpStatus.FORBIDDEN, SELF_RESOLUTION_FORBIDDEN);
        }

        Instant now = clock.instant();
        String previousSku = target.effectiveTargetSku();
        AmendmentLineMapping resolved = new AmendmentLineMapping(
                target.id(), tenant, amdId, lineNumber,
                target.sourceSku(), target.proposedTargetSku(), resolvedSku,
                resolvedVersion, MappingStatus.RESOLVED,
                target.disputedBy(), target.disputeReason(),
                actor, reason,
                false, false, false,
                now);
        saveMapping(resolved);

        // Append immutable RESOLVED record (original DISPUTED record remains untouched forever)
        appendHistory(new DisputeHistoryRecord(
                UUID.randomUUID(), tenant, amdId, lineNumber,
                DisputeHistoryEventType.RESOLVED, actor, role,
                resolvedVersion, previousSku, resolvedSku,
                reason, now));
        return resolved;
    }

    /**
     * A7.2: Revalidates the entire amendment after Product Admin resolution, reprices the whole amendment,
     * and refreshes/invalidates affected approvals before application is permitted.
     */
    public RevalidationRefreshResult revalidateRepriceAndRefreshApprovals(
            String tenantId,
            String amendmentId,
            String actorId,
            BigDecimal repricedTotalNet,
            Consumer<List<AmendmentLineMapping>> wholeAmendmentValidator) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String amdId = requireNonBlank(amendmentId, "AMENDMENT_ID_REQUIRED", "amendmentId is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified actor is required");
        if (repricedTotalNet == null || repricedTotalNet.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("Repriced total net must be non-negative",
                    HttpStatus.BAD_REQUEST, "INVALID_REPRICED_TOTAL");
        }

        List<AmendmentLineMapping> allLines = listMappings(tenant, amdId);
        if (allLines.isEmpty()) {
            throw new ResourceNotFoundException("AmendmentMappingDisputes", amdId);
        }

        List<Integer> contested = allLines.stream()
                .filter(l -> l.status() == MappingStatus.CONTESTED)
                .map(AmendmentLineMapping::lineNumber)
                .toList();
        if (!contested.isEmpty()) {
            throw new BusinessException(
                    "Cannot revalidate/reprice while lines remain MAPPING_CONTESTED: " + contested,
                    HttpStatus.CONFLICT, MAPPING_CONTESTED);
        }

        if (wholeAmendmentValidator != null) {
            wholeAmendmentValidator.accept(allLines);
        }

        Instant now = clock.instant();
        BigDecimal scaledTotal = repricedTotalNet.setScale(2, RoundingMode.HALF_UP);
        for (AmendmentLineMapping line : allLines) {
            saveMapping(new AmendmentLineMapping(
                    line.id(), line.tenantId(), line.amendmentId(), line.lineNumber(),
                    line.sourceSku(), line.proposedTargetSku(), line.resolvedTargetSku(),
                    line.mappingVersion(), line.status(), line.disputedBy(), line.disputeReason(),
                    line.resolvedBy(), line.resolutionReason(),
                    true, true, true, now));
        }
        memRepricedTotals.put(key(tenant, amdId), scaledTotal);

        appendHistory(new DisputeHistoryRecord(
                UUID.randomUUID(), tenant, amdId, 0,
                DisputeHistoryEventType.REVALIDATED_AND_REPRICED, actor, "REVALIDATOR",
                allLines.get(0).mappingVersion(), null, null,
                "Whole amendment (" + allLines.size() + " lines) revalidated, repriced to "
                        + scaledTotal + ", and affected approvals refreshed",
                now));

        return new RevalidationRefreshResult(amdId, allLines.size(), true, true, true, scaledTotal, now);
    }

    /**
     * A7.2: Applies the amendment (full or partial request). Checks for ANY contested line across the
     * ENTIRE amendment BEFORE mutating a single line:
     * <ul>
     *   <li>If ANY line is {@code CONTESTED}: applies 0 lines and throws {@code 409 MAPPING_CONTESTED}.</li>
     *   <li>If ANY resolved line has not completed full revalidation/reprice/approval refresh: applies 0 lines
     *       and throws {@code 409 REVALIDATION_REPRICE_APPROVAL_REFRESH_REQUIRED}.</li>
     * </ul>
     */
    public AmendmentApplyResult applyAmendment(
            String tenantId,
            String amendmentId,
            List<Integer> requestedLineNumbers,
            String actorId) {
        String tenant = requireNonBlank(tenantId, TENANT_REQUIRED, "Verified tenant claim (tid) is required");
        String amdId = requireNonBlank(amendmentId, "AMENDMENT_ID_REQUIRED", "amendmentId is required");
        String actor = requireNonBlank(actorId, ACTOR_REQUIRED, "Verified actor is required");

        List<AmendmentLineMapping> allLines = listMappings(tenant, amdId);
        if (allLines.isEmpty()) {
            throw new ResourceNotFoundException("AmendmentMappingDisputes", amdId);
        }

        // Whole-amendment MAPPING_CONTESTED gate BEFORE touching ANY line (even for partial apply!)
        List<Integer> contestedLines = allLines.stream()
                .filter(l -> l.status() == MappingStatus.CONTESTED)
                .map(AmendmentLineMapping::lineNumber)
                .toList();
        if (!contestedLines.isEmpty()) {
            appendHistory(new DisputeHistoryRecord(
                    UUID.randomUUID(), tenant, amdId, contestedLines.get(0),
                    DisputeHistoryEventType.APPLICATION_BLOCKED, actor, "APPLIER",
                    allLines.get(0).mappingVersion(), null, null,
                    "Blocked application (0/" + allLines.size() + " lines applied); contested lines: " + contestedLines,
                    clock.instant()));
            throw new BusinessException(
                    "Whole amendment " + amdId + " is held under MAPPING_CONTESTED (0/" + allLines.size()
                            + " lines applied; contested lines: " + contestedLines + ")",
                    HttpStatus.CONFLICT, MAPPING_CONTESTED);
        }

        boolean needsRefresh = allLines.stream().anyMatch(l ->
                !l.revalidatedAfterResolution()
                        || !l.repricedAfterResolution()
                        || !l.approvalsRefreshedAfterResolution());
        if (needsRefresh) {
            throw new BusinessException(
                    "Whole amendment " + amdId + " must complete revalidation, repricing, and approval refresh after dispute resolution before application",
                    HttpStatus.CONFLICT, REVALIDATION_REPRICE_APPROVAL_REFRESH_REQUIRED);
        }

        List<Integer> linesToApply = (requestedLineNumbers == null || requestedLineNumbers.isEmpty())
                ? allLines.stream().map(AmendmentLineMapping::lineNumber).toList()
                : List.copyOf(requestedLineNumbers);

        memAppliedLines.put(key(tenant, amdId), linesToApply);
        BigDecimal totalNet = memRepricedTotals.get(key(tenant, amdId));

        appendHistory(new DisputeHistoryRecord(
                UUID.randomUUID(), tenant, amdId, 0,
                DisputeHistoryEventType.APPLIED, actor, "APPLIER",
                allLines.get(0).mappingVersion(), null, null,
                "Applied " + linesToApply.size() + "/" + allLines.size() + " lines cleanly",
                clock.instant()));

        return new AmendmentApplyResult(
                amdId, true, linesToApply.size(), allLines.size(),
                linesToApply, null, List.of(), totalNet, true);
    }

    public List<Integer> getAppliedLineNumbers(String tenantId, String amendmentId) {
        return memAppliedLines.getOrDefault(key(tenantId, amendmentId), List.of());
    }

    public List<AmendmentLineMapping> listMappings(String tenantId, String amendmentId) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            return repo.findMappings(tenantId, amendmentId);
        }
        Map<Integer, AmendmentLineMapping> byLine = memMappings.get(key(tenantId, amendmentId));
        if (byLine == null) {
            return List.of();
        }
        return byLine.values().stream()
                .sorted(Comparator.comparingInt(AmendmentLineMapping::lineNumber))
                .toList();
    }

    public List<DisputeHistoryRecord> getImmutableHistory(String tenantId, String amendmentId) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            return repo.findHistory(tenantId, amendmentId);
        }
        return List.copyOf(memHistory.getOrDefault(key(tenantId, amendmentId), List.of()));
    }

    private void saveMapping(AmendmentLineMapping mapping) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            repo.upsertMapping(mapping);
        } else {
            memMappings
                    .computeIfAbsent(key(mapping.tenantId(), mapping.amendmentId()), k -> new ConcurrentHashMap<>())
                    .put(mapping.lineNumber(), mapping);
        }
    }

    private void appendHistory(DisputeHistoryRecord record) {
        ContinuationRelationshipRepository repo = repo();
        if (repo != null) {
            repo.appendHistory(record);
        } else {
            memHistory
                    .computeIfAbsent(key(record.tenantId(), record.amendmentId()), k -> new ArrayList<>())
                    .add(record);
        }
    }

    private ContinuationRelationshipRepository repo() {
        return repositoryProvider == null ? null : repositoryProvider.getIfAvailable();
    }

    private static String key(String tenantId, String amendmentId) {
        return tenantId + "|" + amendmentId;
    }

    private static String requireNonBlank(String value, String code, String message) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(message, HttpStatus.FORBIDDEN, code);
        }
        return value.strip();
    }
}

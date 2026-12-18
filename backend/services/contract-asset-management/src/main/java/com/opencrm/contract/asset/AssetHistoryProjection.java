package com.opencrm.contract.asset;

import com.opencrm.common.event.dto.AssetAmendedEvent;
import com.opencrm.common.event.dto.AssetCreatedEvent;
import com.opencrm.common.event.dto.AssetSupersededEvent;
import com.opencrm.common.event.dto.AssetTerminatedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds asset history, the supersede chain, and an account's installed base from facts.
 * Created, amended, superseded, and terminated facts are the published asset events.
 * Nothing here publishes an event.
 */
@Service
@Transactional
public class AssetHistoryProjection {

    private final AssetHistoryStore store;
    /** Null only for fixture constructors that do not bind a repository. Production always injects one. */
    private final AssetRepository assets;

    @Autowired
    public AssetHistoryProjection(AssetHistoryStore store, AssetRepository assets) {
        this.store = store;
        this.assets = assets;
    }

    /** Fixture and apply-path tests. Reads are not tenant-joined until a repository is supplied. */
    public AssetHistoryProjection(AssetHistoryStore store) {
        this(store, null);
    }

    public void apply(AssetCreatedEvent event, String eventId) {
        if (event == null || eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("AssetCreated and its event id are required");
        }
        apply(new AssetHistoryFact(
                eventId,
                AssetHistoryKind.CREATED,
                event.assetId(),
                event.accountId(),
                event.effectiveStart(),
                event.effectiveEnd(),
                null,
                null,
                null,
                null,
                event.contractLineId(),
                event.subscriptionId(),
                event.productRef(),
                event.quantity()));
    }

    public void apply(AssetAmendedEvent event, String eventId) {
        if (event == null || eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("AssetAmended and its event id are required");
        }
        LocalDate effective = event.effectiveDate() != null ? event.effectiveDate() : event.effectiveStart();
        apply(new AssetHistoryFact(
                eventId,
                AssetHistoryKind.AMENDED,
                event.assetId(),
                event.accountId(),
                effective,
                event.effectiveEnd(),
                event.sourceAmendmentId(),
                event.sourceApplyUnit(),
                null,
                null,
                event.contractLineId(),
                event.subscriptionId(),
                event.productRef(),
                event.quantity()));
    }

    public void apply(AssetSupersededEvent event, String eventId) {
        if (event == null || eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("AssetSuperseded and its event id are required");
        }
        String predecessor = blank(event.predecessorAssetId()) ? event.assetId() : event.predecessorAssetId();
        apply(new AssetHistoryFact(
                eventId,
                AssetHistoryKind.SUPERSEDED,
                event.assetId(),
                event.accountId(),
                event.effectiveDate(),
                null,
                event.sourceAmendmentId(),
                event.sourceApplyUnit(),
                predecessor,
                event.successorAssetId(),
                null,
                null,
                null,
                null));
    }

    public void apply(AssetTerminatedEvent event, String eventId) {
        if (event == null || eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("AssetTerminated and its event id are required");
        }
        apply(new AssetHistoryFact(
                eventId,
                AssetHistoryKind.TERMINATED,
                event.assetId(),
                event.accountId(),
                event.effectiveDate(),
                null,
                event.sourceAmendmentId(),
                event.sourceApplyUnit(),
                null,
                null,
                event.contractLineId(),
                event.subscriptionId(),
                event.productRef(),
                null));
    }

    public void apply(AssetHistoryFact fact) {
        if (fact == null || blank(fact.eventId()) || blank(fact.assetId()) || blank(fact.accountId())
                || fact.kind() == null || fact.effectiveDate() == null) {
            throw new IllegalArgumentException("asset history fact is incomplete");
        }
        AssetHistoryEntry row = new AssetHistoryEntry();
        row.setEventId(fact.eventId());
        row.setAssetId(fact.assetId());
        row.setAccountId(fact.accountId());
        row.setEventType(fact.kind());
        row.setEffectiveDate(fact.effectiveDate());
        row.setEffectiveEnd(fact.effectiveEnd());
        row.setSourceAmendmentId(fact.sourceAmendmentId());
        row.setSourceApplyUnit(fact.sourceApplyUnit());
        row.setPredecessorAssetId(fact.predecessorAssetId());
        row.setSuccessorAssetId(fact.successorAssetId());
        row.setContractLineId(fact.contractLineId());
        row.setSubscriptionId(fact.subscriptionId());
        row.setProductRef(fact.productRef());
        row.setQuantity(fact.quantity());
        store.append(row);
    }

    /** Deletes projection rows so the same facts can be applied again. */
    public void dropProjection() {
        store.clear();
    }

    @Transactional(readOnly = true)
    public List<AssetHistoryEntryDto> history(String assetId) {
        InstalledBaseReadScope scope = InstalledBaseReadScope.current();
        if (!scope.open() || !visible(scope, assetId)) {
            throw new ResourceNotFoundException("Asset", assetId);
        }
        return store.findByAssetId(assetId).stream().map(this::toHistory).toList();
    }

    @Transactional(readOnly = true)
    public SupersedeChainDto chain(String assetId, String direction) {
        InstalledBaseReadScope scope = InstalledBaseReadScope.current();
        Set<String> visible = scope.open() ? visibleIds(scope.tenantId(), null) : Set.of();
        if (!scope.open() || blank(assetId) || (visible != null && !visible.contains(assetId))) {
            throw new ResourceNotFoundException("Asset", assetId);
        }
        String selected = directionOf(direction);
        Map<String, List<AssetHistoryEntry>> successorsOf = new HashMap<>();
        Map<String, List<AssetHistoryEntry>> predecessorsOf = new HashMap<>();
        for (AssetHistoryEntry link : supersededLinks(visible)) {
            if (blank(link.getSuccessorAssetId())) {
                continue;
            }
            String predecessor = predecessorOf(link);
            successorsOf.computeIfAbsent(predecessor, _ -> new ArrayList<>()).add(link);
            predecessorsOf.computeIfAbsent(link.getSuccessorAssetId(), _ -> new ArrayList<>()).add(link);
        }
        List<SupersedeHopDto> predecessors = List.of();
        List<SupersedeHopDto> successors = List.of();
        if ("predecessors".equals(selected) || "both".equals(selected)) {
            predecessors = walk(assetId, predecessorsOf, visible, false);
        }
        if ("successors".equals(selected) || "both".equals(selected)) {
            successors = walk(assetId, successorsOf, visible, true);
        }
        return SupersedeChainDto.builder()
                .assetId(assetId)
                .direction(selected)
                .predecessors(predecessors)
                .successors(successors)
                .build();
    }

    @Transactional(readOnly = true)
    public List<InstalledAssetDto> installedBase(String accountId, LocalDate asOf) {
        InstalledBaseReadScope scope = InstalledBaseReadScope.current();
        if (!scope.open() || blank(accountId) || asOf == null) {
            return List.of();
        }
        Map<String, List<AssetHistoryEntry>> byAsset = new LinkedHashMap<>();
        for (AssetHistoryEntry row : loadAccount(scope, accountId)) {
            byAsset.computeIfAbsent(row.getAssetId(), _ -> new ArrayList<>()).add(row);
        }
        List<InstalledAssetDto> installed = new ArrayList<>();
        for (List<AssetHistoryEntry> events : byAsset.values()) {
            events.sort(Comparator.comparing((AssetHistoryEntry entry) -> entry.getEffectiveDate())
                    .thenComparingLong(entry -> entry.getAppliedOrder()));
            InstalledAssetDto current = fold(events, asOf);
            if (current != null) {
                installed.add(current);
            }
        }
        installed.sort(Comparator.comparing((InstalledAssetDto asset) -> asset.getAssetId()));
        return installed;
    }

    /** History rows for one account that stay inside the caller tenant. Empty when the scope is closed. */
    List<AssetHistoryEntry> accountRows(String accountId) {
        InstalledBaseReadScope scope = InstalledBaseReadScope.current();
        if (!scope.open() || blank(accountId)) {
            return List.of();
        }
        return loadAccount(scope, accountId);
    }

    private boolean visible(InstalledBaseReadScope scope, String assetId) {
        if (blank(assetId)) {
            return false;
        }
        Set<String> ids = visibleIds(scope.tenantId(), null);
        return ids == null || ids.contains(assetId);
    }

    /** {@code null} means the fixture constructor is not enforcing a repository join. */
    private Set<String> visibleIds(UUID tenantId, String accountId) {
        if (assets == null || tenantId == null) {
            return assets == null ? null : Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (Asset asset : assets.findAll(InstalledBaseQueries.matching(tenantId, accountId, null, null, null))) {
            if (!blank(asset.getUuid())) {
                ids.add(asset.getUuid());
            }
        }
        return ids;
    }

    private List<AssetHistoryEntry> loadAccount(InstalledBaseReadScope scope, String accountId) {
        Set<String> visible = visibleIds(scope.tenantId(), accountId);
        if (visible == null) {
            return store.findByAccountId(accountId);
        }
        return store.findByAccountIdAndAssetIdIn(accountId, visible);
    }

    private List<AssetHistoryEntry> supersededLinks(Set<String> visible) {
        if (visible == null) {
            return store.findByEventType(AssetHistoryKind.SUPERSEDED);
        }
        return store.findByEventTypeAndAssetIdIn(AssetHistoryKind.SUPERSEDED, visible);
    }

    private List<SupersedeHopDto> walk(String start, Map<String, List<AssetHistoryEntry>> edges,
                                       Set<String> visible, boolean forward) {
        List<SupersedeHopDto> result = new ArrayList<>();
        if (blank(start)) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        seen.add(start);
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(start);
        Map<String, Integer> distance = new HashMap<>();
        distance.put(start, 0);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            List<AssetHistoryEntry> next = new ArrayList<>(edges.getOrDefault(current, List.of()));
            next.sort(Comparator.comparing((AssetHistoryEntry entry) -> entry.getEffectiveDate())
                    .thenComparingLong(entry -> entry.getAppliedOrder()));
            for (AssetHistoryEntry link : next) {
                String target = forward ? link.getSuccessorAssetId() : predecessorOf(link);
                if (blank(target) || (visible != null && !visible.contains(target)) || !seen.add(target)) {
                    continue;
                }
                int hop = distance.get(current) + 1;
                distance.put(target, hop);
                result.add(SupersedeHopDto.builder()
                        .assetId(target)
                        .effectiveDate(link.getEffectiveDate())
                        .distance(hop)
                        .build());
                queue.add(target);
            }
        }
        return result;
    }

    private InstalledAssetDto fold(List<AssetHistoryEntry> events, LocalDate asOf) {
        boolean installed = false;
        String assetId = null;
        String accountId = null;
        String contractLineId = null;
        Long subscriptionId = null;
        String productRef = null;
        BigDecimal quantity = null;
        LocalDate start = null;
        LocalDate end = null;
        AssetStatus status = null;
        for (AssetHistoryEntry row : events) {
            if (row.getEffectiveDate().isAfter(asOf)) {
                continue;
            }
            assetId = row.getAssetId();
            accountId = row.getAccountId();
            switch (row.getEventType()) {
                case CREATED -> {
                    installed = true;
                    start = row.getEffectiveDate();
                    end = row.getEffectiveEnd();
                    contractLineId = row.getContractLineId();
                    subscriptionId = row.getSubscriptionId();
                    productRef = row.getProductRef();
                    quantity = row.getQuantity();
                    status = AssetStatus.ACTIVE;
                }
                case AMENDED -> {
                    installed = true;
                    if (row.getQuantity() != null) {
                        quantity = row.getQuantity();
                    }
                    if (row.getProductRef() != null) {
                        productRef = row.getProductRef();
                    }
                    if (row.getEffectiveEnd() != null) {
                        end = row.getEffectiveEnd();
                    }
                    if (row.getContractLineId() != null) {
                        contractLineId = row.getContractLineId();
                    }
                    status = AssetStatus.AMENDED;
                }
                case SUPERSEDED, TERMINATED -> {
                    return null;
                }
            }
        }
        if (!installed) {
            return null;
        }
        return InstalledAssetDto.builder()
                .assetId(assetId)
                .accountId(accountId)
                .contractLineId(contractLineId)
                .subscriptionId(subscriptionId)
                .productRef(productRef)
                .quantity(quantity)
                .effectiveStart(start)
                .effectiveEnd(end)
                .status(status)
                .build();
    }

    private AssetHistoryEntryDto toHistory(AssetHistoryEntry row) {
        return AssetHistoryEntryDto.builder()
                .assetId(row.getAssetId())
                .accountId(row.getAccountId())
                .eventType(row.getEventType().name())
                .effectiveDate(row.getEffectiveDate())
                .effectiveEnd(row.getEffectiveEnd())
                .sourceAmendmentId(row.getSourceAmendmentId())
                .sourceApplyUnit(row.getSourceApplyUnit())
                .predecessorAssetId(row.getPredecessorAssetId())
                .successorAssetId(row.getSuccessorAssetId())
                .contractLineId(row.getContractLineId())
                .subscriptionId(row.getSubscriptionId())
                .productRef(row.getProductRef())
                .quantity(row.getQuantity())
                .build();
    }

    private static String directionOf(String direction) {
        if (direction == null || direction.isBlank() || "both".equalsIgnoreCase(direction)) {
            return "both";
        }
        if ("predecessors".equalsIgnoreCase(direction)) {
            return "predecessors";
        }
        if ("successors".equalsIgnoreCase(direction)) {
            return "successors";
        }
        throw new BusinessException("direction must be predecessors, successors, or both", "VALIDATION_REJECTED");
    }

    /** A superseded fact with no predecessor id names its own asset as the predecessor. */
    private static String predecessorOf(AssetHistoryEntry link) {
        return blank(link.getPredecessorAssetId()) ? link.getAssetId() : link.getPredecessorAssetId();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

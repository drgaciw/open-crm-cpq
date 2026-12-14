package com.opencrm.product.bundlesnapshot;

import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleNodeSpec;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleWritePath;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FreezeBundleSnapshotRequest;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FrozenBundleSnapshotDto;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.HistoricalResolutionRequest;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.HistoricalResolutionResult;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-420 (A3.1..A3.3): Frozen multi-level bundle snapshots, atomic graph bounds across all write paths & missing-structure repair case")
class FrozenBundleSnapshotTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-12T16:00:00Z");

    private FrozenBundleSnapshotRepository snapshotRepo;
    private BundleStructureRepairCaseRepository repairRepo;
    private FrozenBundleSnapshotService service;
    private Map<String, FrozenBundleSnapshot> store;

    @BeforeEach
    void setUp() {
        snapshotRepo = mock(FrozenBundleSnapshotRepository.class);
        repairRepo = mock(BundleStructureRepairCaseRepository.class);
        store = new LinkedHashMap<>();
        when(snapshotRepo.save(any(FrozenBundleSnapshot.class))).thenAnswer(inv -> {
            FrozenBundleSnapshot s = inv.getArgument(0);
            store.put(s.getTenantId() + "|" + s.getReleaseVersion() + "|" + s.getRootProductId(), s);
            return s;
        });
        when(snapshotRepo.findByTenantIdAndReleaseVersionAndRootProductIdAndDeletedFalse(any(), any(), any()))
                .thenAnswer(inv -> Optional.ofNullable(
                        store.get(inv.getArgument(0) + "|" + inv.getArgument(1) + "|" + inv.getArgument(2))));
        when(repairRepo.save(any(BundleStructureRepairCase.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new FrozenBundleSnapshotService(snapshotRepo, repairRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("A3.1: Freeze v7 (2 B * 3 C = 6 C) and activate v8 (2 B * 4 C = 8 C) -> resolving v7 yields 6 C and v8 yields 8 C")
    void a3_1_v7Remains6CAfterV8With8CIsActivated() {
        BundleNodeSpec v7Root = bundle(100L, "BUNDLE-A", "v7", 1, List.of(
                bundle(200L, "BUNDLE-B", "v7-b", 2, List.of(
                        leaf(300L, "COMP-C", "v7-c", 3)))));
        FrozenBundleSnapshotDto snapV7 = service.freezeSnapshot(
                BundleWritePath.COMPOSE, new FreezeBundleSnapshotRequest("v7", 10L, v7Root));
        assertThat(snapV7.effectiveQuantitiesBySku().get("COMP-C")).isEqualTo(6);
        assertThat(snapV7.maxDepth()).isEqualTo(3);

        // Change B to 4 C and activate v8
        BundleNodeSpec v8Root = bundle(100L, "BUNDLE-A", "v8", 1, List.of(
                bundle(200L, "BUNDLE-B", "v8-b", 2, List.of(
                        leaf(300L, "COMP-C", "v8-c", 4)))));
        FrozenBundleSnapshotDto snapV8 = service.freezeSnapshot(
                BundleWritePath.COMPOSE, new FreezeBundleSnapshotRequest("v8", 10L, v8Root));
        assertThat(snapV8.effectiveQuantitiesBySku().get("COMP-C")).isEqualTo(8);

        // Resolving v7 MUST STILL yield 6 C; resolving v8 yields 8 C
        FrozenBundleSnapshotDto resolvedV7 = service.resolveFrozenRelease("v7", 100L);
        FrozenBundleSnapshotDto resolvedV8 = service.resolveFrozenRelease("v8", 100L);
        assertThat(resolvedV7.effectiveQuantitiesBySku().get("COMP-C")).isEqualTo(6);
        assertThat(resolvedV8.effectiveQuantitiesBySku().get("COMP-C")).isEqualTo(8);
        assertThat(resolvedV7.structureDigest()).isNotEqualTo(resolvedV8.structureDigest());
    }

    @Test
    @DisplayName("A3.2: Cycle, depth-4, and 1,001-node tree rejected atomically with exact offending path across CREATE/ADD_ITEM/IMPORT/COMPOSE; valid 3-level 1,000-node tree succeeds")
    void a3_2_cycleDepth4And1001NodesRejectedAtomicallyOnEveryWritePathWhile1000NodesSucceeds() {
        // 1. Cycle: ROOT-A -> B -> ROOT-A
        BundleNodeSpec cyclic = bundle(1L, "ROOT-A", "v1", 1, List.of(
                bundle(2L, "SUB-B", "v1", 1, List.of(
                        leaf(1L, "ROOT-A", "v1", 1)))));

        // 2. Depth-4: L1 -> L2 -> L3 -> L4
        BundleNodeSpec depth4 = bundle(10L, "L1", "v1", 1, List.of(
                bundle(20L, "L2", "v1", 1, List.of(
                        bundle(30L, "L3", "v1", 1, List.of(
                                leaf(40L, "L4", "v1", 1)))))));

        // 3. 1,001 component nodes (10 level-2 bundles + 991 level-3 leaves = 1,001 component nodes)
        BundleNodeSpec tooLarge = buildBalanced3LevelTree(10, 991);

        for (BundleWritePath path : BundleWritePath.values()) {
            assertThatThrownBy(() -> service.freezeSnapshot(path, new FreezeBundleSnapshotRequest("v-cyc", 1L, cyclic)))
                    .isInstanceOfSatisfying(BundleGraphViolationException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("BUNDLE_CYCLE");
                        assertThat(ex.getWritePath()).isEqualTo(path);
                        assertThat(ex.getOffendingPath()).containsExactly("ROOT-A", "SUB-B", "ROOT-A");
                    });

            assertThatThrownBy(() -> service.freezeSnapshot(path, new FreezeBundleSnapshotRequest("v-d4", 2L, depth4)))
                    .isInstanceOfSatisfying(BundleGraphViolationException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("BUNDLE_DEPTH_EXCEEDED");
                        assertThat(ex.getWritePath()).isEqualTo(path);
                        assertThat(ex.getOffendingPath()).containsExactly("L1", "L2", "L3", "L4");
                    });

            assertThatThrownBy(() -> service.freezeSnapshot(path, new FreezeBundleSnapshotRequest("v-1001", 3L, tooLarge)))
                    .isInstanceOfSatisfying(BundleGraphViolationException.class, ex -> {
                        assertThat(ex.getErrorCode()).isEqualTo("BUNDLE_TOO_LARGE");
                        assertThat(ex.getWritePath()).isEqualTo(path);
                        assertThat(ex.getObservedNodeCount()).isEqualTo(1001);
                        assertThat(ex.getOffendingPath()).hasSize(3);
                    });
        }
        // Atomic: ZERO partial writes occurred on any invalid attempt
        verify(snapshotRepo, never()).save(any());

        // 4. Valid 3-level tree at exact 1,000-node boundary (10 level-2 bundles + 990 level-3 leaves = 1,000 component nodes)
        BundleNodeSpec exact1000 = buildBalanced3LevelTree(10, 990);
        FrozenBundleSnapshotDto saved1000 = service.freezeSnapshot(
                BundleWritePath.IMPORT, new FreezeBundleSnapshotRequest("v-1000", 4L, exact1000));
        assertThat(saved1000.maxDepth()).isEqualTo(3);
        assertThat(saved1000.totalNodeCount()).isEqualTo(1000);
        verify(snapshotRepo, times(1)).save(any());
    }

    @Test
    @DisplayName("A3.3: Missing historical structure revision surfaces explicit MISSING_HISTORICAL_STRUCTURE repair case, blocks draft expansion, and preserves accepted order evidence")
    void a3_3_missingHistoricalStructureCreatesRepairCaseAndPreservesAcceptedOrderEvidence() {
        Map<String, String> orderEvidence = Map.of(
                "orderId", "ORD-2026-0091",
                "acceptedAt", "2026-11-15T10:00:00Z",
                "configurationHash", "sha256:accepted-v5");

        HistoricalResolutionResult result = service.resolveHistoricalOrRecordRepair(new HistoricalResolutionRequest(
                "v5-legacy", 555L, "COMP-LEGACY-C", "rev-5.0", "ORD-2026-0091", orderEvidence));

        assertThat(result.repairRequired()).isTrue();
        assertThat(result.snapshot()).isNull();
        assertThat(result.repairCase()).isNotNull();
        assertThat(result.repairCase().errorCode()).isEqualTo(FrozenBundleSnapshotService.ERR_MISSING_HISTORICAL_STRUCTURE);
        assertThat(result.repairCase().missingComponentSku()).isEqualTo("COMP-LEGACY-C");
        assertThat(result.repairCase().missingRevision()).isEqualTo("rev-5.0");
        assertThat(result.repairCase().draftExpansionBlocked()).isTrue();
        assertThat(result.repairCase().orderEvidencePreserved()).isTrue();
        assertThat(result.preservedOrderEvidence()).containsAllEntriesOf(orderEvidence);
        verify(repairRepo, times(1)).save(any(BundleStructureRepairCase.class));
    }

    private static BundleNodeSpec buildBalanced3LevelTree(int level2Count, int totalLevel3Leaves) {
        List<BundleNodeSpec> level2Nodes = new ArrayList<>();
        int remainingLeaves = totalLevel3Leaves;
        long nextId = 1000L;
        for (int i = 0; i < level2Count; i++) {
            int subGroupsLeft = level2Count - i;
            int leavesHere = (remainingLeaves + subGroupsLeft - 1) / subGroupsLeft;
            remainingLeaves -= leavesHere;
            List<BundleNodeSpec> leaves = new ArrayList<>(leavesHere);
            for (int j = 0; j < leavesHere; j++) {
                long leafId = nextId++;
                leaves.add(leaf(leafId, "LEAF-" + i + "-" + j, "v1", 1));
            }
            level2Nodes.add(bundle(100L + i, "SUB-" + i, "v1", 1, leaves));
        }
        return bundle(1L, "ROOT-1000", "v1", 1, level2Nodes);
    }

    private static BundleNodeSpec bundle(Long id, String sku, String version, int qty, List<BundleNodeSpec> children) {
        return new BundleNodeSpec(id, sku, version, qty, true, 1, 100, qty, children);
    }

    private static BundleNodeSpec leaf(Long id, String sku, String version, int qty) {
        return new BundleNodeSpec(id, sku, version, qty, true, 1, 100, qty, List.of());
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}

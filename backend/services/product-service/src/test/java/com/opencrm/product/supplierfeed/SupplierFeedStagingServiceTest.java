package com.opencrm.product.supplierfeed;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.ExistingCatalogState;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FieldOwnership;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedApplyResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedOperation;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedPreviewResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.SupplierFeedRequest;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.SupplierFeedRow;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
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
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("DRG-1066 (N4.1..N4.2): 1,000-row supplier feed staging, atomic draft apply, idempotent retry, local field ownership & stale revision")
class SupplierFeedStagingServiceTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

    private SupplierFeedBatchRepository batchRepo;
    private SupplierFeedStagedDraftItemRepository itemRepo;
    private SupplierFeedStagingService service;

    private final AtomicLong seq = new AtomicLong(1);
    private Map<String, SupplierFeedBatch> batchesByKey;
    private List<SupplierFeedStagedDraftItem> savedItems;

    @BeforeEach
    void setUp() {
        batchRepo = mock(SupplierFeedBatchRepository.class);
        itemRepo = mock(SupplierFeedStagedDraftItemRepository.class);
        batchesByKey = new LinkedHashMap<>();
        savedItems = new ArrayList<>();

        when(batchRepo.save(any(SupplierFeedBatch.class))).thenAnswer(inv -> {
            SupplierFeedBatch b = inv.getArgument(0);
            if (b.getId() == null) b.setId(seq.incrementAndGet());
            batchesByKey.put(b.getTenantId() + "|" + b.getSource() + "|" + b.getIdempotencyKey(), b);
            return b;
        });
        when(batchRepo.findByTenantIdAndSourceAndIdempotencyKeyAndDeletedFalse(any(), any(), any())).thenAnswer(inv ->
                Optional.ofNullable(batchesByKey.get(inv.getArgument(0) + "|" + inv.getArgument(1) + "|" + inv.getArgument(2))));
        when(itemRepo.saveAll(anyList())).thenAnswer(inv -> {
            List<SupplierFeedStagedDraftItem> items = inv.getArgument(0);
            savedItems.addAll(items);
            return items;
        });

        service = new SupplierFeedStagingService(batchRepo, itemRepo, Clock.fixed(NOW, ZoneOffset.UTC));
        signIn("admin-1", TENANT_A, "Admin");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("N4.1: 1,000-row preview reports 997 valid + 3 specific row/field errors with zero live writes; corrected batch applies atomically to 1 draft; retry is idempotent with zero duplicates")
    void n4_1_thousandRowPreviewReportsThreeErrorsThenAtomicDraftApplyAndIdempotentRetry() {
        List<SupplierFeedRow> rows = new ArrayList<>(1000);
        for (int i = 1; i <= 1000; i++) {
            String sku = String.format("SUP-SKU-%04d", i);
            String unit = "seat";
            String comp = "COMP-STD";
            if (i == 150) {
                sku = "AMBIGUOUS-SKU";
            } else if (i == 500) {
                unit = "BOGUS_UNIT";
            } else if (i == 900) {
                comp = "COMP-MISSING";
            }
            rows.add(new SupplierFeedRow(
                    i, sku, FeedOperation.INSERT, "Supplier Desc " + i, unit, comp, "rev-0", Map.of()));
        }

        ExistingCatalogState catalogState = new ExistingCatalogState(
                Map.of(),
                Set.of("AMBIGUOUS-SKU"),
                Set.of("COMP-STD"),
                Map.of());

        // 1. Preview 1,000-row batch -> 997 valid, 3 exact errors, ZERO live writes & ZERO auto merges
        SupplierFeedRequest badBatch = new SupplierFeedRequest(
                TENANT_A, "INGRAM_FEED", "EXT-2026-12", "r1", "idem-1000-preview", rows);
        FeedPreviewResultDto preview = service.previewFeed(badBatch, catalogState);

        assertThat(preview.totalRows()).isEqualTo(1000);
        assertThat(preview.validRows()).isEqualTo(997);
        assertThat(preview.errorCount()).isEqualTo(3);
        assertThat(preview.liveCatalogWrites()).isZero();
        assertThat(preview.autoMergedCount()).isZero();
        assertThat(preview.errors())
                .anyMatch(e -> e.rowNumber() == 150 && "sku".equals(e.fieldName()) && "AMBIGUOUS_SKU".equals(e.errorCode()))
                .anyMatch(e -> e.rowNumber() == 500 && "unit".equals(e.fieldName()) && "INVALID_UNIT".equals(e.errorCode()))
                .anyMatch(e -> e.rowNumber() == 900 && "componentSku".equals(e.fieldName()) && "MISSING_COMPONENT".equals(e.errorCode()));

        // 2. Correct the 3 rows and apply atomically to ONE draft containing all 1,000 changes
        List<SupplierFeedRow> fixedRows = new ArrayList<>(rows);
        fixedRows.set(149, new SupplierFeedRow(150, "SUP-SKU-0150", FeedOperation.INSERT, "Desc 150", "seat", "COMP-STD", "rev-0", Map.of()));
        fixedRows.set(499, new SupplierFeedRow(500, "SUP-SKU-0500", FeedOperation.INSERT, "Desc 500", "pack", "COMP-STD", "rev-0", Map.of()));
        fixedRows.set(899, new SupplierFeedRow(900, "SUP-SKU-0900", FeedOperation.INSERT, "Desc 900", "seat", "COMP-STD", "rev-0", Map.of()));

        SupplierFeedRequest goodBatch = new SupplierFeedRequest(
                TENANT_A, "INGRAM_FEED", "EXT-2026-12", "r2", "idem-1000-apply", fixedRows);
        FeedApplyResultDto applied = service.applyToDraft(goodBatch, catalogState);
        assertThat(applied.idempotentReplay()).isFalse();
        assertThat(applied.appliedChangeCount()).isEqualTo(1000);
        assertThat(applied.draftId()).isNotBlank();
        assertThat(applied.liveCatalogWrites()).isZero();
        assertThat(savedItems).hasSize(1000);

        // 3. Retry exact same batch (same idempotencyKey) -> zero duplicate rows or duplicate events!
        FeedApplyResultDto replayed = service.applyToDraft(goodBatch, catalogState);
        assertThat(replayed.idempotentReplay()).isTrue();
        assertThat(replayed.draftId()).isEqualTo(applied.draftId());
        assertThat(replayed.appliedChangeCount()).isEqualTo(1000);
        assertThat(savedItems).hasSize(1000);
        verify(itemRepo, times(1)).saveAll(anyList());
    }

    @Test
    @DisplayName("N4.2: Preserves LOCALLY_OWNED description with conflict flag, rejects stale baseRevision with 409 STALE_BASE_REVISION, and preserves omitted active SKUs")
    void n4_2_localFieldOwnershipStaleRevisionAndOmittedActiveSkuPreservation() {
        ExistingCatalogState state = new ExistingCatalogState(
                Map.of(
                        "SKU-A", new SupplierFeedDtos.ExistingProductRecord("SKU-A", "Local Curated Desc", "rev-2", true),
                        "SKU-OMITTED", new SupplierFeedDtos.ExistingProductRecord("SKU-OMITTED", "Active Omitted", "rev-1", true)),
                Set.of(),
                Set.of("COMP-STD"),
                Map.of("description", FieldOwnership.LOCALLY_OWNED));

        // 1. Preview with LOCALLY_OWNED description override attempt + omitted active SKU-OMITTED
        SupplierFeedRow updateRow = new SupplierFeedRow(
                1, "SKU-A", FeedOperation.REVISE, "Supplier Overwrite Attempt", "seat", "COMP-STD", "rev-2", Map.of());
        FeedPreviewResultDto preview = service.previewFeed(
                new SupplierFeedRequest(TENANT_A, "SUPPLIER_X", "EXT-1", "r1", "idem-own-1", List.of(updateRow)),
                state);

        assertThat(preview.ownershipConflicts()).hasSize(1);
        assertThat(preview.ownershipConflicts().getFirst().sku()).isEqualTo("SKU-A");
        assertThat(preview.ownershipConflicts().getFirst().fieldName()).isEqualTo("description");
        assertThat(preview.ownershipConflicts().getFirst().preservedLocalValue()).isEqualTo("Local Curated Desc");
        assertThat(preview.preservedOmittedActiveSkus()).containsExactly("SKU-OMITTED");

        // 2. Admin edits SKU-A between preview (rev-1) and apply (current rev-2) -> 409 STALE_BASE_REVISION
        SupplierFeedRow staleRow = new SupplierFeedRow(
                1, "SKU-A", FeedOperation.REVISE, "Supplier Attempt", "seat", "COMP-STD", "rev-1", Map.of());
        assertThatThrownBy(() -> service.applyToDraft(
                new SupplierFeedRequest(TENANT_A, "SUPPLIER_X", "EXT-2", "r2", "idem-stale-1", List.of(staleRow)),
                state))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(SupplierFeedStagingService.ERR_STALE_BASE_REVISION);
                    assertThat(ex.getMessage()).contains("SKU-A").contains("rev-1").contains("rev-2");
                });
    }

    private static void signIn(String oid, String tenantId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok-" + oid).header("alg", "none").subject(oid)
                .claim("oid", oid).claim("tid", tenantId).issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).build();
        List<SimpleGrantedAuthority> auths = java.util.Arrays.stream(roles)
                .map(EntraRoleAuthorities::authorityFor).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, oid));
    }
}

package com.opencrm.product.modelversion;

import com.opencrm.product.catalog.CatalogVersion;
import com.opencrm.product.catalog.CatalogVersionFrozen;
import com.opencrm.product.catalog.CatalogVersionProduct;
import com.opencrm.product.catalog.CatalogVersionProductRepository;
import com.opencrm.product.catalog.CatalogVersionRepository;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-314 catalog wiring (P9): a published catalog version is recorded as a CATALOG ModelVersion in the same
 * transaction, with an owner-supplied content hash over the frozen products and a change set against the
 * previous catalog version.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Catalog -> ModelVersion wiring (DRG-314)")
class CatalogModelVersionRecorderTest {

    @Mock
    private ModelVersionService modelVersions;
    @Mock
    private CatalogVersionRepository catalogVersions;
    @Mock
    private CatalogVersionProductRepository catalogProducts;

    @InjectMocks
    private CatalogModelVersionRecorder recorder;

    private static CatalogVersion version(long id, int number, String tenant) {
        CatalogVersion v = CatalogVersion.builder().versionNumber(number).tenantId(tenant)
                .productCount(0).build();
        v.setId(id);
        v.setUuid("catalog-" + number);
        return v;
    }

    private static CatalogVersionProduct entry(long productId, String sku, String price) {
        return CatalogVersionProduct.builder().catalogVersionId(1L).productId(productId)
                .productUuid("p-" + productId).sku(sku).name("Name " + sku)
                .productType(ProductType.CUSTOM).category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE).listPrice(new BigDecimal(price)).currency("USD").build();
    }

    private RecordModelVersionCommand recordedCommand(String tenant) {
        ArgumentCaptor<RecordModelVersionCommand> captor = ArgumentCaptor.forClass(RecordModelVersionCommand.class);
        verify(modelVersions).record(eq(tenant), captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("the first catalog version has tag v1, every product ADDED and the catalog version id as owner ref")
    void firstVersion() {
        CatalogVersion saved = version(1L, 1, "tenant-a");
        when(catalogVersions.findByTenantAndNumber("tenant-a", 0)).thenReturn(Optional.empty());

        recorder.record(saved, List.of(entry(10, "SKU-1", "42.00")));

        RecordModelVersionCommand command = recordedCommand("tenant-a");
        assertThat(command.artefactType()).isEqualTo(ArtefactType.CATALOG);
        assertThat(command.artefactKey()).isEqualTo("catalog");
        assertThat(command.ownerVersionRef()).isEqualTo("catalog-1");
        assertThat(command.versionTag()).isEqualTo("v1");
        assertThat(command.contentHash()).matches("^sha256:[0-9a-f]{64}$");
        assertThat(command.changeSet()).containsExactly(new ChangeItem("SKU-1", ChangeKind.ADDED));
    }

    @Test
    @DisplayName("a later version's change set is ADDED / CHANGED / REMOVED per SKU against the previous version")
    void changeSetAgainstPreviousVersion() {
        CatalogVersion saved = version(2L, 2, null);
        CatalogVersion previous = version(1L, 1, null);
        when(catalogVersions.findByTenantAndNumber(null, 1)).thenReturn(Optional.of(previous));
        when(catalogProducts.findByCatalogVersionIdOrderBySkuAsc(1L)).thenReturn(List.of(
                entry(10, "SKU-KEEP", "10.00"), entry(11, "SKU-PRICE", "20.00"), entry(12, "SKU-GONE", "30.00")));

        recorder.record(saved, List.of(
                entry(10, "SKU-KEEP", "10.00"), entry(11, "SKU-PRICE", "21.00"), entry(13, "SKU-NEW", "5.00")));

        RecordModelVersionCommand command = recordedCommand(null);
        assertThat(command.versionTag()).isEqualTo("v2");
        assertThat(command.changeSet()).containsExactlyInAnyOrder(
                new ChangeItem("SKU-NEW", ChangeKind.ADDED),
                new ChangeItem("SKU-PRICE", ChangeKind.CHANGED),
                new ChangeItem("SKU-GONE", ChangeKind.REMOVED));
    }

    @Test
    @DisplayName("b3: a ModelVersion recording failure propagates out of the listener (so the publish rolls back)")
    void recordingFailureIsNotSwallowed() {
        when(catalogVersions.findByTenantAndNumber("tenant-a", 0)).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new com.opencrm.common.exception.BusinessException("tag in use",
                org.springframework.http.HttpStatus.CONFLICT, "VERSION_TAG_IN_USE"))
                .when(modelVersions).record(eq("tenant-a"), any(RecordModelVersionCommand.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> recorder.onCatalogVersionFrozen(
                new CatalogVersionFrozen(version(1L, 1, "tenant-a"), List.of(entry(10, "SKU-1", "42.00")))))
                .isInstanceOf(com.opencrm.common.exception.BusinessException.class);
    }

    @Test
    @DisplayName("the content hash covers content only: same products give the same hash, whatever the ids or order")
    void hashIsContentOnlyAndOrderIndependent() {
        when(catalogVersions.findByTenantAndNumber(any(), any(Integer.class))).thenReturn(Optional.empty());
        recorder.record(version(1L, 1, null), List.of(entry(10, "A", "1.50"), entry(11, "B", "2.00")));
        recorder.record(version(2L, 2, null), List.of(entry(99, "B", "2.0"), entry(98, "A", "1.5")));
        recorder.record(version(3L, 3, null), List.of(entry(10, "A", "1.51"), entry(11, "B", "2.00")));

        ArgumentCaptor<RecordModelVersionCommand> captor = ArgumentCaptor.forClass(RecordModelVersionCommand.class);
        verify(modelVersions, org.mockito.Mockito.times(3)).record(eq((String) null), captor.capture());
        List<RecordModelVersionCommand> commands = captor.getAllValues();
        assertThat(commands.get(0).contentHash()).isEqualTo(commands.get(1).contentHash());
        assertThat(commands.get(0).contentHash()).isNotEqualTo(commands.get(2).contentHash());
    }

    @Test
    @DisplayName("the CatalogVersionFrozen event published by PublishCatalog is what triggers the recording")
    void frozenEventTriggersRecording() {
        when(catalogVersions.findByTenantAndNumber(any(), any(Integer.class))).thenReturn(Optional.empty());

        recorder.onCatalogVersionFrozen(new CatalogVersionFrozen(version(1L, 1, null), List.of(entry(10, "S", "1"))));

        assertThat(recordedCommand(null).versionTag()).isEqualTo("v1");
    }

    @Test
    @DisplayName("an empty catalog is recorded too, with a hash")
    void emptyCatalog() {
        when(catalogVersions.findByTenantAndNumber(any(), any(Integer.class))).thenReturn(Optional.empty());

        recorder.record(version(1L, 1, null), List.of());

        assertThat(recordedCommand(null).contentHash()).matches("^sha256:[0-9a-f]{64}$");
        verify(catalogProducts, never()).findByCatalogVersionIdOrderBySkuAsc(any());
    }
}

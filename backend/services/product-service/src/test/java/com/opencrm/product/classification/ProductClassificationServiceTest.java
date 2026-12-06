package com.opencrm.product.classification;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ProductClassifiedEvent;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-493 / BC-15-01: ClassifyProduct stores one ClassificationRecord per product and emits ProductClassified;
 * GetClassification reads it back.
 *
 * <p>No security context is set up here, so the caller's tenant resolves to null: the same unresolved-tenant
 * bucket as service tokens and dev mode. The product fixtures carry a null tenant unless a test says otherwise.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Product classification (DRG-493)")
class ProductClassificationServiceTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductClassificationRepository classificationRepository;

    @Mock
    private OutboxEventPublisher outboxEventPublisher;

    @InjectMocks
    private ProductClassificationService service;

    @BeforeEach
    void setUp() {
        lenient().when(classificationRepository.save(any(ProductClassification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("ClassifyProduct stores the record and emits ProductClassified in the same call")
    void classifyStoresRecordAndEmitsEvent() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, null)));
        when(classificationRepository.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.empty());

        ProductClassificationDto dto = service.classify(7L, request("5D002", "8523490000", "US"));

        assertThat(dto.productId()).isEqualTo(7L);
        assertThat(dto.eccn()).isEqualTo("5D002");
        assertThat(dto.hsCode()).isEqualTo("8523490000");
        assertThat(dto.countryOfOrigin()).isEqualTo("US");
        assertThat(dto.classifiedAt()).isNotNull();

        ArgumentCaptor<ProductClassification> saved = ArgumentCaptor.forClass(ProductClassification.class);
        verify(classificationRepository).save(saved.capture());
        assertThat(saved.getValue().getProductId()).isEqualTo(7L);
        assertThat(saved.getValue().getTenantId()).isNull();

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxEventPublisher).publish(
                eq("Product"), eq("7"), eq(EventContractRegistry.PRODUCT_CLASSIFIED_V1), payload.capture());
        ProductClassifiedEvent event = (ProductClassifiedEvent) payload.getValue();
        assertThat(event.getProductId()).isEqualTo("7");
        assertThat(event.getSku()).isEqualTo("SKU-7");
        assertThat(event.getEccn()).isEqualTo("5D002");
        assertThat(event.getHsCode()).isEqualTo("8523490000");
        assertThat(event.getCountryOfOrigin()).isEqualTo("US");
        assertThat(event.getClassifiedAt()).isEqualTo(dto.classifiedAt());
    }

    @Test
    @DisplayName("Reclassifying replaces the current record instead of adding a second one")
    void reclassifyUpdatesExistingRecord() {
        ProductClassification existing = ProductClassification.builder()
                .productId(7L).eccn("EAR99").hsCode("852349").countryOfOrigin("DE").build();
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, null)));
        when(classificationRepository.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(existing));

        service.classify(7L, request("5D992.c", "85234900", "IE"));

        ArgumentCaptor<ProductClassification> saved = ArgumentCaptor.forClass(ProductClassification.class);
        verify(classificationRepository).save(saved.capture());
        assertThat(saved.getValue()).isSameAs(existing);
        assertThat(existing.getEccn()).isEqualTo("5D992.c");
        assertThat(existing.getHsCode()).isEqualTo("85234900");
        assertThat(existing.getCountryOfOrigin()).isEqualTo("IE");
        verify(outboxEventPublisher).publish(eq("Product"), eq("7"),
                eq(EventContractRegistry.PRODUCT_CLASSIFIED_V1), any(ProductClassifiedEvent.class));
    }

    @Test
    @DisplayName("C17: classifying another tenant's product is 404, writes nothing and emits nothing")
    void classifyOtherTenantsProductIsNotFound() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, "tenant-a")));

        assertThatThrownBy(() -> service.classify(7L, request("EAR99", "852349", "US")))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(classificationRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    @DisplayName("C17: reading another tenant's classification is 404")
    void getOtherTenantsClassificationIsNotFound() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, "tenant-a")));

        assertThatThrownBy(() -> service.get(7L)).isInstanceOf(ResourceNotFoundException.class);

        verify(classificationRepository, never()).findByProductIdAndDeletedFalse(any());
    }

    @Test
    @DisplayName("GetClassification returns the stored record")
    void getReturnsStoredRecord() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, null)));
        when(classificationRepository.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(
                ProductClassification.builder().productId(7L).eccn("EAR99").hsCode("852349")
                        .countryOfOrigin("US").build()));

        ProductClassificationDto dto = service.get(7L);

        assertThat(dto.eccn()).isEqualTo("EAR99");
        assertThat(dto.hsCode()).isEqualTo("852349");
        assertThat(dto.countryOfOrigin()).isEqualTo("US");
    }

    @Test
    @DisplayName("GetClassification of an unclassified product is 404")
    void getUnclassifiedIsNotFound() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(product(7L, null)));
        when(classificationRepository.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(7L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Classifying a missing product is 404 and emits nothing")
    void classifyMissingProductIsNotFound() {
        when(productRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.classify(7L, request("EAR99", "852349", "US")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(outboxEventPublisher, never()).publish(any(), any(), any(), any());
    }

    private static ClassifyProductRequest request(String eccn, String hsCode, String country) {
        return new ClassifyProductRequest(eccn, hsCode, country);
    }

    private static Product product(Long id, String tenantId) {
        Product product = Product.builder()
                .sku("SKU-" + id)
                .name("Product " + id)
                .productType(ProductType.CUSTOM)
                .category(ProductCategory.SUBSCRIPTION)
                .status(ProductStatus.ACTIVE)
                .build();
        product.setId(id);
        product.setTenantId(tenantId);
        return product;
    }
}

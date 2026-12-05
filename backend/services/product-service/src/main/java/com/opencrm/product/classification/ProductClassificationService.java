package com.opencrm.product.classification;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ProductClassifiedEvent;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * DRG-493 / BC-15-01: ClassifyProduct and GetClassification.
 *
 * <p>Both are scoped to the caller's tenant (the interim Entra {@code tid}, {@link ProductTenantResolver}). A
 * product of another tenant is reported exactly like a missing one, so its existence does not leak. A caller
 * with no resolved tenant (service token, dev mode) sees only products that also have none.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProductClassificationService {

    private final ProductRepository productRepository;
    private final ProductClassificationRepository classificationRepository;
    private final OutboxEventPublisher outboxEventPublisher;

    public ProductClassificationDto classify(Long productId, ClassifyProductRequest request) {
        Product product = productOfCallerTenant(productId);
        Instant classifiedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

        ProductClassification record = classificationRepository.findByProductIdAndDeletedFalse(productId)
                .orElseGet(() -> ProductClassification.builder()
                        .productId(productId)
                        .tenantId(product.getTenantId())
                        .build());
        record.setEccn(request.eccn());
        record.setHsCode(request.hsCode());
        record.setCountryOfOrigin(request.countryOfOrigin());
        record.setClassifiedAt(classifiedAt);
        ProductClassification saved = classificationRepository.save(record);

        // The record and its event commit in one local transaction (ADR-018 outbox).
        outboxEventPublisher.publish(
                "Product",
                productId.toString(),
                EventContractRegistry.PRODUCT_CLASSIFIED_V1,
                new ProductClassifiedEvent(
                        productId.toString(),
                        product.getSku(),
                        saved.getEccn(),
                        saved.getHsCode(),
                        saved.getCountryOfOrigin(),
                        classifiedAt
                )
        );
        log.info("Classified product ID: {}", productId);
        return ProductClassificationDto.of(saved);
    }

    @Transactional(readOnly = true)
    public ProductClassificationDto get(Long productId) {
        productOfCallerTenant(productId);
        return classificationRepository.findByProductIdAndDeletedFalse(productId)
                .map(ProductClassificationDto::of)
                .orElseThrow(() -> new ResourceNotFoundException("Classification for product", productId));
    }

    private Product productOfCallerTenant(Long productId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        return productRepository.findByIdAndDeletedFalse(productId)
                .filter(product -> Objects.equals(product.getTenantId(), callerTenant))
                .orElseThrow(() -> new ResourceNotFoundException("Product", productId));
    }
}

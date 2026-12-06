package com.opencrm.product.option;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProductOptionService {

    private final ProductOptionGroupRepository optionGroupRepository;
    private final ProductRepository productRepository;
    private final ProductOptionMapper optionMapper;
    private final OptionGroupConstraintValidator optionGroupConstraintValidator;

    public ProductOptionGroupDto createGroup(OptionGroupCreateRequest request) {
        log.debug("Creating option group for product ID: {}", request.getProductId());

        ProductTenantResolver.requireOwned(productRepository, request.getProductId(), "Product");

        optionGroupConstraintValidator.validateGroupDefinition(
                request.getMinSelections(),
                request.getMaxSelections()
        );

        ProductOptionGroup group = optionMapper.toEntity(request);
        ProductOptionGroup saved = optionGroupRepository.save(group);
        log.info("Created option group with ID: {}", saved.getId());

        return optionMapper.toGroupDto(saved);
    }

    @Transactional(readOnly = true)
    public ProductOptionGroupDto getGroupById(Long id) {
        ProductOptionGroup group = optionGroupRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("ProductOptionGroup", id));
        requireOwnedGroup(group);
        return optionMapper.toGroupDto(group);
    }

    @Transactional(readOnly = true)
    public List<ProductOptionGroupDto> getGroupsByProductId(Long productId) {
        ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        return optionGroupRepository.findByProductIdAndDeletedFalseOrderBySortOrderAsc(productId)
                .stream().map(optionMapper::toGroupDto).toList();
    }

    public ProductOptionGroupDto addOption(Long groupId, OptionCreateRequest request) {
        log.debug("Adding option to group ID: {}", groupId);

        ProductOptionGroup group = optionGroupRepository.findByIdAndDeletedFalse(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductOptionGroup", groupId));
        requireOwnedGroup(group);
        if (request.getProductId() != null) {
            ProductTenantResolver.requireOwned(productRepository, request.getProductId(), "Product");
        }

        ProductOption option = ProductOption.builder()
                .optionGroup(group)
                .productId(request.getProductId())
                .name(request.getName())
                .description(request.getDescription())
                .priceAdjustment(request.getPriceAdjustment() != null ? request.getPriceAdjustment() : BigDecimal.ZERO)
                .adjustmentType(request.getAdjustmentType() != null ? request.getAdjustmentType() : AdjustmentType.ABSOLUTE)
                .defaultOption(request.isDefaultOption())
                .sortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder())
                .build();

        group.getOptions().add(option);
        optionGroupConstraintValidator.validateOptionCount(group);
        ProductOptionGroup saved = optionGroupRepository.save(group);
        log.info("Added option to group ID: {}", groupId);

        return optionMapper.toGroupDto(saved);
    }

    public void deleteGroup(Long id) {
        ProductOptionGroup group = optionGroupRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("ProductOptionGroup", id));
        requireOwnedGroup(group);
        group.softDelete();
        optionGroupRepository.save(group);
        log.info("Deleted option group ID: {}", id);
    }

    /** DRG-970: a group belongs to the tenant of its product; a foreign group reads as not found. */
    private void requireOwnedGroup(ProductOptionGroup group) {
        if (ProductTenantResolver.findOwned(productRepository, group.getProductId()).isEmpty()) {
            throw new ResourceNotFoundException("ProductOptionGroup", group.getId());
        }
    }
}

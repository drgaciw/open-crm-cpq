package com.opencrm.product.configrule;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ConfigurationRuleService {

    private final ConfigurationRuleRepository configRuleRepository;
    private final ProductRepository productRepository;
    private final ConfigurationRuleMapper configRuleMapper;

    public ConfigurationRuleDto create(ConfigRuleCreateRequest request) {
        log.debug("Creating config rule: {}", request.getName());

        ProductTenantResolver.requireOwned(productRepository, request.getSourceProductId(), "Source Product");

        if (request.getTargetProductId() != null) {
            ProductTenantResolver.requireOwned(productRepository, request.getTargetProductId(), "Target Product");
        }

        ConfigurationRule rule = configRuleMapper.toEntity(request);
        if (request.getStatus() != null) {
            rule.setStatus(request.getStatus().name());
        }
        ConfigurationRule saved = configRuleRepository.save(rule);
        log.info("Created config rule with ID: {}", saved.getId());

        return configRuleMapper.toDto(saved);
    }

    public ConfigurationRuleDto update(Long id, ConfigRuleUpdateRequest request) {
        ConfigurationRule rule = requireOwnedRule(id);
        if (request.targetProductId() != null) {
            ProductTenantResolver.requireOwned(productRepository, request.targetProductId(), "Target Product");
        }

        rule.setName(request.name().trim());
        rule.setDescription(request.description());
        rule.setRuleType(request.ruleType());
        rule.setTargetProductId(request.targetProductId());
        rule.setConditionExpression(request.conditionExpression());
        rule.setErrorMessage(request.errorMessage());
        rule.setPriority(request.priority());
        rule.setStatus(request.status().name());
        return configRuleMapper.toDto(configRuleRepository.save(rule));
    }

    @Transactional(readOnly = true)
    public ConfigurationRuleDto getById(Long id) {
        ConfigurationRule rule = requireOwnedRule(id);
        return configRuleMapper.toDto(rule);
    }

    @Transactional(readOnly = true)
    public List<ConfigurationRuleDto> getBySourceProduct(Long sourceProductId) {
        ProductTenantResolver.requireOwned(productRepository, sourceProductId, "Product");
        return configRuleRepository.findBySourceProductIdAndDeletedFalseOrderByPriorityDesc(sourceProductId)
                .stream().map(configRuleMapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public Page<ConfigurationRuleDto> list(Pageable pageable) {
        return configRuleRepository.findOwnedByTenant(ProductTenantResolver.currentTenantId(), pageable).map(configRuleMapper::toDto);
    }

    public void delete(Long id) {
        ConfigurationRule rule = requireOwnedRule(id);
        rule.softDelete();
        configRuleRepository.save(rule);
        log.info("Deleted config rule ID: {}", id);
    }

    @Transactional(readOnly = true)
    public List<String> validateConfiguration(List<Long> selectedProductIds) {
        log.debug("Validating configuration for {} products", selectedProductIds.size());
        List<String> errors = new ArrayList<>();

        if (selectedProductIds == null || selectedProductIds.isEmpty()) {
            return errors;
        }

        // DRG-970: every selected product must be the caller's; a foreign or unknown id is a 404, like the other routes.
        for (Long productId : new HashSet<>(selectedProductIds)) {
            ProductTenantResolver.requireOwned(productRepository, productId, "Product");
        }

        Set<Long> productSet = new HashSet<>(selectedProductIds);

        // Batch fetch all rules for all selected products
        List<ConfigurationRule> allRules = configRuleRepository
                .findBySourceProductIdInAndDeletedFalse(selectedProductIds);

        // Flat O(rules): evaluate batched rules directly (no groupingBy + nested product loop).
        for (ConfigurationRule rule : allRules) {
            if (!ConfigRuleStatus.ACTIVE.name().equals(rule.getStatus())) {
                continue;
            }
            if (rule.getRuleType() == ConfigRuleType.REQUIRES) {
                if (rule.getTargetProductId() != null && !productSet.contains(rule.getTargetProductId())) {
                    errors.add(rule.getErrorMessage() != null ? rule.getErrorMessage() :
                            "Product " + rule.getSourceProductId() + " requires product " + rule.getTargetProductId());
                }
            } else if (rule.getRuleType() == ConfigRuleType.EXCLUDES) {
                if (rule.getTargetProductId() != null && productSet.contains(rule.getTargetProductId())) {
                    errors.add(rule.getErrorMessage() != null ? rule.getErrorMessage() :
                            "Product " + rule.getSourceProductId() + " is incompatible with product " + rule.getTargetProductId());
                }
            }
        }

        return errors;
    }

    /** DRG-970: a rule belongs to the tenant of its source product; a foreign rule reads as not found. */
    private ConfigurationRule requireOwnedRule(Long id) {
        return configRuleRepository.findByIdAndDeletedFalse(id)
                .filter(rule -> ProductTenantResolver.findOwned(productRepository, rule.getSourceProductId()).isPresent())
                .orElseThrow(() -> new ResourceNotFoundException("ConfigurationRule", id));
    }
}

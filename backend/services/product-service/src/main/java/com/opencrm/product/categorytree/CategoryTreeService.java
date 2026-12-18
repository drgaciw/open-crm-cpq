package com.opencrm.product.categorytree;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.product.attribute.ProductAttribute;
import com.opencrm.product.attribute.ProductAttributeMapper;
import com.opencrm.product.attribute.ProductAttributeRepository;
import com.opencrm.product.attribute.ProductAttributeValue;
import com.opencrm.product.attribute.ProductAttributeValueRepository;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductTenantResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * DRG-419 / BC-01-02: the CategoryTree, AssignAttribute and GetAttributeSchema.
 *
 * <p>Nodes and products are scoped to the caller's tenant (the interim Entra {@code tid},
 * {@link ProductTenantResolver}); another tenant's row is reported exactly like a missing one. Attribute
 * definitions themselves carry no tenant, as before this story.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class CategoryTreeService {

    /** Levels allowed from a root down, so a schema walk and the nested tree response stay bounded. */
    static final int MAX_DEPTH = 10;

    private final CategoryNodeRepository nodeRepository;
    private final CategoryNodeAttributeRepository nodeAttributeRepository;
    private final ProductCategoryAssignmentRepository assignmentRepository;
    private final ProductRepository productRepository;
    private final ProductAttributeRepository attributeRepository;
    private final ProductAttributeValueRepository attributeValueRepository;
    private final ProductAttributeMapper attributeMapper;

    public CategoryNodeDto createNode(CategoryNodeCreateRequest request) {
        String tenantId = ProductTenantResolver.currentTenantId();
        String name = request.name().strip();
        CategoryNode parent = request.parentId() == null ? null : nodeOfCallerTenant(request.parentId());
        List<CategoryNode> nodes = nodeRepository.findAllOfTenant(tenantId);
        if (parent != null && pathToRoot(parent, nodes).size() >= MAX_DEPTH) {
            throw new BusinessException(
                    "A category tree may be at most " + MAX_DEPTH + " levels deep", "CATEGORY_TREE_TOO_DEEP");
        }
        if (nodes.stream().anyMatch(node -> Objects.equals(node.getParentId(), request.parentId())
                && node.getName().equals(name))) {
            throw new BusinessException(
                    "Category '" + name + "' already exists under this parent", "DUPLICATE_CATEGORY_NAME");
        }
        CategoryNode saved = nodeRepository.save(CategoryNode.builder()
                .tenantId(tenantId)
                .parentId(request.parentId())
                .name(name)
                .build());
        return new CategoryNodeDto(saved.getId(), saved.getParentId(), saved.getName(), List.of());
    }

    @Transactional(readOnly = true)
    public List<CategoryNodeDto> getTree() {
        Map<Long, List<CategoryNode>> byParent = new HashMap<>();
        for (CategoryNode node : nodeRepository.findAllOfTenant(ProductTenantResolver.currentTenantId())) {
            byParent.computeIfAbsent(node.getParentId(), _ -> new ArrayList<>()).add(node);
        }
        return subtrees(null, byParent);
    }

    /** AssignAttribute. Assigning an attribute the node already has changes nothing. */
    public AttributeSchemaDto assignAttribute(Long nodeId, Long attributeId) {
        CategoryNode node = nodeOfCallerTenant(nodeId);
        attributeRepository.findByIdAndDeletedFalse(attributeId)
                .orElseThrow(() -> new ResourceNotFoundException("ProductAttribute", attributeId));
        if (nodeAttributeRepository
                .findByCategoryNodeIdAndAttributeIdAndDeletedFalse(nodeId, attributeId).isEmpty()) {
            nodeAttributeRepository.save(CategoryNodeAttribute.builder()
                    .categoryNodeId(nodeId)
                    .attributeId(attributeId)
                    .build());
        }
        return schemaOf(node);
    }

    /** Places a product in a node, replacing any earlier placement. */
    public ProductCategoryNodeDto placeProduct(Long productId, Long nodeId) {
        requireProductOfCallerTenant(productId);
        nodeOfCallerTenant(nodeId);
        ProductCategoryAssignment assignment = assignmentRepository.findByProductIdAndDeletedFalse(productId)
                .orElseGet(() -> ProductCategoryAssignment.builder().productId(productId).build());
        assignment.setCategoryNodeId(nodeId);
        assignmentRepository.save(assignment);
        return new ProductCategoryNodeDto(productId, nodeId);
    }

    @Transactional(readOnly = true)
    public AttributeSchemaDto getNodeSchema(Long nodeId) {
        return schemaOf(nodeOfCallerTenant(nodeId));
    }

    /**
     * The schema inherited from the product's node, plus any other attribute the product already holds a value
     * for (the pre-existing way of putting an attribute on a single product).
     */
    @Transactional(readOnly = true)
    public AttributeSchemaDto getProductSchema(Long productId) {
        requireProductOfCallerTenant(productId);
        Long nodeId = assignmentRepository.findByProductIdAndDeletedFalse(productId)
                .map(productCategoryAssignment -> productCategoryAssignment.getCategoryNodeId())
                .orElse(null);
        Map<Long, Long> sources = new LinkedHashMap<>();
        if (nodeId != null) {
            sources.putAll(inheritedAssignments(nodeOfCallerTenant(nodeId)));
        }
        for (ProductAttributeValue value : attributeValueRepository.findByProductIdAndDeletedFalse(productId)) {
            if (!sources.containsKey(value.getAttributeId())) {
                sources.put(value.getAttributeId(), null);
            }
        }
        return new AttributeSchemaDto(productId, nodeId, entries(sources));
    }

    private AttributeSchemaDto schemaOf(CategoryNode node) {
        return new AttributeSchemaDto(null, node.getId(), entries(inheritedAssignments(node)));
    }

    /** Attribute id to the nearest node, from {@code node} up to its root, that assigns it. */
    private Map<Long, Long> inheritedAssignments(CategoryNode node) {
        List<Long> path = pathToRoot(node, nodeRepository.findAllOfTenant(node.getTenantId()));
        Map<Long, List<CategoryNodeAttribute>> byNode = nodeAttributeRepository
                .findByCategoryNodeIdInAndDeletedFalse(path).stream()
                .collect(Collectors.groupingBy(categoryNodeAttribute -> categoryNodeAttribute.getCategoryNodeId()));
        Map<Long, Long> sources = new LinkedHashMap<>();
        for (Long id : path) {
            byNode.getOrDefault(id, List.of())
                    .forEach(assigned -> sources.putIfAbsent(assigned.getAttributeId(), id));
        }
        return sources;
    }

    /** Definitions that were since deleted drop out. Ordered by the definition's sort order, then name. */
    private List<AttributeSchemaDto.Entry> entries(Map<Long, Long> sources) {
        if (sources.isEmpty()) {
            return List.of();
        }
        return attributeRepository.findByIdInAndDeletedFalse(sources.keySet()).stream()
                .sorted(Comparator.comparingInt((ProductAttribute productAttribute) -> productAttribute.getSortOrder())
                        .thenComparing(productAttribute -> productAttribute.getName()))
                .map(attribute -> new AttributeSchemaDto.Entry(
                        attributeMapper.toDto(attribute), sources.get(attribute.getId())))
                .toList();
    }

    /** Node ids from {@code node} to its root. */
    private static List<Long> pathToRoot(CategoryNode node, List<CategoryNode> tenantNodes) {
        Map<Long, CategoryNode> byId = tenantNodes.stream()
                .collect(Collectors.toMap(categoryNode -> categoryNode.getId(), Function.identity()));
        List<Long> path = new ArrayList<>();
        for (CategoryNode current = node;
                current != null && path.size() < MAX_DEPTH;
                current = current.getParentId() == null ? null : byId.get(current.getParentId())) {
            path.add(current.getId());
        }
        return path;
    }

    private static List<CategoryNodeDto> subtrees(Long parentId, Map<Long, List<CategoryNode>> byParent) {
        return byParent.getOrDefault(parentId, List.of()).stream()
                .map(node -> new CategoryNodeDto(
                        node.getId(), node.getParentId(), node.getName(), subtrees(node.getId(), byParent)))
                .toList();
    }

    private CategoryNode nodeOfCallerTenant(Long nodeId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        return nodeRepository.findByIdAndDeletedFalse(nodeId)
                .filter(node -> Objects.equals(node.getTenantId(), callerTenant))
                .orElseThrow(() -> new ResourceNotFoundException("CategoryNode", nodeId));
    }

    private void requireProductOfCallerTenant(Long productId) {
        String callerTenant = ProductTenantResolver.currentTenantId();
        productRepository.findByIdAndDeletedFalse(productId)
                .filter(product -> Objects.equals(product.getTenantId(), callerTenant))
                .orElseThrow(() -> new ResourceNotFoundException("Product", productId));
    }
}

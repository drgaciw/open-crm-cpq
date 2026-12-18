package com.opencrm.product.categorytree;

import com.opencrm.product.attribute.AttributeDataType;
import com.opencrm.product.attribute.ProductAttribute;
import com.opencrm.product.attribute.ProductAttributeMapper;
import com.opencrm.product.attribute.ProductAttributeMapperImpl;
import com.opencrm.product.attribute.ProductAttributeRepository;
import com.opencrm.product.attribute.ProductAttributeValue;
import com.opencrm.product.attribute.ProductAttributeValueRepository;
import com.opencrm.product.catalog.Product;
import com.opencrm.product.catalog.ProductCategory;
import com.opencrm.product.catalog.ProductRepository;
import com.opencrm.product.catalog.ProductStatus;
import com.opencrm.product.catalog.ProductType;
import com.opencrm.product.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-419 / BC-01-02 over HTTP: the real controllers, service, mapper and security chain; only persistence is
 * mocked. Tree for tenant A: Software(1) -> Security(2) -> Firewalls(3). Product 7 belongs to tenant A.
 *
 * <p>C16: writes are Admin-only; reads are any authenticated caller. C17: a caller from another tenant gets 404
 * (an empty tree for the list) and nothing is written.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CategoryTreeHttpTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class CategoryTreeHttpTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String TREE = "/api/v1/catalog/category-tree";
    private static final String NODE_SCHEMA = TREE + "/3/attribute-schema";
    private static final String NODE_ASSIGN = TREE + "/3/attributes/10";
    private static final String PRODUCT_NODE = "/api/v1/products/7/category-node";
    private static final String PRODUCT_SCHEMA = "/api/v1/products/7/attribute-schema";

    private static final CategoryNodeRepository NODES = mock(CategoryNodeRepository.class);
    private static final CategoryNodeAttributeRepository NODE_ATTRIBUTES = mock(CategoryNodeAttributeRepository.class);
    private static final ProductCategoryAssignmentRepository PRODUCT_NODES =
            mock(ProductCategoryAssignmentRepository.class);
    private static final ProductRepository PRODUCTS = mock(ProductRepository.class);
    private static final ProductAttributeRepository ATTRIBUTES = mock(ProductAttributeRepository.class);
    private static final ProductAttributeValueRepository VALUES = mock(ProductAttributeValueRepository.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.product.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class,
            CategoryTreeController.class, ProductCategoryNodeController.class, CategoryTreeService.class})
    static class App {
        @Bean
        CategoryNodeRepository categoryNodeRepository() {
            return NODES;
        }

        @Bean
        CategoryNodeAttributeRepository categoryNodeAttributeRepository() {
            return NODE_ATTRIBUTES;
        }

        @Bean
        ProductCategoryAssignmentRepository productCategoryAssignmentRepository() {
            return PRODUCT_NODES;
        }

        @Bean
        ProductRepository productRepository() {
            return PRODUCTS;
        }

        @Bean
        ProductAttributeRepository productAttributeRepository() {
            return ATTRIBUTES;
        }

        @Bean
        ProductAttributeValueRepository productAttributeValueRepository() {
            return VALUES;
        }

        @Bean
        ProductAttributeMapper productAttributeMapper() {
            return new ProductAttributeMapperImpl();
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(NODES);
        reset(NODE_ATTRIBUTES);
        reset(PRODUCT_NODES);
        reset(PRODUCTS);
        reset(ATTRIBUTES);
        reset(VALUES);

        List<CategoryNode> tree = List.of(
                node(1L, TENANT_A, null, "Software"),
                node(2L, TENANT_A, 1L, "Security"),
                node(3L, TENANT_A, 2L, "Firewalls"));
        for (CategoryNode node : tree) {
            when(NODES.findByIdAndDeletedFalse(node.getId())).thenReturn(Optional.of(node));
        }
        when(NODES.findAllOfTenant(TENANT_A)).thenReturn(tree);
        when(NODES.findAllOfTenant(TENANT_B)).thenReturn(List.of());
        when(NODES.save(any(CategoryNode.class))).thenAnswer(call -> {
            CategoryNode saved = call.getArgument(0);
            saved.setId(99L);
            return saved;
        });
        when(PRODUCT_NODES.save(any(ProductCategoryAssignment.class))).thenAnswer(call -> call.getArgument(0));
        when(PRODUCTS.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(productOf(TENANT_A)));

        List<ProductAttribute> attributes = List.of(
                attribute(10L, "vendor", AttributeDataType.STRING, 1),
                attribute(11L, "throughput", AttributeDataType.NUMBER, 2),
                attribute(12L, "setupFee", AttributeDataType.MONEY, 3),
                attribute(13L, "colour", AttributeDataType.ENUM, 4));
        for (ProductAttribute attribute : attributes) {
            when(ATTRIBUTES.findByIdAndDeletedFalse(attribute.getId())).thenReturn(Optional.of(attribute));
        }
        when(ATTRIBUTES.findByIdInAndDeletedFalse(anyCollection())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            return attributes.stream().filter(a -> ids.contains(a.getId())).toList();
        });
        when(NODE_ATTRIBUTES.findByCategoryNodeIdInAndDeletedFalse(anyCollection())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            return List.of(link(1L, 10L), link(3L, 12L), link(3L, 10L), link(2L, 11L)).stream()
                    .filter(l -> ids.contains(l.getCategoryNodeId())).toList();
        });
    }

    // --- AC3: multi-level CategoryTree ---

    @Test
    void treeIsReturnedNestedToEveryLevel() throws Exception {
        read(TREE, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].name").value("Software"))
                .andExpect(jsonPath("$.data[0].children[0].name").value("Security"))
                .andExpect(jsonPath("$.data[0].children[0].children[0].name").value("Firewalls"))
                .andExpect(jsonPath("$.data[0].children[0].children[0].parentId").value(2));
    }

    @Test
    void adminAddsAChildNodeInOwnTenant() throws Exception {
        write(post(TREE), "{\"name\":\"Next-gen\",\"parentId\":3}", admin(TENANT_A))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(99))
                .andExpect(jsonPath("$.data.parentId").value(3));
        verify(NODES).save(argThat(n -> TENANT_A.equals(n.getTenantId())));
    }

    @Test
    void tenantInRequestBodyIsIgnored() throws Exception {
        write(post(TREE), "{\"name\":\"Hardware\",\"tenantId\":\"" + TENANT_B + "\"}", admin(TENANT_A))
                .andExpect(status().isCreated());
        verify(NODES).save(argThat(n -> TENANT_A.equals(n.getTenantId())));
    }

    @Test
    void duplicateSiblingNameIsRejected() throws Exception {
        write(post(TREE), "{\"name\":\"Security\",\"parentId\":1}", admin(TENANT_A))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_CATEGORY_NAME"));
        verify(NODES, never()).save(any());
    }

    @Test
    void treeDeeperThanTheLimitIsRejected() throws Exception {
        List<CategoryNode> chain = new ArrayList<>();
        for (long id = 1; id <= CategoryTreeService.MAX_DEPTH; id++) {
            chain.add(node(id, TENANT_A, id == 1 ? null : id - 1, "level" + id));
        }
        CategoryNode deepest = chain.get(chain.size() - 1);
        when(NODES.findByIdAndDeletedFalse(deepest.getId())).thenReturn(Optional.of(deepest));
        when(NODES.findAllOfTenant(TENANT_A)).thenReturn(chain);

        write(post(TREE), "{\"name\":\"tooDeep\",\"parentId\":" + deepest.getId() + "}", admin(TENANT_A))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.errorCode").value("CATEGORY_TREE_TOO_DEEP"));
        verify(NODES, never()).save(any());
    }

    @Test
    void blankNameIs422() throws Exception {
        write(post(TREE), "{\"name\":\" \"}", admin(TENANT_A)).andExpect(status().isUnprocessableContent());
        verify(NODES, never()).save(any());
    }

    // --- AssignAttribute ---

    @Test
    void adminAssignsAttributeToNode() throws Exception {
        write(put(NODE_ASSIGN), null, admin(TENANT_A)).andExpect(status().isOk());
        verify(NODE_ATTRIBUTES).save(argThat(row -> row.getCategoryNodeId() == 3L && row.getAttributeId() == 10L));
    }

    @Test
    void assigningTwiceWritesNothingNew() throws Exception {
        when(NODE_ATTRIBUTES.findByCategoryNodeIdAndAttributeIdAndDeletedFalse(3L, 10L))
                .thenReturn(Optional.of(link(3L, 10L)));
        write(put(NODE_ASSIGN), null, admin(TENANT_A)).andExpect(status().isOk());
        verify(NODE_ATTRIBUTES, never()).save(any());
    }

    @Test
    void unknownAttributeIs404() throws Exception {
        write(put(TREE + "/3/attributes/999"), null, admin(TENANT_A)).andExpect(status().isNotFound());
        verify(NODE_ATTRIBUTES, never()).save(any());
    }

    @Test
    void adminPlacesProductInNode() throws Exception {
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":3}", admin(TENANT_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.productId").value(7))
                .andExpect(jsonPath("$.data.categoryNodeId").value(3));
        verify(PRODUCT_NODES).save(any(ProductCategoryAssignment.class));
    }

    @Test
    void placingAgainMovesTheExistingRow() throws Exception {
        ProductCategoryAssignment existing = placement(7L, 1L);
        when(PRODUCT_NODES.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(existing));
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":2}", admin(TENANT_A)).andExpect(status().isOk());
        verify(PRODUCT_NODES).save(argThat(row -> row == existing && row.getCategoryNodeId() == 2L));
    }

    // --- AC2: GetAttributeSchema ---

    @Test
    void nodeSchemaInheritsFromAncestorsAndNearestNodeWins() throws Exception {
        read(NODE_SCHEMA, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.categoryNodeId").value(3))
                .andExpect(jsonPath("$.data.attributes.length()").value(3))
                .andExpect(jsonPath("$.data.attributes[0].attribute.name").value("vendor"))
                .andExpect(jsonPath("$.data.attributes[0].categoryNodeId").value(3))
                .andExpect(jsonPath("$.data.attributes[1].attribute.name").value("throughput"))
                .andExpect(jsonPath("$.data.attributes[1].categoryNodeId").value(2))
                .andExpect(jsonPath("$.data.attributes[2].attribute.dataType").value("MONEY"));
    }

    @Test
    void ancestorSchemaExcludesDescendantAttributes() throws Exception {
        read(TREE + "/1/attribute-schema", TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attributes.length()").value(1))
                .andExpect(jsonPath("$.data.attributes[0].attribute.name").value("vendor"));
    }

    @Test
    void productSchemaIsItsNodeSchemaPlusAttributesItHoldsValuesFor() throws Exception {
        when(PRODUCT_NODES.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(placement(7L, 2L)));
        when(VALUES.findByProductIdAndDeletedFalse(7L)).thenReturn(List.of(value(13L), value(10L)));

        read(PRODUCT_SCHEMA, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.productId").value(7))
                .andExpect(jsonPath("$.data.categoryNodeId").value(2))
                .andExpect(jsonPath("$.data.attributes.length()").value(3))
                .andExpect(jsonPath("$.data.attributes[0].categoryNodeId").value(1))
                .andExpect(jsonPath("$.data.attributes[2].attribute.name").value("colour"))
                .andExpect(jsonPath("$.data.attributes[2].categoryNodeId").doesNotExist());
    }

    @Test
    void unplacedProductWithoutValuesHasEmptySchema() throws Exception {
        read(PRODUCT_SCHEMA, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attributes.length()").value(0));
    }

    // --- C17: cross-tenant, at least one per endpoint ---

    @Test
    void crossTenantTreeListIsEmpty() throws Exception {
        read(TREE, TENANT_B).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void crossTenantParentIs404() throws Exception {
        write(post(TREE), "{\"name\":\"Intruder\",\"parentId\":1}", admin(TENANT_B))
                .andExpect(status().isNotFound());
        verify(NODES, never()).save(any());
    }

    @Test
    void crossTenantNodeAssignIs404() throws Exception {
        write(put(NODE_ASSIGN), null, admin(TENANT_B)).andExpect(status().isNotFound());
        verify(NODE_ATTRIBUTES, never()).save(any());
    }

    @Test
    void crossTenantNodeSchemaIs404() throws Exception {
        read(NODE_SCHEMA, TENANT_B).andExpect(status().isNotFound());
    }

    @Test
    void crossTenantProductPlacementIs404() throws Exception {
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":3}", admin(TENANT_B)).andExpect(status().isNotFound());
        verify(PRODUCT_NODES, never()).save(any());
    }

    @Test
    void ownProductCannotBePlacedInAnotherTenantsNode() throws Exception {
        when(NODES.findByIdAndDeletedFalse(50L)).thenReturn(Optional.of(node(50L, TENANT_B, null, "Theirs")));
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":50}", admin(TENANT_A)).andExpect(status().isNotFound());
        verify(PRODUCT_NODES, never()).save(any());
    }

    @Test
    void crossTenantProductSchemaIs404() throws Exception {
        read(PRODUCT_SCHEMA, TENANT_B).andExpect(status().isNotFound());
    }

    // --- C16: authentication and roles ---

    @ParameterizedTest(name = "anonymous GET {0} is 401")
    @ValueSource(strings = {TREE, NODE_SCHEMA, PRODUCT_SCHEMA})
    void anonymousReadIs401(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "{0} cannot write")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "InstalledBase.Read", "NotARealRole"})
    void nonAdminWritesAre403(String role) throws Exception {
        String bearer = user(TENANT_A, role);
        write(post(TREE), "{\"name\":\"X\"}", bearer).andExpect(status().isForbidden());
        write(put(NODE_ASSIGN), null, bearer).andExpect(status().isForbidden());
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":3}", bearer).andExpect(status().isForbidden());
        verify(NODES, never()).save(any());
        verify(NODE_ATTRIBUTES, never()).save(any());
        verify(PRODUCT_NODES, never()).save(any());
    }

    @Test
    void anonymousWritesAre401() throws Exception {
        mvc.perform(post(TREE).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(NODE_ASSIGN)).andExpect(status().isUnauthorized());
        mvc.perform(put(PRODUCT_NODE).contentType(MediaType.APPLICATION_JSON).content("{\"categoryNodeId\":3}"))
                .andExpect(status().isUnauthorized());
        verify(NODES, never()).save(any());
        verify(NODE_ATTRIBUTES, never()).save(any());
        verify(PRODUCT_NODES, never()).save(any());
    }

    @Test
    void internalInvokeServiceTokenCannotWrite() throws Exception {
        String bearer = TestTokens.service("catalog", "Internal.Invoke").tenant(TENANT_A).bearer();
        write(post(TREE), "{\"name\":\"X\"}", bearer).andExpect(status().isForbidden());
        write(put(NODE_ASSIGN), null, bearer).andExpect(status().isForbidden());
        write(put(PRODUCT_NODE), "{\"categoryNodeId\":3}", bearer).andExpect(status().isForbidden());
        verify(NODES, never()).save(any());
        verify(NODE_ATTRIBUTES, never()).save(any());
        verify(PRODUCT_NODES, never()).save(any());
    }

    private ResultActions read(String path, String tenant) throws Exception {
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, user(tenant, "CPQ.User")));
    }

    private ResultActions write(MockHttpServletRequestBuilder request, String body, String bearer) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private static String admin(String tenant) {
        return user(tenant, "Admin");
    }

    private static String user(String tenant, String role) {
        return TestTokens.user("ada", role).tenant(tenant).bearer();
    }

    private static CategoryNode node(Long id, String tenant, Long parentId, String name) {
        CategoryNode node = CategoryNode.builder().tenantId(tenant).parentId(parentId).name(name).build();
        node.setId(id);
        return node;
    }

    private static ProductAttribute attribute(Long id, String name, AttributeDataType type, int sortOrder) {
        ProductAttribute attribute = ProductAttribute.builder().name(name).dataType(type).sortOrder(sortOrder).build();
        attribute.setId(id);
        return attribute;
    }

    private static CategoryNodeAttribute link(Long nodeId, Long attributeId) {
        return CategoryNodeAttribute.builder().categoryNodeId(nodeId).attributeId(attributeId).build();
    }

    private static ProductCategoryAssignment placement(Long productId, Long nodeId) {
        return ProductCategoryAssignment.builder().productId(productId).categoryNodeId(nodeId).build();
    }

    private static ProductAttributeValue value(Long attributeId) {
        return ProductAttributeValue.builder().productId(7L).attributeId(attributeId).value("x").build();
    }

    private static Product productOf(String tenantId) {
        Product product = Product.builder()
                .sku("SKU-7").name("Product 7").productType(ProductType.CUSTOM)
                .category(ProductCategory.SUBSCRIPTION).status(ProductStatus.ACTIVE).build();
        product.setId(7L);
        product.setTenantId(tenantId);
        return product;
    }
}

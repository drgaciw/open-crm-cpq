package com.opencrm.product.classification;

import com.opencrm.common.event.OutboxEventPublisher;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-493 / BC-15-01 over HTTP: the real controller, service and security chain; only persistence and the outbox
 * are mocks. The caller's tenant comes from the token's {@code tid} claim (never a header or body).
 *
 * <p>C16: ClassifyProduct (PUT) is Admin-only; GetClassification (GET) is any authenticated caller.
 * C17: a caller from another tenant gets 404 on both, and nothing is written or emitted.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ProductClassificationHttpTest.App.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@Tag("unit")
class ProductClassificationHttpTest {

    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";
    private static final String PATH = "/api/v1/products/7/classification";
    private static final String BODY = """
            {"eccn":"5D002","hsCode":"8523490000","countryOfOrigin":"US"}
            """;

    private static final ProductRepository PRODUCTS = mock(ProductRepository.class);
    private static final ProductClassificationRepository CLASSIFICATIONS = mock(ProductClassificationRepository.class);
    private static final OutboxEventPublisher OUTBOX = mock(OutboxEventPublisher.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ComponentScan(basePackages = "com.opencrm.product.security")
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class,
            ProductClassificationController.class, ProductClassificationService.class})
    static class App {
        @Bean
        ProductRepository productRepository() {
            return PRODUCTS;
        }

        @Bean
        ProductClassificationRepository productClassificationRepository() {
            return CLASSIFICATIONS;
        }

        @Bean
        OutboxEventPublisher outboxEventPublisher() {
            return OUTBOX;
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
        reset(PRODUCTS, CLASSIFICATIONS, OUTBOX);
        when(PRODUCTS.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(productOf(TENANT_A)));
        when(CLASSIFICATIONS.save(any(ProductClassification.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void adminOfOwningTenantClassifies() throws Exception {
        when(CLASSIFICATIONS.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.empty());

        classify(admin(TENANT_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.productId").value(7))
                .andExpect(jsonPath("$.data.eccn").value("5D002"))
                .andExpect(jsonPath("$.data.hsCode").value("8523490000"))
                .andExpect(jsonPath("$.data.countryOfOrigin").value("US"));
        verify(CLASSIFICATIONS).save(any(ProductClassification.class));
        verify(OUTBOX).publish(any(), any(), any(), any());
    }

    @Test
    void userOfOwningTenantReadsClassification() throws Exception {
        when(CLASSIFICATIONS.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(ProductClassification
                .builder().productId(7L).eccn("EAR99").hsCode("852349").countryOfOrigin("DE").build()));

        mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, user(TENANT_A, "CPQ.User")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.eccn").value("EAR99"))
                .andExpect(jsonPath("$.data.countryOfOrigin").value("DE"));
    }

    @Test
    void crossTenantClassifyIs404AndWritesNothing() throws Exception {
        classify(admin(TENANT_B)).andExpect(status().isNotFound());
        verify(CLASSIFICATIONS, never()).save(any());
        verify(OUTBOX, never()).publish(any(), any(), any(), any());
    }

    @Test
    void crossTenantReadIs404() throws Exception {
        when(CLASSIFICATIONS.findByProductIdAndDeletedFalse(7L)).thenReturn(Optional.of(ProductClassification
                .builder().productId(7L).eccn("EAR99").hsCode("852349").countryOfOrigin("DE").build()));

        mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, user(TENANT_B, "CPQ.User")))
                .andExpect(status().isNotFound());
    }

    @Test
    void anonymousClassifyIs401() throws Exception {
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verify(OUTBOX, never()).publish(any(), any(), any(), any());
    }

    @Test
    void anonymousReadIs401() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "{0} classify is 403")
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "InstalledBase.Read", "NotARealRole"})
    void nonAdminClassifyIs403(String role) throws Exception {
        classify(user(TENANT_A, role)).andExpect(status().isForbidden());
        verify(CLASSIFICATIONS, never()).save(any());
    }

    @Test
    void internalInvokeClassifyIs403() throws Exception {
        classify(TestTokens.service("catalog", "Internal.Invoke").tenant(TENANT_A).bearer())
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "invalid body {0} is 422")
    @ValueSource(strings = {
            "{\"eccn\":\"5Z002\",\"hsCode\":\"852349\",\"countryOfOrigin\":\"US\"}",
            "{\"eccn\":\"EAR99\",\"hsCode\":\"8523\",\"countryOfOrigin\":\"US\"}",
            "{\"eccn\":\"EAR99\",\"hsCode\":\"8523.49\",\"countryOfOrigin\":\"US\"}",
            "{\"eccn\":\"EAR99\",\"hsCode\":\"852349\",\"countryOfOrigin\":\"XX\"}",
            "{\"eccn\":\"EAR99\",\"hsCode\":\"852349\",\"countryOfOrigin\":\"us\"}",
            "{\"hsCode\":\"852349\",\"countryOfOrigin\":\"US\"}"
    })
    void invalidClassificationIs422(String body) throws Exception {
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(HttpHeaders.AUTHORIZATION, admin(TENANT_A)))
                .andExpect(status().isUnprocessableContent());
        verify(OUTBOX, never()).publish(any(), any(), any(), any());
    }

    private org.springframework.test.web.servlet.ResultActions classify(String bearer) throws Exception {
        return mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)
                .header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private static String admin(String tenant) {
        return user(tenant, "Admin");
    }

    private static String user(String tenant, String role) {
        return TestTokens.user("ada", role).tenant(tenant).bearer();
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

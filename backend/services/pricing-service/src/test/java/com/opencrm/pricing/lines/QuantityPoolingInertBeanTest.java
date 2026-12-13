package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.JpaCostBasisLookup;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.PricingServiceApplication;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingContextValidator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.QuantityPoolingConfiguration;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.pooling.PoolLine;
import com.opencrm.pricing.pooling.PoolingProperties;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.product.ProductCategory;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Flag-off registration: the bean exists, does not pool, and prices like the non-pooled path. */
@Tag("unit")
class QuantityPoolingInertBeanTest {

    private static final LocalDate JAN = LocalDate.of(2026, 1, 1);
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(QuantityPoolingConfiguration.class);

    @Test
    void flagOffBeanIsInertAndPricesMatchTheNonPooledPath() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(QuantityPooling.class);
            assertThat(ctx).hasSingleBean(PoolingProperties.class);
            assertThat(ctx).doesNotHaveBean(PricingProcedureService.class);
            assertThat(ctx).doesNotHaveBean(WaterfallExecutor.class);
            assertThat(ctx).doesNotHaveBean(ContractedPriceLookup.class);
            QuantityPooling pooling = ctx.getBean(QuantityPooling.class);
            PoolingProperties properties = ctx.getBean(PoolingProperties.class);
            assertThat(properties.isEnabled()).isFalse();
            assertThat(properties.getSchedules()).isEmpty();
            assertThat(pooling.isInert()).isTrue();

            PricingResult inert = price(pooling, plainLine());
            PricingResult nonPooled = price(null, plainLine());
            assertThat(inert.getWaterfall().getNetPrice()).isEqualByComparingTo("30");
            assertThat(inert.getWaterfall().getNetPrice())
                    .isEqualByComparingTo(nonPooled.getWaterfall().getNetPrice());
            assertThat(inert.getLineResults()).allSatisfy(line -> assertThat(line.getPool()).isNull());

            assertThatThrownBy(() -> price(pooling, pooledLine()))
                    .isInstanceOfSatisfying(BusinessException.class, error -> {
                        assertThat(error.getErrorCode()).isEqualTo("INVALID_QUANTITY_POOL");
                        assertThat(error.getMessage()).contains("disabled");
                    });
            assertThat(properties.getSchedules()).isEmpty();
        });
    }

    @Test
    void explicitFalseMatchesTheMissingProperty() {
        runner.withPropertyValues("opencrm.pricing.pooling.enabled=false").run(ctx -> {
            assertThat(ctx).hasSingleBean(QuantityPooling.class);
            assertThat(ctx.getBean(QuantityPooling.class).isInert()).isTrue();
            assertThat(ctx.getBean(PoolingProperties.class).isEnabled()).isFalse();
            assertThat(ctx).doesNotHaveBean(PricingProcedureService.class);
        });
    }

    @Test
    void flagOnRequiresCollaboratorsAndIsNotInert() {
        runner.withPropertyValues("opencrm.pricing.pooling.enabled=true")
                .run(ctx -> assertThat(ctx).hasFailed());

        new ApplicationContextRunner()
                .withUserConfiguration(QuantityPoolingConfiguration.class, ActiveCollaborators.class)
                .withPropertyValues("opencrm.pricing.pooling.enabled=true",
                        "opencrm.pricing.pooling.quote-client-id=quote-app",
                        "opencrm.pricing.pooling.schedules[0].tenant-id=tenant-a",
                        "opencrm.pricing.pooling.schedules[0].account=AC",
                        "opencrm.pricing.pooling.schedules[0].channel=DIRECT",
                        "opencrm.pricing.pooling.schedules[0].region=NA",
                        "opencrm.pricing.pooling.schedules[0].currency=USD",
                        "opencrm.pricing.pooling.schedules[0].version=v1",
                        "opencrm.pricing.pooling.schedules[0].procedure-key=standard",
                        "opencrm.pricing.pooling.schedules[0].procedure-version=3",
                        "opencrm.pricing.pooling.schedules[0].unit=SEAT",
                        "opencrm.pricing.pooling.schedules[0].qualifiers=SUBSCRIPTION",
                        "opencrm.pricing.pooling.schedules[0].recipients=SUBSCRIPTION",
                        "opencrm.pricing.pooling.schedules[0].tiers[0].tier-id=T100",
                        "opencrm.pricing.pooling.schedules[0].tiers[0].from-quantity=100",
                        "opencrm.pricing.pooling.schedules[0].tiers[0].discount-rate=0.1",
                        "opencrm.pricing.pooling.schedules[0].ceiling=0.4",
                        "opencrm.pricing.pooling.schedules[0].minimum-margin=0.1")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(QuantityPooling.class);
                    assertThat(ctx.getBean(QuantityPooling.class).isInert()).isFalse();
                    assertThat(ctx.getBean(PoolingProperties.class).isEnabled()).isTrue();
                    assertThat(ctx).hasSingleBean(PricingProcedureService.class);
                });
    }

    @Test
    void executionPackageScanRegistersTheBeanProductionAlsoScans() {
        SpringBootApplication application =
                PricingServiceApplication.class.getAnnotation(SpringBootApplication.class);
        assertThat(application.scanBasePackages()).anyMatch(base ->
                "com.opencrm.pricing.execution".equals(base)
                        || "com.opencrm.pricing.execution".startsWith(base + "."));

        new ApplicationContextRunner()
                .withUserConfiguration(ExecutionPackageRegistration.class)
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(QuantityPooling.class);
                    assertThat(ctx.getBean(QuantityPooling.class).isInert()).isTrue();
                    assertThat(ctx.getBean(PoolingProperties.class).isEnabled()).isFalse();
                    assertThat(ctx.getBean(PoolingProperties.class).getSchedules()).isEmpty();
                });
    }

    private static PricingResult price(QuantityPooling pooling, PricingLineRequest line) {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("AC")).thenReturn(Optional.of(
                Customer.builder().externalId("AC").name("AC").build()));
        PricingProductRepository catalog = mock(PricingProductRepository.class);
        when(catalog.findByExternalIdInAndDeletedFalse(any())).thenReturn(List.of(
                PricingProduct.builder().externalId("A").category(ProductCategory.SUBSCRIPTION)
                        .unitOfMeasure("SEAT").build()));
        PriceBookResolutionClient books = mock(PriceBookResolutionClient.class);
        when(books.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder()
                .priceBookId(1L).priceBookCurrency("USD")
                .entries(Map.of("A", ProductEntryResolveDto.builder().entryMatched(true).currency("USD")
                        .listPrice(new BigDecimal("10")).build()))
                .build());
        PricingExecutionService execution = new PricingExecutionService(
                customers, catalog, mock(RuleSetRepository.class), mock(RuleRepository.class), books,
                mock(PricingAuditLogRepository.class), new PricingContextValidator(), new MetricsCalculator(),
                new ObjectMapper().findAndRegisterModules(),
                new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler())));
        if (pooling != null) {
            execution.setQuantityPooling(pooling);
        }
        return execution.simulate(PricingContext.builder()
                .customerExternalId("AC").region("NA").currency("USD").quoteExternalId("Q")
                .durationInMonths(12).pricingDate(JAN).lineItems(List.of(line)).build());
    }

    private static PricingLineRequest plainLine() {
        return PricingLineRequest.builder().productExternalId("A").quantity(3).build();
    }

    private static PricingLineRequest pooledLine() {
        return PricingLineRequest.builder().productExternalId("A").quantity(3)
                .pool(new PoolLine("1", "seats-v1", "DIRECT", "b", "g", "SEAT", JAN, JAN.plusMonths(1)))
                .build();
    }

    /**
     * Same discovery the price-lines and optimization slices use, and that
     * {@link PricingServiceApplication} uses by scanning {@code com.opencrm.pricing}.
     * The configuration class is not named here; the scan has to find it.
     */
    @Configuration
    @ComponentScan(basePackages = "com.opencrm.pricing.execution", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = QuantityPoolingConfiguration.class))
    static class ExecutionPackageRegistration {}

    @Configuration(proxyBeanMethods = false)
    static class ActiveCollaborators {
        @Bean
        PricingProcedureService procedures() {
            return mock(PricingProcedureService.class);
        }

        @Bean
        ContractedPriceLookup contracts() {
            return mock(ContractedPriceLookup.class);
        }

        @Bean
        CostBasisLookup costs() {
            return mock(JpaCostBasisLookup.class);
        }

        @Bean
        MarginProperties margins() {
            MarginProperties properties = new MarginProperties();
            properties.setSource(MarginSource.COST_BASIS);
            return properties;
        }

        @Bean
        WaterfallExecutor executor() {
            return new WaterfallExecutor();
        }
    }
}

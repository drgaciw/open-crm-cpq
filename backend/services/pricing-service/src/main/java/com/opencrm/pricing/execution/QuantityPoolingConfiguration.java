package com.opencrm.pricing.execution;

import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.pooling.PoolingProperties;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Always exposes one {@link QuantityPooling} bean. Price-lines and optimization integration slices
 * scan this package and not {@code com.opencrm.pricing.pooling}, and
 * {@code PricingExecutionService.setQuantityPooling} is a required injection point.
 *
 * <p>With {@code opencrm.pricing.pooling.enabled} false or unset, the bean is inert: no schedules,
 * procedures, contracts, or cost lookups are required to start, and pricing does not resolve or
 * apply a pool. The active bean is created only when the flag is true, and then it requires those
 * collaborators.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PoolingProperties.class)
public class QuantityPoolingConfiguration {

    @Bean
    @ConditionalOnProperty(name = "opencrm.pricing.pooling.enabled", havingValue = "true")
    QuantityPooling quantityPooling(PoolingProperties properties, PricingProcedureService procedures,
                                    ContractedPriceLookup contracts, CostBasisLookup costs,
                                    WaterfallExecutor executor, MarginProperties margins) {
        QuantityPooling pooling = new QuantityPooling(properties, procedures, contracts, costs, executor);
        pooling.requireCostBasis(margins);
        return pooling;
    }

    @Bean
    @ConditionalOnProperty(name = "opencrm.pricing.pooling.enabled", havingValue = "false", matchIfMissing = true)
    QuantityPooling inertQuantityPooling(PoolingProperties properties) {
        return QuantityPooling.inert(properties);
    }
}

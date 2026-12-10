package com.opencrm.quote.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Docker-free wiring. One assertion per new lifecycle bean. No Testcontainer and no full application.
 */
@DisplayName("LifecycleChange bean wiring")
class LifecycleWiringTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(Scan.class)
            .withBean(LifecycleChangeRepository.class, () -> mock(LifecycleChangeRepository.class))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(PricingServiceClient.class, () -> mock(PricingServiceClient.class))
            .withBean(SubscriptionScheduleClient.class, () -> mock(SubscriptionScheduleClient.class))
            .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules());

    @Test
    @DisplayName("controller, service, audit writer and subscription reader each load once")
    void newBeansLoad() {
        context.withPropertyValues("opencrm.lifecycle-change.enabled=true").run(loaded -> {
            assertThat(loaded).hasNotFailed();
            assertThat(loaded).hasSingleBean(LifecycleChangeController.class);
            assertThat(loaded).hasSingleBean(LifecycleChangeService.class);
            assertThat(loaded).hasSingleBean(JdbcLifecycleChangeAuditWriter.class);
            assertThat(loaded).hasSingleBean(LifecycleChangeAuditWriter.class);
            assertThat(loaded).hasSingleBean(ScheduleSubscriptionTargetReader.class);
            assertThat(loaded).hasSingleBean(SubscriptionTargetReader.class);
            assertThat(loaded).hasSingleBean(LifecycleApprovalRouting.class);
            assertThat(loaded).hasSingleBean(UnavailableLifecycleApprovalRouting.class);
            assertThat(loaded).doesNotHaveBean(BffLifecycleApprovalRouting.class);
        });
    }

    @Test
    @DisplayName("approval-routing client binds the BFF adapter and drops the unavailable fallback")
    void bffBindingReplacesUnavailable() {
        context.withBean(ApprovalRoutingClient.class, () -> mock(ApprovalRoutingClient.class))
                .run(loaded -> {
                    assertThat(loaded).hasNotFailed();
                    assertThat(loaded).hasSingleBean(LifecycleApprovalRouting.class);
                    assertThat(loaded).hasSingleBean(BffLifecycleApprovalRouting.class);
                    assertThat(loaded).doesNotHaveBean(UnavailableLifecycleApprovalRouting.class);
                });
    }

    @Test
    void controllerIsAbsentByDefaultAndWhenExplicitlyDisabled() {
        context.run(loaded -> {
            assertThat(loaded).hasNotFailed();
            assertThat(loaded).doesNotHaveBean(LifecycleChangeController.class);
        });
        context.withPropertyValues("opencrm.lifecycle-change.enabled=false").run(loaded -> {
            assertThat(loaded).hasNotFailed();
            assertThat(loaded).doesNotHaveBean(LifecycleChangeController.class);
        });
    }

    @Configuration
    @ComponentScan(basePackageClasses = LifecycleChangeService.class)
    static class Scan {
    }
}

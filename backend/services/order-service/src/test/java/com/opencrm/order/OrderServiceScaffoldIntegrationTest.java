package com.opencrm.order;

import com.opencrm.order.event.OrderCommandKafkaListener;
import com.opencrm.order.saga.engine.OrderReplySagaListener;
import com.opencrm.order.saga.engine.QuoteAcceptedSagaListener;
import com.opencrm.order.saga.engine.ScheduledSagaDeadlineSweeper;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.port.SagaCommandPort;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-994 AC-1 to AC-3 against the real application and a real PostgreSQL: the context boots, Flyway creates the
 * {@code orders} schema with no business tables, the actuator health endpoint is UP, the service declares no
 * endpoint or controller of its own, and an anonymous API call is 401.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@AutoConfigureMockMvc
@Import(TestJwtDecoderConfiguration.class)
class OrderServiceScaffoldIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ApplicationContext context;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test
    void healthIsUpWithoutAToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void anonymousApiCallIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void anAuthenticatedCallToAnyApiPathIsNotServed() throws Exception {
        mvc.perform(get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION,
                TestTokens.user("alice", "CPQ.User").bearer())).andExpect(status().isNotFound());
    }

    @Test
    void theOrdersSchemaContainsExpectedSagaTables() {
        Integer schemas = jdbc.queryForObject(
                "select count(*) from information_schema.schemata where schema_name = 'orders'", Integer.class);
        List<String> tables = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'orders' order by table_name",
                String.class);
        assertThat(schemas).isEqualTo(1);
        assertThat(tables).containsExactly(
                "audit_entries",
                "delivery_audit_entries",
                "flyway_schema_history",
                "fulfillment_handoff_effects",
                "fulfillment_requests",
                "fulfillment_sku_mappings",
                "fulfillment_step_log",
                "licence_rules",
                "order_cancellation_fences",
                "order_licence_determinations",
                "order_lines",
                "orders",
                "outbox_events",
                "processed_events",
                "reconciliation_events",
                "saga_held_replies",
                "saga_instance",
                "saga_step_log"
        );
    }

    @Test
    void theServiceDeclaresNoEndpointOrController() {
        assertThat(context.getBeansWithAnnotation(RestController.class)).isEmpty();
        assertThat(mappings.getHandlerMethods().values())
                .noneMatch(m -> m.getBeanType().getName().startsWith("com.opencrm.order"));
    }

    @Test
    void sagaListenerAndScheduledSweeperAreDisabledByDefault() {
        assertThat(context.getBeansOfType(QuoteAcceptedSagaListener.class)).isEmpty();
        assertThat(context.getBeansOfType(OrderCommandKafkaListener.class)).isEmpty();
        assertThat(context.getBeansOfType(OrderReplySagaListener.class)).isEmpty();
        assertThat(context.getBeansOfType(ScheduledSagaDeadlineSweeper.class)).isEmpty();
        assertThat(context.getBean(SagaCommandPort.class)).isInstanceOf(OutboxSagaCommandPort.class);
    }
}

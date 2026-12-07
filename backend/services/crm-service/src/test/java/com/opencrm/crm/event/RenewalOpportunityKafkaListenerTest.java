package com.opencrm.crm.event;

import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.RenewalOpportunityCreatedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit + feature-flag gating tests for {@link RenewalOpportunityKafkaListener} (DRG-462 / BC-07-05 Slice 3). */
@Tag("unit")
@ExtendWith(MockitoExtension.class)
@DisplayName("crm RenewalOpportunityKafkaListener (DRG-462)")
class RenewalOpportunityKafkaListenerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Mock RenewalOpportunityDealProcessor processor;

    private RenewalOpportunityKafkaListener listener;

    @BeforeEach
    void setUp() {
        listener = new RenewalOpportunityKafkaListener(objectMapper, processor);
    }

    @Test
    @DisplayName("deserializes valid RenewalOpportunityCreated JSON and dispatches to processor")
    void dispatchesValidEvent() {
        RenewalOpportunityCreatedEvent event = RenewalOpportunityDealProcessorTest.sampleEvent(
                "ro-10", "ctr-10", "C-2026-010", "org-10", "USD");
        when(processor.createRenewalDeal(any())).thenReturn(RenewalOpportunityOutcome.CREATED);

        listener.onRenewalOpportunityCreated(objectMapper.writeValueAsString(event));

        ArgumentCaptor<RenewalOpportunityCreatedEvent> captor =
                ArgumentCaptor.forClass(RenewalOpportunityCreatedEvent.class);
        verify(processor).createRenewalDeal(captor.capture());
        RenewalOpportunityCreatedEvent parsed = captor.getValue();
        assertThat(parsed.renewalOpportunityId()).isEqualTo("ro-10");
        assertThat(parsed.contractId()).isEqualTo("ctr-10");
        assertThat(parsed.contractNumber()).isEqualTo("C-2026-010");
        assertThat(parsed.currentEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(parsed.upliftedArr()).isEqualByComparingTo(new BigDecimal("54000.00"));
        assertThat(parsed.createdAt()).isEqualTo(Instant.parse("2026-11-01T12:00:00Z"));
    }

    @Test
    @DisplayName("blank, malformed JSON, or missing required identifiers throw NonRetryableEventException")
    void rejectsMalformedOrIncompletePayloadsAsNonRetryable() {
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated(null))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated("   "))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated("{not-valid-json"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated("{\"contractId\":\"c-1\",\"currentEndDate\":\"2026-12-31\"}"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated("{\"renewalOpportunityId\":\"ro-1\",\"currentEndDate\":\"2026-12-31\"}"))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listener.onRenewalOpportunityCreated("{\"renewalOpportunityId\":\"ro-1\",\"contractId\":\"c-1\"}"))
                .isInstanceOf(NonRetryableEventException.class);

        verify(processor, never()).createRenewalDeal(any());
    }

    @Test
    @DisplayName("listener bean is absent when opencrm.crm.renewal-opportunity.kafka.enabled is unset or false, and registered when true")
    void featureFlagGatesListenerRegistration() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(ObjectMapper.class, () -> objectMapper)
                .withBean(RenewalOpportunityDealProcessor.class, () -> mock(RenewalOpportunityDealProcessor.class))
                .withUserConfiguration(RenewalOpportunityKafkaListener.class);

        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(RenewalOpportunityKafkaListener.class));
        runner.withPropertyValues("opencrm.crm.renewal-opportunity.kafka.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(RenewalOpportunityKafkaListener.class));
        runner.withPropertyValues("opencrm.crm.renewal-opportunity.kafka.enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(RenewalOpportunityKafkaListener.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("application.yml defaults opencrm.crm.renewal-opportunity.kafka.enabled to false")
    void applicationYmlDefaultsFlagToFalse() throws Exception {
        try (InputStream in = new ClassPathResource("application.yml").getInputStream()) {
            Map<String, Object> doc = (Map<String, Object>) new Yaml().loadAll(in).iterator().next();
            Map<String, Object> opencrm = (Map<String, Object>) doc.get("opencrm");
            Map<String, Object> crm = (Map<String, Object>) opencrm.get("crm");
            Map<String, Object> renewalOpp = (Map<String, Object>) crm.get("renewal-opportunity");
            Map<String, Object> kafka = (Map<String, Object>) renewalOpp.get("kafka");
            assertThat(String.valueOf(kafka.get("enabled")))
                    .isEqualTo("${CRM_RENEWAL_OPPORTUNITY_KAFKA_ENABLED:false}");
        }
    }
}

package com.opencrm.pricing.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaConsumerErrorHandlingAutoConfiguration;
import com.opencrm.common.event.KafkaTopics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.CommonErrorHandler;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * DRG-530 / ADR-018 D1 and D7: pricing-service's first Kafka listener starts with the service's own wiring (no
 * {@code @EnableKafka}, Boot's Kafka auto-configuration) and gets the shared dead-letter error handler. Containers are
 * not auto-started, so no broker is needed.
 */
@Tag("unit")
@DisplayName("DRG-530: pricing-service Kafka listener infrastructure")
class PricingKafkaListenerInfrastructureContextTest {

    @Test
    @DisplayName("the catalog unit consumer subscribes to ProductDefined and ProductRevised, with the DLT error handler")
    void consumerStartsWithServiceKafkaWiring() {
        new ApplicationContextRunner()
                .withBean(PricingProductRepository.class, () -> mock(PricingProductRepository.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(CatalogUnitReplicationConsumer.class)
                .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class,
                        KafkaConsumerErrorHandlingAutoConfiguration.class))
                .withPropertyValues(
                        "spring.kafka.bootstrap-servers=localhost:9092",
                        "spring.kafka.listener.auto-startup=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("kafkaListenerContainerFactory");
                    assertThat(context).hasSingleBean(CommonErrorHandler.class);
                    List<String> topics = context.getBean(KafkaListenerEndpointRegistry.class)
                            .getListenerContainers().stream()
                            .flatMap(container -> Arrays.stream(container.getContainerProperties().getTopics()))
                            .toList();
                    assertThat(topics).containsExactlyInAnyOrder(KafkaTopics.PRODUCT_DEFINED, KafkaTopics.PRODUCT_REVISED);
                });
    }
}

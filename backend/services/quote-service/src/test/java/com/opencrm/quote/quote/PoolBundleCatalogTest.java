package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.*;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PoolBundleCatalogTest {
    @Test void compositionReplacesTheTenantBundleAndChecksTheExactSku() {
        var jdbc = mock(JdbcTemplate.class);
        var catalog = new PoolBundleCatalog(jdbc);
        var consumer = new PoolBundleConsumer(catalog, new ObjectMapper().findAndRegisterModules());
        var record = new ConsumerRecord<>(KafkaTopics.BUNDLE_COMPOSED, 0, 1L, "b", """
                {"tenantId":"A","bundleId":"b","components":[{"sku":"A","catalogVersionId":"v1"}],
                 "composedAt":"2026-01-01T00:00:00Z"}
                """);
        assertThatThrownBy(() -> consumer.composed(record)).isInstanceOf(NonRetryableEventException.class);
        verifyNoInteractions(jdbc);
        record.headers().add(EventHeaders.PRODUCER, "product-service".getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_TYPE, "BundleComposed".getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_VERSION, "1".getBytes(StandardCharsets.UTF_8));
        consumer.composed(record);
        verify(jdbc).update(contains("EXCLUDED.composed_at >"), eq("A"), eq("b"),
                eq(Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"))), eq("[\"A\"]"));
        when(jdbc.queryForObject(contains("jsonb_exists"), eq(Boolean.class), eq("A"), eq("b"), eq("A"))).thenReturn(true);
        assertThat(catalog.contains("A", "b", "A")).isTrue();
        assertThat(catalog.contains("B", "b", "A")).isFalse();
        assertThat(catalog.contains("A", "b", "B")).isFalse();
    }
}

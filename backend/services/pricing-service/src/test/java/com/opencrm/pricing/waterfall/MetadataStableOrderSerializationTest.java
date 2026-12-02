package com.opencrm.pricing.waterfall;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** DRG-943: metadata must serialize in key-sorted order regardless of insertion order. */
class MetadataStableOrderSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static Map<String, Object> ordered(String... keys) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : keys) m.put(k, "v-" + k);
        m.put("nullable", null);
        return m;
    }

    @Test
    void lineResultMetadataIsByteIdenticalAcrossInsertionOrders() throws Exception {
        String a = mapper.writeValueAsString(PricingLineResult.builder()
                .productExternalId("P").metadata(ordered("zeta", "alpha", "mid", "authoritativeProductType")).build());
        String b = mapper.writeValueAsString(PricingLineResult.builder()
                .productExternalId("P").metadata(ordered("authoritativeProductType", "mid", "alpha", "zeta")).build());
        assertThat(a).isEqualTo(b);
        assertThat(a).contains("\"nullable\":null");
        assertThat(a.indexOf("alpha")).isLessThan(a.indexOf("zeta"));
    }

    @Test
    void contextAndLineRequestMetadataAreByteIdenticalAcrossInsertionOrders() throws Exception {
        String a = mapper.writeValueAsString(PricingContext.builder()
                .metadata(ordered("dealType", "churnScore", "b"))
                .lineItems(List.of(PricingLineRequest.builder().metadata(ordered("y", "x", "z")).build())).build());
        String b = mapper.writeValueAsString(PricingContext.builder()
                .metadata(ordered("b", "churnScore", "dealType"))
                .lineItems(List.of(PricingLineRequest.builder().metadata(ordered("z", "x", "y")).build())).build());
        assertThat(a).isEqualTo(b);
    }
}

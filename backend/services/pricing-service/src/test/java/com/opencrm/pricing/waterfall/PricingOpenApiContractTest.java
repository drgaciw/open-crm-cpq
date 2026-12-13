package com.opencrm.pricing.waterfall;

import com.opencrm.pricing.product.ProductType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class PricingOpenApiContractTest {
    private static final Path CONTRACT = Path.of("src/test/resources/contracts/pricing.openapi.json");

    @Test
    void pricingSchemasMatchFrontendInput() throws IOException {
        var mapper = JsonMapper.builder().build();
        var schemas = new TreeMap<>(new ModelConverters().readAll(PricingWaterfallStep.class));
        Schema<?> step = schemas.get("PricingWaterfallStep");
        var fields = step.getProperties();
        var stepTypes = mapper.valueToTree(fields.get("stepType").getEnum());
        assertThat(stepTypes).isEqualTo(mapper.valueToTree(WaterfallStepType.values()));
        step.addRequiredItem("stepType");

        // Swagger cannot infer which unset properties Jackson emits as explicit nulls.
        var sample = PricingWaterfallStep.builder().stepType(WaterfallStepType.PERIOD_SELECTION).build();
        var wire = mapper.valueToTree(sample);
        assertThat(wire.get("stepType").asString()).isEqualTo("PERIOD_SELECTION");
        for (String name : wire.propertyNames()) {
            if (wire.get(name).isNull()) {
                fields.get(name).setNullable(true);
            }
        }
        var components = new TreeMap<String, Object>(schemas);
        components.put("PricingProductType", Map.of("type", "string",
                "enum", mapper.convertValue(ProductType.values(), String[].class)));
        var document = Map.of("openapi", "3.0.3", "info", Map.of("title", "Pricing models", "version", "1"),
                "paths", Map.of(), "components", Map.of("schemas", components));
        var actual = mapper.readTree(Json.mapper().writer()
                .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsString(document));
        if (Boolean.getBoolean("updateFrontendContracts")) {
            Files.createDirectories(CONTRACT.getParent());
            Files.writeString(CONTRACT, actual.toPrettyString() + "\n");
        }
        assertThat(mapper.readTree(Files.readString(CONTRACT)))
                .as("Pricing schema drift. Regenerate with -DupdateFrontendContracts=true").isEqualTo(actual);
    }
}

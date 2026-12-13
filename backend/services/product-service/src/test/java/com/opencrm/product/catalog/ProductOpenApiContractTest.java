package com.opencrm.product.catalog;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class ProductOpenApiContractTest {
    private static final Path CONTRACT = Path.of("src/test/resources/contracts/catalog.openapi.json");

    @Test
    void catalogSchemasMatchFrontendInput() throws IOException {
        var mapper = JsonMapper.builder().build();
        var schemas = new TreeMap<String, Schema<?>>();
        var converters = new ModelConverters();
        var models = List.of(ProductDto.class, PublishedProductDto.class,
                ProductCreateRequest.class, ProductUpdateRequest.class);
        for (var dto : models) {
            converters.readAll(dto).forEach(schemas::put);
        }

        // Keep the four product projections on one enum, checked against actual wire values.
        var productType = schemas.get("ProductDto").getProperties().get("productType");
        var catalogValues = mapper.valueToTree(productType.getEnum());
        assertThat(catalogValues).isEqualTo(mapper.valueToTree(ProductType.values()));
        for (ProductType type : ProductType.values()) {
            var wire = mapper.valueToTree(ProductDto.builder().productType(type).build());
            assertThat(wire.get("productType").asString()).isEqualTo(type.name());
            assertThat(mapper.treeToValue(wire, ProductCreateRequest.class).getProductType()).isEqualTo(type);
            assertThat(mapper.treeToValue(wire, ProductUpdateRequest.class).getProductType()).isEqualTo(type);
        }
        for (var dto : models) {
            var properties = schemas.get(dto.getSimpleName()).getProperties();
            assertThat(properties.get("productType")).isEqualTo(productType);
            properties.put("productType", new Schema<>().$ref("#/components/schemas/CatalogProductType"));
        }
        schemas.put("CatalogProductType", productType);

        var document = Map.of("openapi", "3.0.3", "info", Map.of("title", "Catalog models", "version", "1"),
                "paths", Map.of(), "components", Map.of("schemas", schemas));
        var actual = mapper.readTree(Json.mapper().writer()
                .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsString(document));
        if (Boolean.getBoolean("updateFrontendContracts")) {
            Files.createDirectories(CONTRACT.getParent());
            Files.writeString(CONTRACT, actual.toPrettyString() + "\n");
        }
        assertThat(mapper.readTree(Files.readString(CONTRACT)))
                .as("Catalog schema drift. Regenerate with -DupdateFrontendContracts=true").isEqualTo(actual);
    }
}

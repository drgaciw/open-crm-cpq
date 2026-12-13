package com.opencrm.security.test;

import com.fasterxml.jackson.databind.SerializationFeature;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.jackson.TypeNameResolver;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared test-jar support. Read compiled Spring annotations without starting a database or enabling features. */
public final class FrontendContracts {
    private static final JsonMapper JACKSON = JsonMapper.builder().build();
    private final Map<String, Type> responses = new HashMap<>();
    private final ModelConverters converters = new ModelConverters();
    private final Map<String, Schema> schemas = new TreeMap<>();
    private final Map<String, Map<String, Object>> paths = new TreeMap<>();

    public static void verify(String service, Object... samples) throws Exception {
        verifyResponses(service, Map.of(), samples);
    }

    /** Supply the safe concrete projection when a controller declares a wildcard return type. */
    public static void verifyResponses(String service, Map<String, Type> responses, Object... samples) throws Exception {
        var generator = new FrontendContracts();
        var internal = new FrontendContracts();
        generator.responses.putAll(responses);
        Path classes = Path.of("target/classes");
        try (var files = Files.walk(classes.resolve("com/opencrm"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                String name = classes.relativize(file).toString().replace(java.io.File.separatorChar, '.');
                Class<?> type = Class.forName(name.substring(0, name.length() - 6), false, FrontendContracts.class.getClassLoader());
                if (type.isAnnotationPresent(RestController.class)) {
                    generator.controller(type, false);
                    internal.controller(type, true);
                }
            }
        }
        for (var sample : samples) {
            String name = sample.getClass().getSimpleName();
            assertThat(generator.schemas).containsKey(name);
            snapshot(service + "." + name + ".fixture.json", sample);
        }
        generator.verifyDocument(service, service + ".openapi.json");
        String internalPath = "internal/" + service + ".openapi.json";
        if (!internal.paths.isEmpty()) {
            internal.verifyDocument(service, internalPath);
        } else {
            assertThat(Path.of("../../contracts", internalPath)).doesNotExist();
        }
    }

    private void verifyDocument(String service, String file) throws Exception {
        applyWireTypes();
        assertThat(paths).as(service).isNotEmpty();
        var document = Map.of("openapi", "3.0.3", "info", Map.of("title", service, "version", "1"),
                "paths", paths, "components", Map.of("schemas", schemas));
        var json = Json.mapper().writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(document);
        snapshot(file, JACKSON.readTree(json));
    }

    public static void snapshot(String name, Object payload) throws Exception {
        Path path = Path.of("../../contracts", name);
        var wire = JACKSON.readTree(JACKSON.writeValueAsString(payload));
        if (Boolean.getBoolean("updateFrontendContracts")) {
            Files.createDirectories(path.getParent());
            Files.writeString(path, wire.toPrettyString().replace("\r\n", "\n") + "\n");
        }
        assertThat(Files.isRegularFile(path) && JACKSON.readTree(Files.readString(path)).equals(wire))
                .as("Contract drift: %s. Regenerate with -DupdateFrontendContracts=true and review the diff.", name).isTrue();
    }

    // Record nested DTO classes while Swagger resolves the actual generic method signatures.
    private final Map<String, Class<?>> models = new TreeMap<>();

    private FrontendContracts() {
        // Nested request and result records often share a simple name, e.g. Component.
        // Resolve their enclosing class before Swagger builds refs, including generic wrappers.
        converters.addConverter(new ModelResolver(Json.mapper(), new TypeNameResolver() {
            @Override
            protected String getNameOfClass(Class<?> type) {
                if (type.isMemberClass() && type.getName().startsWith("com.opencrm.")) {
                    return getNameOfClass(type.getEnclosingClass()) + type.getSimpleName();
                }
                return super.getNameOfClass(type);
            }
        }));
        converters.addConverter((type, context, chain) -> {
            if (!chain.hasNext()) return null;
            var resolved = chain.next().resolve(type, context, chain);
            var raw = Json.mapper().constructType(type.getType()).getRawClass();
            if (resolved != null && raw.getName().startsWith("com.opencrm.") && !raw.isEnum()) {
                requireWireType(raw);
                String ref = resolved.get$ref();
                String name = ref == null ? resolved.getName() : ref.substring(ref.lastIndexOf('/') + 1);
                if (name != null) {
                    var existing = models.putIfAbsent(name, raw);
                    if (existing != null && existing != raw) {
                        throw new IllegalStateException("Ambiguous schema " + name + " for " + existing + " and " + raw);
                    }
                }
            }
            return resolved;
        });
    }

    // ADR-006 applies to nested collections and generic response envelopes too.
    // Avoid loading JPA in services which exclude the persistence starter.
    static void requireWireType(Class<?> type) {
        for (var annotation : type.getDeclaredAnnotations()) {
            if (annotation.annotationType().getName().equals("jakarta.persistence.Entity")) {
                throw new IllegalStateException("ADR-006 persistence entity in API schema: " + type.getName());
            }
        }
    }

    // Swagger Core does not distinguish Jackson's omission of null from an explicit JSON null.
    // Keep primitives and Jakarta-required fields non-null and respect field-level overrides.
    @SuppressWarnings("unchecked")
    private void applyWireTypes() {
        for (var entry : models.entrySet()) {
            var schema = schemas.get(entry.getKey());
            if (schema == null || schema.getProperties() == null) continue;
            Class<?> type = entry.getValue();
            var include = type.getAnnotation(com.fasterxml.jackson.annotation.JsonInclude.class);
            Map<String, Schema> properties = schema.getProperties();
            for (var field : type.getDeclaredFields()) {
                String name = field.getName();
                var property = properties.get(name);
                if (property == null || Modifier.isStatic(field.getModifiers())) continue;
                if (field.getType().isEnum() && property.getEnum() != null) {
                    assertThat(JACKSON.valueToTree(property.getEnum()).toString())
                            .as("%s.%s", type, name).isEqualTo(JACKSON.valueToTree(field.getType().getEnumConstants()).toString());
                }
                if (field.getGenericType() instanceof ParameterizedType map && map.getRawType() == Map.class
                        && map.getActualTypeArguments()[1] == Object.class) property.setAdditionalProperties(true);
                if (type == com.opencrm.common.dto.ApiResponse.class && Set.of("success", "timestamp").contains(name)) {
                    schema.addRequiredItem(name);
                }
                var override = field.getAnnotation(com.fasterxml.jackson.annotation.JsonInclude.class);
                var rule = override == null ? include : override;
                if (field.getType().isPrimitive() || schema.getRequired() != null && schema.getRequired().contains(name)
                        || rule != null && rule.value() != com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS) continue;
                if (property.get$ref() != null) {
                    var wrapper = new Schema<>().type("object").nullable(true);
                    wrapper.addAllOfItem(property);
                    properties.put(name, wrapper);
                } else {
                    property.setNullable(true);
                    if (property.getEnum() != null && !property.getEnum().contains(null)) {
                        var values = new ArrayList<>(property.getEnum());
                        values.add(null);
                        property.setEnum(values);
                    }
                }
            }
        }
    }

    private void controller(Class<?> owner, boolean internal) {
        var root = AnnotatedElementUtils.findMergedAnnotation(owner, RequestMapping.class);
        for (var method : Arrays.stream(owner.getDeclaredMethods()).sorted(Comparator.comparing(Method::toString)).toList()) {
            var mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
            if (mapping == null) continue;
            for (String base : routes(root)) for (String suffix : routes(mapping)) {
                String path = (base + "/" + suffix).replaceAll("/+", "/").replaceFirst("/$", "");
                // Authorization already has its own internal-only document. Keep newly discovered
                // service-only DTOs separate from the Angular contract generation inputs.
                if (!path.startsWith("/api/") && !path.startsWith("/internal/v1/")) continue;
                boolean serviceOnly = path.startsWith("/internal/v1/") && !path.startsWith("/internal/v1/authorization/");
                if (serviceOnly != internal) continue;
                for (var verb : mapping.method()) {
                    var methods = paths.computeIfAbsent(path, ignored -> new TreeMap<>());
                    String key = verb.name().toLowerCase(Locale.ROOT);
                    var operation = operation(method, mapping);
                    if (mapping.params().length > 0) {
                        // Spring dispatches GET assets?asOf to a different handler.
                        methods.put("x-" + key + "-" + String.join("-", mapping.params()), operation);
                    } else {
                        assertThat(methods.put(key, operation)).as("%s %s", key, path).isNull();
                    }
                }
            }
        }
    }

    private static String[] routes(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? new String[]{""} : mapping.path();
    }

    private Map<String, Object> operation(Method method, RequestMapping mapping) {
        Map<String, Object> result = new TreeMap<>();
        result.put("operationId", method.getDeclaringClass().getSimpleName() + "_" + method.getName());
        var parameters = new ArrayList<Map<String, Object>>();
        for (var p : method.getParameters()) {
            var body = p.getAnnotation(RequestBody.class);
            var path = AnnotatedElementUtils.findMergedAnnotation(p, PathVariable.class);
            var query = AnnotatedElementUtils.findMergedAnnotation(p, RequestParam.class);
            var header = AnnotatedElementUtils.findMergedAnnotation(p, RequestHeader.class);
            if (body != null) {
                result.put("requestBody", Map.of("required", body.required(), "content", content(mapping.consumes(), p.getParameterizedType())));
            } else if (path != null || query != null || header != null) {
                String name = path != null ? path.name() : query != null ? query.name() : header.name();
                String fallback = query != null ? query.defaultValue() : header != null ? header.defaultValue() : ValueConstants.DEFAULT_NONE;
                boolean required = path != null || (query != null ? query.required() : header.required())
                        && ValueConstants.DEFAULT_NONE.equals(fallback) && p.getType() != Optional.class;
                var value = schema(p.getParameterizedType());
                if (!ValueConstants.DEFAULT_NONE.equals(fallback)) value.setDefault(fallback);
                parameters.add(Map.of("name", name.isEmpty() ? p.getName() : name, "in", path != null ? "path" : query != null ? "query" : "header",
                        "required", required, "schema", value));
            } else if (p.getType().getName().equals("org.springframework.data.domain.Pageable")) {
                for (var name : List.of("page", "size", "sort")) {
                    parameters.add(Map.of("name", name, "in", "query", "required", false,
                            "schema", schema(name.equals("sort") ? String.class : Integer.class)));
                }
            }
        }
        if (!parameters.isEmpty()) result.put("parameters", parameters);
        var status = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
        Type output = responses.getOrDefault(result.get("operationId"), method.getGenericReturnType());
        if (output instanceof ParameterizedType wrapper && (wrapper.getRawType() == ResponseEntity.class
                || method.getReturnType().getName().equals("reactor.core.publisher.Flux"))) {
            output = wrapper.getActualTypeArguments()[0];
        }
        boolean empty = output == void.class || output == Void.class;
        int code = status != null ? status.code().value() : empty && method.getReturnType() == ResponseEntity.class ? 204 : 200;
        Map<String, Object> response = new TreeMap<>();
        response.put("description", "Success");
        if (!empty) response.put("content", content(mapping.produces(), output));
        result.put("responses", Map.of(Integer.toString(code), response));
        return result;
    }

    private Map<String, Object> content(String[] media, Type type) {
        Map<String, Object> content = new TreeMap<>();
        boolean binary = type == byte[].class;
        Object value = binary ? Map.of("type", "string", "format", "binary") : schema(type);
        if (media.length == 0) media = new String[]{binary ? "application/octet-stream" : "application/json"};
        for (String mime : media) content.put(mime, Map.of("schema", value));
        return content;
    }

    private Schema<?> schema(Type type) {
        var resolved = converters.resolveAsResolvedSchema(new AnnotatedType(type).resolveAsRef(true));
        schemas.putAll(resolved.referencedSchemas);
        return Objects.requireNonNull(resolved.schema, type.toString());
    }
}

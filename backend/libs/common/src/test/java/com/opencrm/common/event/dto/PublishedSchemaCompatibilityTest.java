package com.opencrm.common.event.dto;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.EventContractRegistry.EventContract;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-302 / BC-00-04: the registered wire schema of every PUBLISHED event contract (ADR-018 D5).
 *
 * <p>{@code event-contracts/published-schemas.txt} is the schema registry for the published language: one line per
 * JSON property, {@code <eventType>@v<eventVersion> <type>.<property>: <java type>}, covering the payload class and
 * every published-language type reachable from it. Within one {@code eventVersion} the schema may only grow:
 * <ul>
 *   <li>a property removed, renamed or retyped is a breaking change and fails here; it needs a new
 *       {@code eventVersion} and a dual-publish window;</li>
 *   <li>a property added is non-breaking, but it fails here until the line is added to the registered schema;</li>
 *   <li>a PUBLISHED contract with no registered schema fails here.</li>
 * </ul>
 *
 * <p>To print the current schema for review, run with {@code -Devent.schema.print=true}; to rewrite the file after an
 * additive change or a new contract, run with {@code -Devent.schema.write=<path to the resource file>}.
 */
@DisplayName("DRG-302: published event schemas evolve backward-compatibly within a version")
class PublishedSchemaCompatibilityTest {

    private static final String REGISTERED_SCHEMAS = "/event-contracts/published-schemas.txt";
    private static final String PAYLOAD_PACKAGE = "com.opencrm.common.event";

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    @DisplayName("no registered property of a published contract is removed, renamed or retyped within its version")
    void registeredPropertiesAreNotBroken() throws IOException {
        Set<String> current = currentSchema();
        Set<String> registered = registeredSchema();
        Set<String> publishedKeys = contractKeys();

        List<String> broken = new ArrayList<>();
        for (String line : registered) {
            if (publishedKeys.contains(keyOf(line)) && !current.contains(line)) {
                broken.add(line);
            }
        }
        assertThat(broken)
                .as("breaking change within a version: these registered properties are gone or retyped. "
                        + "Publish a new eventVersion with a dual-publish window instead (ADR-018 D5)")
                .isEmpty();
    }

    @Test
    @DisplayName("every published contract and every property it carries is registered")
    void everyPublishedPropertyIsRegistered() throws IOException {
        Set<String> current = currentSchema();
        Set<String> registered = registeredSchema();

        Set<String> unregistered = new TreeSet<>(current);
        unregistered.removeAll(registered);
        assertThat(unregistered)
                .as("unregistered schema: add these lines to src/test/resources" + REGISTERED_SCHEMAS
                        + " (an added property is non-breaking; a new contract needs its whole schema)")
                .isEmpty();
    }

    @Test
    @DisplayName("the registered schema names no contract that is not PUBLISHED")
    void registeredSchemaHasNoStaleContracts() throws IOException {
        Set<String> publishedKeys = contractKeys();
        Set<String> stale = new TreeSet<>();
        for (String line : registeredSchema()) {
            if (!publishedKeys.contains(keyOf(line))) {
                stale.add(keyOf(line));
            }
        }
        assertThat(stale)
                .as("registered schemas for contracts that are not PUBLISHED in EventContractRegistry")
                .isEmpty();
    }

    /** The current schema of every PUBLISHED contract, in the registered-schema line format. */
    static Set<String> currentSchema() throws IOException {
        Set<String> lines = new TreeSet<>();
        for (EventContract contract : EventContractRegistry.all()) {
            if (!contract.isPublished()) {
                continue;
            }
            String key = key(contract);
            for (Class<?> type : reachableTypes(contract.payloadClass())) {
                BeanDescription description = MAPPER.getSerializationConfig().introspect(MAPPER.constructType(type));
                for (BeanPropertyDefinition property : description.findProperties()) {
                    if (!property.couldSerialize()) {
                        continue;
                    }
                    JavaType propertyType = property.getPrimaryType();
                    lines.add(key + " " + type.getSimpleName() + "." + property.getName() + ": "
                            + (propertyType == null ? "?" : propertyType.toCanonical()));
                }
            }
        }
        String print = System.getProperty("event.schema.print");
        if (Boolean.parseBoolean(print)) {
            lines.forEach(System.out::println);
        }
        String write = System.getProperty("event.schema.write");
        if (write != null && !write.isBlank()) {
            Files.write(Path.of(write), lines, StandardCharsets.UTF_8);
        }
        return lines;
    }

    private static Set<String> registeredSchema() throws IOException {
        try (InputStream in = PublishedSchemaCompatibilityTest.class.getResourceAsStream(REGISTERED_SCHEMAS)) {
            assertThat(in).as("registered schema resource " + REGISTERED_SCHEMAS).isNotNull();
            Set<String> lines = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String trimmed = line.strip();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    lines.add(trimmed);
                }
            }
            return lines;
        }
    }

    private static Set<String> contractKeys() {
        Set<String> keys = new TreeSet<>();
        EventContractRegistry.all().stream().filter(eventContract -> eventContract.isPublished()).forEach(c -> keys.add(key(c)));
        return keys;
    }

    private static String key(EventContract contract) {
        return contract.eventType() + "@v" + contract.eventVersion();
    }

    private static String keyOf(String line) {
        return line.substring(0, line.indexOf(' '));
    }

    /** The payload class plus every published-language type reachable through its serialized properties. */
    private static Set<Class<?>> reachableTypes(Class<?> root) {
        Set<Class<?>> seen = new LinkedHashSet<>();
        Deque<Class<?>> todo = new ArrayDeque<>();
        todo.add(root);
        while (!todo.isEmpty()) {
            Class<?> type = todo.poll();
            if (!seen.add(type)) {
                continue;
            }
            BeanDescription description = MAPPER.getSerializationConfig().introspect(MAPPER.constructType(type));
            for (BeanPropertyDefinition property : description.findProperties()) {
                JavaType propertyType = property.getPrimaryType();
                if (propertyType != null) {
                    collect(propertyType, todo);
                }
            }
        }
        return seen;
    }

    private static void collect(JavaType type, Deque<Class<?>> todo) {
        Class<?> raw = type.getRawClass();
        if (raw.getPackageName().startsWith(PAYLOAD_PACKAGE) && !raw.isEnum()) {
            todo.add(raw);
        }
        for (int i = 0; i < type.containedTypeCount(); i++) {
            collect(type.containedType(i), todo);
        }
    }
}

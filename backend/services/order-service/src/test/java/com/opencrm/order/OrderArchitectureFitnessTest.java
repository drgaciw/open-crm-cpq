package com.opencrm.order;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ADR-024 architectural fitness functions:
 * <ul>
 *   <li>No production type matching {@code ^Order($|[A-Z])} exists outside {@code backend/services/order-service}
 *       and {@code backend/libs/common/.../event/dto} (pre-existing {@code OrderedAssetHistoryReplay} in
 *       {@code contract-asset-management} does not match {@code ^Order($|[A-Z])}).</li>
 *   <li>{@code order-service} makes zero synchronous HTTP calls to other services (ADR-017, ADR-024 D-04).</li>
 * </ul>
 */
@DisplayName("ADR-024: Order* placement and zero synchronous HTTP client fitness functions")
class OrderArchitectureFitnessTest {

    private static final Pattern ORDER_TYPE_NAME = Pattern.compile("^Order($|[A-Z])");

    @Test
    @DisplayName("no production type matching ^Order($|[A-Z]) exists outside order-service and libs/common event DTOs")
    void orderTypesLiveOnlyInOrderServiceAndCommonEventDtos() throws IOException {
        assertThat(ORDER_TYPE_NAME.matcher("OrderedAssetHistoryReplay").find())
                .as("OrderedAssetHistoryReplay is not an Order aggregate type")
                .isFalse();
        assertThat(ORDER_TYPE_NAME.matcher("Order").find()).isTrue();
        assertThat(ORDER_TYPE_NAME.matcher("OrderLine").find()).isTrue();
        assertThat(ORDER_TYPE_NAME.matcher("OrderSubmittedEvent").find()).isTrue();

        Path backendDir = locateBackendDir();
        List<String> violations = new ArrayList<>();
        List<String> allowedOrderServiceTypes = new ArrayList<>();
        List<String> allowedCommonDtoTypes = new ArrayList<>();

        for (String root : List.of("services", "libs")) {
            Path rootDir = backendDir.resolve(root);
            if (!Files.isDirectory(rootDir)) {
                continue;
            }
            try (Stream<Path> modules = Files.list(rootDir)) {
                for (Path moduleDir : modules.filter(Files::isDirectory).sorted().toList()) {
                    Path mainJava = moduleDir.resolve("src/main/java");
                    if (!Files.isDirectory(mainJava)) {
                        continue;
                    }
                    try (Stream<Path> files = Files.walk(mainJava)) {
                        for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                            String fileName = file.getFileName().toString();
                            String simpleName = fileName.substring(0, fileName.length() - ".java".length());
                            if (!ORDER_TYPE_NAME.matcher(simpleName).find()) {
                                continue;
                            }
                            String relative = backendDir.relativize(file).toString().replace('\\', '/');
                            if (relative.startsWith("services/order-service/src/main/java/")) {
                                allowedOrderServiceTypes.add(simpleName);
                            } else if (relative.startsWith(
                                    "libs/common/src/main/java/com/opencrm/common/event/dto/")) {
                                allowedCommonDtoTypes.add(simpleName);
                            } else {
                                violations.add(relative);
                            }
                        }
                    }
                }
            }
        }

        assertThat(allowedOrderServiceTypes).contains("Order", "OrderLine", "OrderEventPublisher");
        assertThat(allowedCommonDtoTypes).contains(
                "OrderSubmittedEvent",
                "OrderSubmissionRejectedEvent",
                "OrderCancelledEvent",
                "OrderCancellationRejectedEvent");
        assertThat(violations)
                .as("ADR-024: Order* production types are forbidden outside order-service and libs/common event DTOs")
                .isEmpty();
    }

    @Test
    @DisplayName("order-service production sources declare zero synchronous HTTP clients (ADR-017, ADR-024 D-04)")
    void orderServiceDeclaresNoSynchronousHttpClients() throws IOException {
        Path mainJava = locateBackendDir().resolve("services/order-service/src/main/java");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(mainJava)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                if (source.contains("RestClient")
                        || source.contains("WebClient")
                        || source.contains("RestTemplate")
                        || source.contains("FeignClient")) {
                    offenders.add(mainJava.relativize(file).toString());
                }
            }
        }
        assertThat(offenders).isEmpty();
    }

    private static Path locateBackendDir() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isDirectory(dir.resolve("services")) && Files.isDirectory(dir.resolve("libs"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("backend directory not found above " + Path.of("").toAbsolutePath());
    }
}

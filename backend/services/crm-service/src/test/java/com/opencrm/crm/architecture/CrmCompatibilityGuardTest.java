package com.opencrm.crm.architecture;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.MergedAnnotations.SearchStrategy;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.util.ClassUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Refactoring inside crm-service must not change transaction or authorization annotations on existing classes, or the
 * content of an existing migration. Both baselines are from {@code dfbe3c24} and are edited by hand, never regenerated.
 *
 * <p>Discovery: every compiled class under {@code com.opencrm.crm} is loaded without initialization, and each class and
 * declared method is searched for direct annotations and the annotations those are composed of. Only attributes that
 * differ from their default are recorded. Methods without a guarded annotation are not recorded. Inherited annotations
 * are seen on the type that declares them. Annotations from other packages, and rules applied in code, are not seen.
 *
 * <p>Every class at the baseline is listed, so one that gains an annotation fails. A class not listed is new: its
 * annotations are printed for review. New migrations pass; {@code scripts/ci/check-flyway-order.sh} checks their order.
 * A new class may not start or suspend a transaction of its own: only REQUIRED, MANDATORY and SUPPORTS are allowed.
 *
 * <p>Migrations are hashed with CRLF read as LF, so a checkout that converts line endings passes. Any other byte change
 * fails, including a lone CR.
 *
 * <p>crm-service authorizes in code, with no authorization annotations, so this does not prove authorization behavior.
 */
class CrmCompatibilityGuardTest {

    private static final String BASELINE = "/architecture/compatibility/";
    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    private static final List<String> JOINING = List.of("REQUIRED", "MANDATORY", "SUPPORTS");
    private static final Pattern PROPAGATION = Pattern.compile(
            "@(?:org\\.springframework\\.transaction\\.annotation\\.Transactional\\(.*?\\bpropagation"
                    + "|jakarta\\.transaction\\.Transactional\\(.*?\\bvalue)=(\\w+)");
    private static final List<String> GUARDED_PREFIXES = List.of(
            "org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional",
            "org.springframework.transaction.event.TransactionalEventListener",
            "org.springframework.security.access.",
            "org.springframework.security.config.annotation.method.",
            "jakarta.annotation.security.");

    @Test
    void existingClassesKeepTheirTransactionAndAuthorizationAnnotations() throws Exception {
        SortedMap<String, SortedSet<String>> expected = new TreeMap<>();
        for (String line : lines("annotations.txt")) {
            String[] parts = line.split(" \\| ", 2);
            SortedSet<String> entries = expected.computeIfAbsent(parts[0], ignored -> new TreeSet<>());
            if (parts.length == 2) {
                entries.add(parts[1]);
            }
        }
        SortedMap<String, SortedSet<String>> actual = scan();

        SortedSet<String> problems = new TreeSet<>();
        expected.forEach((type, entries) -> {
            SortedSet<String> found = actual.get(type);
            if (found == null) {
                if (!entries.isEmpty()) {
                    problems.add(type + " is gone");
                }
                return;
            }
            entries.stream().filter(entry -> !found.contains(entry))
                    .forEach(entry -> problems.add(type + " lost or changed: " + entry));
            found.stream().filter(entry -> !entries.contains(entry))
                    .forEach(entry -> problems.add(type + " gained or changed: " + entry));
        });
        actual.forEach((type, entries) -> {
            if (!expected.containsKey(type)) {
                entries.forEach(entry -> {
                    System.out.println("New class, review: " + type + " | " + entry);
                    if (!joinsTheCallersTransaction(entry)) {
                        problems.add(type + " may not start or suspend a transaction: " + entry);
                    }
                });
            }
        });
        assertThat(expected).as("baseline").isNotEmpty();
        assertThat(problems).isEmpty();
    }

    @Test
    void existingMigrationsAreUnchangedExceptForCrlf() throws Exception {
        SortedMap<String, String> expected = new TreeMap<>();
        for (String line : lines("migrations.sha256")) {
            String[] parts = line.split("  ", 2);
            expected.put(parts[1], parts[0]);
        }
        SortedMap<String, String> actual = new TreeMap<>();
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            for (Path file : files.toList()) {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(crlfToLf(Files.readAllBytes(file)));
                actual.put(file.getFileName().toString(), HexFormat.of().formatHex(digest));
            }
        }
        assertThat(expected).as("baseline").isNotEmpty();
        assertThat(actual).containsAllEntriesOf(expected);
    }

    /** Spring names the attribute propagation, Jakarta value; both default to REQUIRED, which is not recorded. */
    private static boolean joinsTheCallersTransaction(String entry) {
        Matcher declared = PROPAGATION.matcher(entry);
        return !declared.find() || JOINING.contains(declared.group(1));
    }

    private static byte[] crlfToLf(byte[] bytes) {
        // ISO-8859-1 maps every byte to one character and back, so nothing else changes.
        return new String(bytes, StandardCharsets.ISO_8859_1).replace("\r\n", "\n")
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private static SortedMap<String, SortedSet<String>> scan() throws Exception {
        ClassLoader loader = CrmCompatibilityGuardTest.class.getClassLoader();
        Path main = Path.of("target/classes").toAbsolutePath();
        SortedMap<String, SortedSet<String>> found = new TreeMap<>();
        for (Resource resource : new PathMatchingResourcePatternResolver(loader)
                .getResources("file:" + main + "/com/opencrm/crm/**/*.class")) {
            Path file = resource.getFile().toPath();
            String type = main.relativize(file).toString().replace(File.separatorChar, '.')
                    .replaceAll("\\.class$", "");
            Class<?> loaded = ClassUtils.forName(type, loader);
            SortedSet<String> entries = found.computeIfAbsent(type, ignored -> new TreeSet<>());
            entries.addAll(guarded("class", loaded));
            for (Method method : loaded.getDeclaredMethods()) {
                if (!method.isSynthetic()) {
                    String parameters = Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName)
                            .collect(Collectors.joining(","));
                    entries.addAll(guarded(method.getName() + "(" + parameters + ")", method));
                }
            }
        }
        return found;
    }

    private static List<String> guarded(String where, AnnotatedElement element) {
        List<String> entries = new ArrayList<>();
        MergedAnnotations.from(element, SearchStrategy.DIRECT).stream()
                .filter(annotation -> GUARDED_PREFIXES.stream().anyMatch(annotation.getType().getName()::startsWith))
                .forEach(annotation -> entries.add(where + " @" + annotation.getType().getName() + attributes(annotation)));
        return entries;
    }

    private static String attributes(MergedAnnotation<?> annotation) {
        Map<String, Object> sorted = new TreeMap<>(annotation.asMap());
        sorted.keySet().removeIf(annotation::hasDefaultValue);
        return sorted.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + text(entry.getValue()))
                .collect(Collectors.joining(", ", "(", ")"));
    }

    private static String text(Object value) {
        if (value != null && value.getClass().isArray()) {
            List<String> items = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) {
                items.add(text(Array.get(value, i)));
            }
            return items.toString();
        }
        return value instanceof Class<?> type ? type.getName() : String.valueOf(value);
    }

    private static List<String> lines(String name) throws IOException {
        try (InputStream in = CrmCompatibilityGuardTest.class.getResourceAsStream(BASELINE + name)) {
            assertThat(in).as(name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        }
    }
}

package com.opencrm.crm.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import jakarta.persistence.Entity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmModuleDirectionTest {

    private static final String CRM_PACKAGE = "com.opencrm.crm";
    private static final String OUTBOX_BRIDGE = CRM_PACKAGE + ".outbox.CrmDomainEvents";

    @ArchTest
    static void crm_production_types_have_an_owner(JavaClasses classes) {
        var unownedTypes = StreamSupport.stream(classes.spliterator(), false)
                .filter(type -> CrmModule.of(type) == null && !isOutbox(type))
                .map(JavaClass::getName)
                .sorted()
                .toList();

        assertThat(unownedTypes).as("CRM production types without a module owner").isEmpty();
    }

    @ArchTest
    static void modules_respect_dependency_direction(JavaClasses classes) throws IOException {
        var violations = dependencies(classes)
                .filter(dependency -> violatesDirection(dependency.getOriginClass(), dependency.getTargetClass()))
                .toList();

        for (CrmModule module : CrmModule.values()) {
            var edges = violations.stream()
                    .filter(dependency -> CrmModule.of(dependency.getOriginClass()) == module)
                    .map(CrmModuleDirectionTest::edge)
                    .distinct()
                    .toList();
            String source = module.name().toLowerCase(Locale.ROOT);
            var baseline = switch (module) {
                case ACCOUNTS, PIPELINE -> baseline("direction", source);
                default -> List.<String>of();
            };
            assertMatchesBaseline("dependency direction", source, edges, baseline);
        }

        var outboxEdges = violations.stream()
                .filter(dependency -> CrmModule.of(dependency.getOriginClass()) == null)
                .map(CrmModuleDirectionTest::edge)
                .distinct()
                .toList();
        assertMatchesBaseline("dependency direction", "outbox or unowned", outboxEdges, baseline("direction", "outbox"));
    }

    @ArchTest
    static void shared_code_does_not_depend_on_domain(JavaClasses classes) throws IOException {
        var violations = dependencies(classes)
                .filter(dependency -> isDomain(dependency.getTargetClass()))
                .filter(dependency -> CrmModule.of(dependency.getOriginClass()) == CrmModule.KERNEL
                        || isOutbox(dependency.getOriginClass()))
                .map(CrmModuleDirectionTest::edge)
                .distinct()
                .toList();

        assertMatchesBaseline("shared code dependencies", "kernel and outbox", violations, baseline("shared", "outbox"));
    }

    @ArchTest
    static void modules_do_not_call_foreign_entity_setters(JavaClasses classes) throws IOException {
        var violations = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(CrmModuleDirectionTest::isForeignSetter)
                .toList();

        for (CrmModule module : CrmModule.values()) {
            var calls = violations.stream()
                    .filter(call -> CrmModule.of(call.getOriginOwner()) == module)
                    .map(CrmModuleDirectionTest::setter)
                    .toList();
            String source = module.name().toLowerCase(Locale.ROOT);
            var baseline = switch (module) {
                case ACCOUNTS, RECORDS -> baseline("setters", source);
                default -> List.<String>of();
            };
            assertMatchesBaseline("foreign entity setter calls", source, calls, baseline);
        }
        var unownedCalls = violations.stream()
                .filter(call -> CrmModule.of(call.getOriginOwner()) == null)
                .map(CrmModuleDirectionTest::setter)
                .toList();
        assertMatchesBaseline("foreign entity setter calls", "outbox or unowned", unownedCalls, List.of());
    }

    private static Stream<Dependency> dependencies(JavaClasses classes) {
        return StreamSupport.stream(classes.spliterator(), false)
                .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> isCrm(dependency.getTargetClass()));
    }

    private static boolean violatesDirection(JavaClass origin, JavaClass target) {
        CrmModule sourceModule = CrmModule.of(origin);
        CrmModule targetModule = CrmModule.of(target);
        if (sourceModule == null || targetModule == null) {
            return !isOutbox(origin) || !isOutbox(target);
        }
        if (sourceModule == targetModule) {
            return false;
        }
        return switch (sourceModule) {
            case KERNEL -> true;
            case ACCOUNTS -> targetModule != CrmModule.KERNEL;
            case PIPELINE -> !Set.of(CrmModule.KERNEL, CrmModule.ACCOUNTS).contains(targetModule);
            case ENGAGEMENT, GUIDANCE, RECORDS ->
                    !Set.of(CrmModule.KERNEL, CrmModule.ACCOUNTS, CrmModule.PIPELINE).contains(targetModule);
        };
    }

    private static boolean isForeignSetter(JavaMethodCall call) {
        return isDomain(call.getTargetOwner())
                && CrmModule.of(call.getOriginOwner()) != CrmModule.of(call.getTargetOwner())
                && call.getTargetOwner().isAnnotatedWith(Entity.class)
                && call.getTarget().getRawParameterTypes().size() == 1
                && call.getName().matches("set[A-Z].*");
    }

    private static boolean isDomain(JavaClass type) {
        CrmModule module = CrmModule.of(type);
        return module != null && module != CrmModule.KERNEL;
    }

    private static boolean isCrm(JavaClass type) {
        return type.getPackageName().equals(CRM_PACKAGE) || type.getPackageName().startsWith(CRM_PACKAGE + ".");
    }

    private static boolean isOutbox(JavaClass type) {
        return type.getName().equals(OUTBOX_BRIDGE);
    }

    private static String edge(Dependency dependency) {
        return dependency.getOriginClass().getName() + " -> " + dependency.getTargetClass().getName();
    }

    private static String setter(JavaMethodCall call) {
        return call.getOrigin().getFullName() + " -> " + call.getTarget().getFullName();
    }

    private static List<String> baseline(String rule, String source) throws IOException {
        String resource = "/architecture/" + rule + "/" + source + ".txt";
        var contents = CrmModuleDirectionTest.class.getResourceAsStream(resource);
        if (contents == null) {
            throw new AssertionError("Missing CRM architecture baseline " + resource);
        }
        try (var reader = new BufferedReader(new InputStreamReader(contents, StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .toList();
        }
    }

    private static void assertMatchesBaseline(String rule, String source, List<String> violations, List<String> baseline) {
        assertThat(violations)
                .as("%s for %s", rule, source)
                .containsExactlyInAnyOrderElementsOf(baseline);
    }
}

package com.opencrm.crm.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.stereotype.Repository;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmModuleRepositoryBoundaryTest {

    @ArchTest
    static void modules_use_other_modules_through_their_interfaces(JavaClasses classes) throws IOException {
        Map<CrmModule, Set<String>> baseline = loadBaselines();
        var violations = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(consumer -> consumer.getDirectDependenciesFromSelf().stream())
                .filter(CrmModuleRepositoryBoundaryTest::crossesRepositoryBoundary)
                .filter(dependency -> !baseline.getOrDefault(CrmModule.of(dependency.getOriginClass()), Set.of())
                        .contains(describe(dependency)))
                .map(CrmModuleRepositoryBoundaryTest::describe)
                .distinct()
                .sorted()
                .toList();

        assertThat(violations)
                .as("CRM classes must use the owning module's interface instead of its repository")
                .isEmpty();
    }

    @ArchTest
    static void modules_declare_repositories_only_for_their_own_entities(JavaClasses classes) throws IOException {
        Set<String> baseline = loadBaseline("/architecture/repositories/foreign-entities.txt");
        var violations = StreamSupport.stream(classes.spliterator(), false)
                .filter(CrmModuleRepositoryBoundaryTest::isRepository)
                .map(CrmModuleRepositoryBoundaryTest::foreignEntityUse)
                .filter(Objects::nonNull)
                .filter(use -> !baseline.contains(use))
                .sorted()
                .toList();

        assertThat(violations)
                .as("CRM repositories must be declared in the module that owns their domain type")
                .isEmpty();
    }

    private static String foreignEntityUse(JavaClass repository) {
        Class<?> repositoryType = repository.reflect();
        RepositoryDefinition definition = AnnotatedElementUtils.findMergedAnnotation(
                repositoryType, RepositoryDefinition.class);
        Class<?> domainType = definition != null ? definition.domainClass()
                : ResolvableType.forClass(repositoryType).as(org.springframework.data.repository.Repository.class)
                        .getGeneric(0).resolve();
        if (domainType == null) {
            return null;
        }
        CrmModule owner = CrmModule.ofPackage(domainType.getPackageName());
        return owner != null && owner != CrmModule.of(repository)
                ? repository.getName() + " -> " + domainType.getName() : null;
    }

    private static boolean crossesRepositoryBoundary(Dependency dependency) {
        JavaClass target = dependency.getTargetClass();
        CrmModule owner = CrmModule.of(target);
        return owner != null && owner != CrmModule.of(dependency.getOriginClass()) && isRepository(target);
    }

    private static boolean isRepository(JavaClass type) {
        return type.isAssignableTo(org.springframework.data.repository.Repository.class)
                || type.isAnnotatedWith(RepositoryDefinition.class)
                || type.isMetaAnnotatedWith(RepositoryDefinition.class)
                || type.isAnnotatedWith(Repository.class)
                || type.isMetaAnnotatedWith(Repository.class);
    }

    private static String describe(Dependency dependency) {
        return dependency.getOriginClass().getName() + " -> " + dependency.getTargetClass().getName();
    }

    private static Map<CrmModule, Set<String>> loadBaselines() throws IOException {
        var baseline = new EnumMap<CrmModule, Set<String>>(CrmModule.class);
        for (CrmModule module : CrmModule.values()) {
            if (module != CrmModule.KERNEL) {
                String resource = "/architecture/repositories/" + module.name().toLowerCase(Locale.ROOT) + ".txt";
                baseline.put(module, loadBaseline(resource));
            }
        }
        return baseline;
    }

    private static Set<String> loadBaseline(String resource) throws IOException {
        InputStream contents = CrmModuleRepositoryBoundaryTest.class.getResourceAsStream(resource);
        if (contents == null) {
            throw new AssertionError("Missing repository boundary baseline " + resource);
        }
        try (var reader = new BufferedReader(new InputStreamReader(contents, StandardCharsets.UTF_8))) {
            return reader.lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }
}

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
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmModuleRepositoryBoundaryTest {

    @ArchTest
    static void modules_use_other_modules_through_their_interfaces(JavaClasses classes) throws IOException {
        var violations = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(consumer -> consumer.getDirectDependenciesFromSelf().stream())
                .filter(CrmModuleRepositoryBoundaryTest::crossesRepositoryBoundary)
                .map(CrmModuleRepositoryBoundaryTest::describe)
                .collect(Collectors.toUnmodifiableSet());

        assertThat(violations)
                .as("Direct cross-module repository uses must exactly match the recorded baseline")
                .containsExactlyInAnyOrderElementsOf(loadBaselines());
    }

    @ArchTest
    static void modules_declare_repositories_only_for_their_own_entities(JavaClasses classes) throws IOException {
        Set<RepositoryPair> baseline = baselinePairs(CrmModule.GUIDANCE, "foreign-entities");
        var violations = StreamSupport.stream(classes.spliterator(), false)
                .filter(CrmModuleRepositoryBoundaryTest::isRepository)
                .map(CrmModuleRepositoryBoundaryTest::foreignEntityUse)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());

        assertThat(violations)
                .as("Repositories over foreign CRM domain types must exactly match the recorded baseline")
                .containsExactlyInAnyOrderElementsOf(baseline);
    }

    private static RepositoryPair foreignEntityUse(JavaClass repository) {
        Class<?> repositoryType = repository.reflect();
        RepositoryDefinition definition = AnnotatedElementUtils.findMergedAnnotation(
                repositoryType, RepositoryDefinition.class);
        Class<?> domainType = definition != null ? definition.domainClass()
                : ResolvableType.forClass(repositoryType).as(org.springframework.data.repository.Repository.class)
                        .getGeneric(0).resolve();
        if (domainType == null) {
            return null;
        }
        CrmModule repositoryModule = CrmModule.of(repository);
        CrmModule domainOwner = CrmModule.ofPackage(domainType.getPackageName());
        return domainOwner != null && domainOwner != repositoryModule
                ? new RepositoryPair(repositoryModule, repository.getName() + " -> " + domainType.getName())
                : null;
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

    private static RepositoryPair describe(Dependency dependency) {
        JavaClass origin = dependency.getOriginClass();
        return new RepositoryPair(CrmModule.of(origin), origin.getName() + " -> " + dependency.getTargetClass().getName());
    }

    private static Set<RepositoryPair> loadBaselines() throws IOException {
        Set<RepositoryPair> baseline = new HashSet<>();
        for (CrmModule module : CrmModule.values()) {
            if (module != CrmModule.KERNEL) {
                baseline.addAll(baselinePairs(module, module.name().toLowerCase(Locale.ROOT)));
            }
        }
        return baseline;
    }

    private static Set<RepositoryPair> baselinePairs(CrmModule module, String fileName) throws IOException {
        return loadBaseline("/architecture/repositories/" + fileName + ".txt").stream()
                .map(line -> new RepositoryPair(module, line))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Set<String> loadBaseline(String resource) throws IOException {
        InputStream contents = CrmModuleRepositoryBoundaryTest.class.getResourceAsStream(resource);
        if (contents == null) {
            throw new AssertionError("Missing repository boundary baseline " + resource);
        }
        try (var reader = new BufferedReader(new InputStreamReader(contents, StandardCharsets.UTF_8))) {
            return reader.lines().map(text -> text.strip())
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    private record RepositoryPair(CrmModule originModule, String dependency) {}
}

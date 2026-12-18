package com.opencrm.crm.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L0 CRM guards for R4 (cross-module controller, mapper, service, and web-DTO visibility)
 * and HTTP mapping surface preservation, reusing the shared {@link CrmModule} map.
 *
 * <p>Intentionally excludes R1/R2/R3/R5 and package-completeness rules owned by the sibling
 * L0 repository and direction/setter fitness tests.
 */
@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmModuleVisibilityAndSurfaceArchTest {

    private static final String HTTP_SURFACE_RESOURCE = "/architecture/http-surface-baseline.txt";

    @ArchTest
    static void controllers_mappers_services_and_web_dtos_are_private_to_their_module(JavaClasses classes) {
        List<String> violations = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(origin -> origin.getDirectDependenciesFromSelf().stream())
                .filter(CrmModuleVisibilityAndSurfaceArchTest::violatesModulePrivateVisibility)
                .map(CrmModuleVisibilityAndSurfaceArchTest::describeVisibilityViolation)
                .distinct()
                .sorted()
                .toList();

        assertThat(violations)
                .as("Controllers, mappers, services, and request/response DTOs are private to their owning module (R4)")
                .isEmpty();
    }

    @ArchTest
    static void http_mapping_surface_matches_baseline(JavaClasses classes) throws IOException {
        List<String> baseline = loadHttpBaseline();
        List<String> actual = extractHttpSurface(classes);
        assertHttpSurfaceMatches(actual, baseline);
    }

    @ArchTest
    static void negative_proof_detects_cross_module_private_type_access(JavaClasses classes) {
        JavaClass pipelineCaller = classes.get("com.opencrm.crm.lead.LeadService");
        JavaClass accountsService = classes.get("com.opencrm.crm.organization.OrganizationService");
        JavaClass accountsController = classes.get("com.opencrm.crm.organization.OrganizationController");
        JavaClass accountsMapper = classes.get("com.opencrm.crm.organization.OrganizationMapper");
        JavaClass accountsDto = classes.get("com.opencrm.crm.organization.OrganizationDto");
        JavaClass accountsSameModuleCaller = classes.get("com.opencrm.crm.contact.ContactService");
        JavaClass kernelResponse = classes.get("com.opencrm.crm.api.v1.segment.OrganizationSegmentResponse");
        JavaClass outboxBridge = classes.get("com.opencrm.crm.outbox.CrmDomainEvents");

        // Cross-module access to another domain module's private types MUST be flagged
        assertThat(violatesModulePrivateVisibility(pipelineCaller, accountsService)).isTrue();
        assertThat(violatesModulePrivateVisibility(pipelineCaller, accountsController)).isTrue();
        assertThat(violatesModulePrivateVisibility(pipelineCaller, accountsMapper)).isTrue();
        assertThat(violatesModulePrivateVisibility(pipelineCaller, accountsDto)).isTrue();
        assertThat(violatesModulePrivateVisibility(outboxBridge, accountsService)).isTrue();

        // Same-module, Kernel shared API, and legacy outbox bridge target MUST NOT be flagged by R4
        assertThat(violatesModulePrivateVisibility(accountsSameModuleCaller, accountsService)).isFalse();
        assertThat(violatesModulePrivateVisibility(pipelineCaller, kernelResponse)).isFalse();
        assertThat(violatesModulePrivateVisibility(pipelineCaller, outboxBridge)).isFalse();
    }

    @ArchTest
    static void negative_proof_detects_http_surface_drift(JavaClasses classes) throws IOException {
        List<String> baseline = loadHttpBaseline();
        List<String> withExtraEndpoint = new ArrayList<>(baseline);
        withExtraEndpoint.add("GET /api/v1/unapproved-endpoint -> PIPELINE:DealController");

        List<String> withMissingEndpoint = new ArrayList<>(baseline.subList(1, baseline.size()));

        assertThatThrownBy(() -> assertHttpSurfaceMatches(withExtraEndpoint, baseline))
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertHttpSurfaceMatches(withMissingEndpoint, baseline))
                .isInstanceOf(AssertionError.class);
    }

    private static boolean violatesModulePrivateVisibility(Dependency dependency) {
        return violatesModulePrivateVisibility(dependency.getOriginClass(), dependency.getTargetClass());
    }

    private static boolean violatesModulePrivateVisibility(JavaClass origin, JavaClass target) {
        CrmModule originModule = CrmModule.of(origin);
        if (originModule == null && !CrmModule.isLegacyOutbox(origin)) {
            return false;
        }
        CrmModule targetModule = CrmModule.of(target);
        if (targetModule == null || targetModule == originModule || targetModule == CrmModule.KERNEL) {
            return false;
        }
        return isModulePrivateType(target);
    }

    private static String describeVisibilityViolation(Dependency dependency) {
        JavaClass origin = dependency.getOriginClass();
        JavaClass target = dependency.getTargetClass();
        String originLabel = CrmModule.isLegacyOutbox(origin) ? "OUTBOX_BRIDGE" : String.valueOf(CrmModule.of(origin));
        return origin.getName() + " (" + originLabel + ") -> " + target.getName() + " (" + CrmModule.of(target) + ")";
    }

    private static boolean isModulePrivateType(JavaClass target) {
        if (target.isAnnotatedWith(RestController.class)
                || target.isMetaAnnotatedWith(RestController.class)
                || target.isAnnotatedWith(Controller.class)
                || target.isMetaAnnotatedWith(Controller.class)
                || target.isAnnotatedWith(RestControllerAdvice.class)
                || target.isAnnotatedWith(ControllerAdvice.class)
                || target.isAnnotatedWith(Service.class)
                || target.isMetaAnnotatedWith(Service.class)) {
            return true;
        }
        String simpleName = target.getSimpleName();
        return simpleName.endsWith("Controller")
                || simpleName.endsWith("Mapper")
                || simpleName.endsWith("Service")
                || simpleName.endsWith("Request")
                || simpleName.endsWith("Response")
                || simpleName.endsWith("Dto")
                || simpleName.endsWith("DTO");
    }

    private static List<String> extractHttpSurface(JavaClasses classes) {
        TreeSet<String> endpoints = new TreeSet<>();
        List<JavaClass> controllers = classes.stream()
                .filter(c -> c.isAnnotatedWith(RestController.class) || c.isAnnotatedWith(Controller.class))
                .sorted(Comparator.comparing((JavaClass javaClass) -> javaClass.getFullName()))
                .toList();

        for (JavaClass archClass : controllers) {
            Class<?> reflected = archClass.reflect();
            CrmModule module = CrmModule.of(archClass);
            assertThat(module)
                    .as("Controller %s must belong to a declared CrmModule", archClass.getFullName())
                    .isNotNull();

            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(reflected, RequestMapping.class);
            List<String> classPaths = pathsOf(classMapping);

            for (Method method : reflected.getDeclaredMethods()) {
                RequestMapping methodMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (methodMapping == null) {
                    continue;
                }
                RequestMethod[] httpMethods = methodMapping.method();
                List<String> verbs = httpMethods.length == 0
                        ? List.of("ANY")
                        : Arrays.stream(httpMethods).map(item -> item.name()).sorted().toList();
                for (String basePath : classPaths) {
                    for (String subPath : pathsOf(methodMapping)) {
                        String fullPath = normalizePath(basePath, subPath);
                        for (String verb : verbs) {
                            endpoints.add(verb + " " + fullPath + " -> " + module + ":" + reflected.getSimpleName());
                        }
                    }
                }
            }
        }
        return new ArrayList<>(endpoints);
    }

    private static void assertHttpSurfaceMatches(List<String> actual, List<String> baseline) {
        assertThat(actual)
                .as("CRM HTTP mapping surface (HTTP method, path, module, controller) must match baseline")
                .containsExactlyElementsOf(baseline);
    }

    private static List<String> loadHttpBaseline() throws IOException {
        InputStream contents = CrmModuleVisibilityAndSurfaceArchTest.class.getResourceAsStream(HTTP_SURFACE_RESOURCE);
        if (contents == null) {
            throw new AssertionError("Missing HTTP surface baseline " + HTTP_SURFACE_RESOURCE);
        }
        try (var reader = new BufferedReader(new InputStreamReader(contents, StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(text -> text.strip())
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .toList();
        }
    }

    private static List<String> pathsOf(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? List.of("") : List.of(mapping.path());
    }

    private static String normalizePath(String basePath, String subPath) {
        String left = basePath == null ? "" : basePath.trim();
        String right = subPath == null ? "" : subPath.trim();
        String combined = left.isEmpty() ? right
                : right.isEmpty() ? left
                : left.replaceAll("/+$", "") + "/" + right.replaceAll("^/+", "");
        if (!combined.startsWith("/")) {
            combined = "/" + combined;
        }
        return combined.length() > 1 ? combined.replaceAll("/+$", "") : combined;
    }
}

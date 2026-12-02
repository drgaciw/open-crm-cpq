package com.opencrm.crm.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@AnalyzeClasses(packages = "com.opencrm.crm", importOptions = ImportOption.DoNotIncludeTests.class)
class CrmSecurityCallSitesTest {

    private static final Set<String> SECURITY_HELPERS = Set.of(
            "com.opencrm.crm.duplicate.DuplicateCandidateAccess.requireReviewAccess",
            "com.opencrm.crm.fact.FactTenantResolver.authenticatedTenant",
            "com.opencrm.crm.fact.FactTenantResolver.refuseForeignSubject",
            "com.opencrm.crm.fact.FactTenantResolver.requireTenant",
            "com.opencrm.crm.merge.AccountMergeService.requireAuthorizedHuman",
            "com.opencrm.security.Caller$User.hasAuthority",
            "com.opencrm.security.SecurityUtils.getCurrentCaller",
            "org.springframework.security.core.context.SecurityContextHolder.getContext"
    );

    @ArchTest
    static void crm_keeps_the_existing_security_call_sites(JavaClasses classes) throws IOException {
        // Behavioral suites verify authorization decisions. This check verifies the call sites.
        var actual = StreamSupport.stream(classes.spliterator(), false)
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(call -> SECURITY_HELPERS.contains(call.getTargetOwner().getName() + "." + call.getName()))
                .map(CrmSecurityCallSitesTest::describe)
                .sorted()
                .toList();
        try (var input = CrmSecurityCallSitesTest.class
                .getResourceAsStream("/architecture/compatibility/security-calls.txt")) {
            assertThat(input).as("security call-site baseline").isNotNull();
            var expected = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .toList();
            assertThat(expected).isNotEmpty();
            assertThat(actual).containsExactlyElementsOf(expected);
        }
    }

    private static String describe(JavaMethodCall call) {
        return call.getOrigin().getFullName() + " -> " + call.getTarget().getFullName();
    }
}

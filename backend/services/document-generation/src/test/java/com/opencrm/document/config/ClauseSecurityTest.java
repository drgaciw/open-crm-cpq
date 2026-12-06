package com.opencrm.document.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.document.controller.ClauseController;
import com.opencrm.document.domain.ClauseStatus;
import com.opencrm.document.domain.ClauseVersion;
import com.opencrm.document.repository.ClauseDefinitionRepository;
import com.opencrm.document.repository.ClauseVersionRepository;
import com.opencrm.document.service.ClauseConditionEvaluator;
import com.opencrm.document.service.ClauseLibraryService;
import com.opencrm.document.service.ClauseSelectionService;
import com.opencrm.document.service.ClauseTenant;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-959 clause library role rules, on the real {@code libs/security} chain in {@code jwt} mode with this service's
 * {@code application.yml}, real signed tokens, the real {@link ClauseController} and the real
 * {@link ClauseLibraryService} (repositories are mocks). The route table is read from the real
 * {@link RequestMappingHandlerMapping}, so a clause route nobody listed in {@link #EXPECTED} fails the drift guard.
 * The role mapping is a proposal pending owner decision.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ClauseSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("clause library: role rules outside dev")
class ClauseSecurityTest {

    private static final String BASE = "/api/v1/documents/clauses";

    private enum Rule { OPEN, AUTHOR, APPROVER }

    /** Every clause route and the rule it must have. A new route must be added here, with its rule, to pass. */
    private static final Map<String, Rule> EXPECTED = Map.of(
            "GET " + BASE, Rule.OPEN,
            "GET " + BASE + "/versions/{id}", Rule.OPEN,
            "POST " + BASE + "/select", Rule.OPEN,
            "POST " + BASE, Rule.AUTHOR,
            "POST " + BASE + "/{clauseId}/versions", Rule.AUTHOR,
            "POST " + BASE + "/versions/{id}/approve", Rule.APPROVER,
            "POST " + BASE + "/versions/{id}/retire", Rule.APPROVER);

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ClauseSecurityConfiguration.class, ClauseController.class,
            ClauseLibraryService.class, ClauseTenant.class, ClauseConditionEvaluator.class,
            GlobalExceptionHandler.class, ClauseRequestExceptionHandler.class})
    static class App {
        @Bean ClauseDefinitionRepository definitions() { return Mockito.mock(ClauseDefinitionRepository.class); }
        @Bean ClauseVersionRepository versions() { return Mockito.mock(ClauseVersionRepository.class); }
        @Bean ClauseSelectionService selection() { return Mockito.mock(ClauseSelectionService.class); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); }
    }

    @Autowired private WebApplicationContext context;
    @Autowired private RequestMappingHandlerMapping handlerMapping;
    @Autowired private ClauseVersionRepository versions;
    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        Mockito.reset(versions);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private ResultActions call(HttpMethod method, String path, String bearer) throws Exception {
        var request = MockMvcRequestBuilders.request(method, path)
                .contentType(MediaType.APPLICATION_JSON).content("{}");
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(request);
    }

    private static String concrete(String pattern) {
        return pattern.replace("{clauseId}", "5").replace("{id}", "10");
    }

    private static String user(String... roles) { return TestTokens.user("bob", roles).bearer(); }

    private static final String[] NONE = {};

    private static boolean allowed(Rule rule, String role) {
        return switch (rule) {
            case OPEN -> true;
            case AUTHOR -> Set.of("DealDesk", "SalesVP", "CFO", "Admin").contains(role);
            case APPROVER -> Set.of("SalesVP", "CFO", "Admin").contains(role);
        };
    }

    @Test
    @DisplayName("route drift guard: the real handler mapping has exactly the clause routes listed here")
    void everyClauseRouteHasAnExpectedRule() {
        Set<String> actual = new TreeSet<>();
        for (Map.Entry<RequestMappingInfo, org.springframework.web.method.HandlerMethod> entry
                : handlerMapping.getHandlerMethods().entrySet()) {
            if (!entry.getValue().getBeanType().equals(ClauseController.class)) {
                continue;
            }
            for (String pattern : entry.getKey().getPathPatternsCondition().getPatternValues()) {
                for (var method : entry.getKey().getMethodsCondition().getMethods()) {
                    actual.add(method + " " + pattern);
                }
            }
        }
        assertThat(actual).containsExactlyInAnyOrderElementsOf(EXPECTED.keySet());
    }

    @Test
    @DisplayName("every clause route: anonymous 401, and each role gets exactly the status class its rule allows")
    void ruleMatrixThroughTheRealChain() throws Exception {
        for (Map.Entry<String, Rule> route : new TreeMap<>(EXPECTED).entrySet()) {
            String[] parts = route.getKey().split(" ", 2);
            HttpMethod method = HttpMethod.valueOf(parts[0]);
            String path = concrete(parts[1]);
            call(method, path, null).andExpect(status().isUnauthorized());
            for (String role : new String[]{null, "CPQ.User", "Some.Unknown", "DealDesk", "SalesVP", "CFO", "Admin"}) {
                String bearer = role == null ? TestTokens.user("bob").bearer() : user(role);
                int code = call(method, path, bearer).andReturn().getResponse().getStatus();
                if (allowed(route.getValue(), role == null ? "" : role)) {
                    assertThat(code).as("%s as %s", route.getKey(), role).isNotIn(401, 403);
                } else {
                    assertThat(code).as("%s as %s", route.getKey(), role).isEqualTo(403);
                }
            }
            // Open routes: the service layer refuses service tokens itself (no tenant user), so only gated routes are asserted.
            if (route.getValue() != Rule.OPEN) {
                call(method, path, TestTokens.service("quote-service", "Internal.Invoke").bearer())
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    @DisplayName("matchers do not depend on the verb or a trailing slash: other verbs and variants are refused for low roles")
    void otherVerbsAndVariantsAreRefused() throws Exception {
        for (String bearer : new String[]{user("CPQ.User"), TestTokens.user("bob").bearer()}) {
            call(HttpMethod.PUT, BASE, bearer).andExpect(status().isForbidden());
            call(HttpMethod.DELETE, BASE + "/versions/10", bearer).andExpect(status().isForbidden());
            call(HttpMethod.PATCH, BASE + "/5/versions", bearer).andExpect(status().isForbidden());
            call(HttpMethod.POST, BASE + "/", bearer).andExpect(status().isForbidden());
            call(HttpMethod.PUT, BASE + "/versions/10/approve", bearer).andExpect(status().isForbidden());
            call(HttpMethod.POST, BASE + "/versions/10/retire/", bearer).andExpect(status().isForbidden());
        }
        // An author who may not approve is refused on approve and retire variants too.
        call(HttpMethod.PUT, BASE + "/versions/10/approve", user("DealDesk")).andExpect(status().isForbidden());
        call(HttpMethod.POST, BASE + "/versions/10/approve/", user("DealDesk")).andExpect(status().isForbidden());
        call(HttpMethod.DELETE, BASE + "/versions/10/retire", user("DealDesk")).andExpect(status().isForbidden());
    }

    private ClauseVersion draft(String tenant, String createdBy) {
        ClauseVersion version = ClauseVersion.builder().id(10L).tenantId(tenant).clauseId(1L).clauseKey("terms")
                .versionNumber(1).title("Terms").bodyContent("Text").category("legal").status(ClauseStatus.DRAFT)
                .sortOrder(0).build();
        version.setCreatedBy(createdBy);
        return version;
    }

    @Test
    @DisplayName("approve and retire of another tenant's clause are 404 through the real chain and controller, nothing saved")
    void crossTenantApproveAndRetireAreNotFound() throws Exception {
        when(versions.findByIdAndTenantIdAndDeletedFalse(10L, "tenant-a"))
                .thenReturn(Optional.of(draft("tenant-a", "someone-else")));
        String tenantB = TestTokens.user("carol", "Admin").tenant("tenant-b").bearer();

        call(HttpMethod.POST, BASE + "/versions/10/approve", tenantB).andExpect(status().isNotFound());
        call(HttpMethod.POST, BASE + "/versions/10/retire", tenantB).andExpect(status().isNotFound());

        verify(versions, never()).save(any());
    }

    @Test
    @DisplayName("approve in the owning tenant by a second person is 200; by the author it is 403 and nothing is saved")
    void authorCannotApproveOwnRevisionThroughTheChain() throws Exception {
        ClauseVersion v = draft("tenant-a", TestTokens.oidOf("alice"));
        when(versions.findByIdAndTenantIdAndDeletedFalse(10L, "tenant-a")).thenReturn(Optional.of(v));
        when(versions.save(any(ClauseVersion.class))).thenAnswer(i -> i.getArgument(0));

        call(HttpMethod.POST, BASE + "/versions/10/approve",
                TestTokens.user("alice", "SalesVP").tenant("tenant-a").bearer()).andExpect(status().isForbidden());
        assertThat(v.getStatus()).isEqualTo(ClauseStatus.DRAFT);
        verify(versions, never()).save(any());

        call(HttpMethod.POST, BASE + "/versions/10/approve",
                TestTokens.user("bob", "SalesVP").tenant("tenant-a").bearer()).andExpect(status().isOk());
        assertThat(v.getStatus()).isEqualTo(ClauseStatus.APPROVED);
        assertThat(v.getApprovedBy()).isEqualTo(TestTokens.oidOf("bob"));
    }
}

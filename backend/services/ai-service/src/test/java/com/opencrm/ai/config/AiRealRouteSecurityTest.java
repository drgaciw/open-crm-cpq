package com.opencrm.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.decision.DecisionController;
import com.opencrm.ai.decision.DecisionEvaluationService;
import com.opencrm.ai.decision.DecisionGovernanceController;
import com.opencrm.ai.decision.DecisionRubricService;
import com.opencrm.ai.decision.OutcomeValidationService;
import com.opencrm.ai.decision.RubricSimulationService;
import com.opencrm.ai.enrichment.EnrichmentController;
import com.opencrm.ai.enrichment.EnrichmentEventTrigger;
import com.opencrm.ai.enrichment.EnrichmentProperties;
import com.opencrm.ai.task.AgentTaskService;
import com.opencrm.ai.ledger.AgentLedgerRepository;
import com.opencrm.ai.ledger.AgentLedgerService;
import com.opencrm.ai.ledger.LedgerTypes.Run;
import com.opencrm.ai.ledger.LedgerTypes.Status;
import com.opencrm.ai.orchestration.OrchestrationController;
import com.opencrm.ai.orchestration.WorkflowOrchestrator;
import com.opencrm.ai.profile.SellingProfileController;
import com.opencrm.ai.profile.SellingProfileService;
import com.opencrm.ai.router.AgentRouter;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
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
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-964: the real chain in {@code jwt} mode in front of the real ai-service controllers (their collaborators are
 * mocks). Complements {@link AiRoleSecurityTest}, whose probe answers 200 for everything the chain admits.
 *
 * <ul>
 *   <li>fitness: the route inventory comes from {@link RequestMappingHandlerMapping#getHandlerMethods()}, so
 *       inherited handlers and routes outside {@code /api/v1} are included; it must equal the declared set exactly,
 *       and any route not declared here fails the build; functional {@link RouterFunction} routes cannot be
 *       enumerated, so their presence fails the build too;</li>
 *   <li>every route not on the deliberate open list refuses a token with no app role;</li>
 *   <li>the open routes answer 200 from the real controller;</li>
 *   <li>another tenant's run is 404 through the real controller and service.</li>
 * </ul>
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = AiRealRouteSecurityTest.RealApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("ai-service routes: real controllers behind the real chain")
class AiRealRouteSecurityTest {

    private static final String RUN = "00000000-0000-4000-8000-000000000001";
    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    /** Every route the service maps, as {@code METHOD path} with path variables replaced by 1. */
    private static final Set<String> DECLARED_OPEN = Set.of(
            "GET /api/v1/ai/agents",
            "GET /api/v1/ai/orchestrations");

    private static final Set<String> DECLARED_GATED = Set.of(
            "POST /api/v1/ai/runs",
            "GET /api/v1/ai/runs/1",
            "POST /api/v1/ai/runs/1/complete",
            "POST /api/v1/ai/runs/1/fail",
            "POST /api/v1/ai/runs/1/actions",
            "GET /api/v1/ai/runs/1/actions",
            "POST /api/v1/ai/runs/1/audit-events",
            "GET /api/v1/ai/runs/1/audit-events",
            "GET /api/v1/ai/usage",
            "POST /api/v1/ai/agents/1/invoke",
            "POST /api/v1/ai/agents/1/stream",
            "POST /api/v1/ai/orchestrations/1/invoke",
            "POST /api/v1/ai/orchestrations/1/stream",
            "GET /api/v1/ai/selling-profile",
            "PUT /api/v1/ai/selling-profile",
            "POST /api/v1/ai/selling-profile/ingest-url",
            "POST /api/v1/ai/enrichment/contacts/1/re-enrich",
            "POST /api/v1/ai/enrichment/organizations/1/re-enrich",
            "POST /api/v1/ai/enrichment/internal/events/contact-created",
            "POST /api/v1/ai/enrichment/internal/events/organization-created",
            "POST /api/v1/ai/decisions/rubrics",
            "GET /api/v1/ai/decisions/rubrics/1",
            "POST /api/v1/ai/decisions/rubrics/1/test",
            "POST /api/v1/ai/decisions/rubrics/1/approve",
            "POST /api/v1/ai/decisions/rubrics/1/activate",
            "POST /api/v1/ai/decisions/rubrics/1/rollback",
            "POST /api/v1/ai/decisions/evaluate",
            "POST /api/v1/ai/decisions/simulations",
            "POST /api/v1/ai/decisions/outcomes/validate");

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import(TestJwtDecoderConfiguration.class)
    @ComponentScan(basePackages = "com.opencrm.ai", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class RealApp {
        @Bean
        AgentLedgerRepository ledgerRepository() {
            return mock(AgentLedgerRepository.class);
        }

        @Bean
        AgentLedgerService ledgerService(AgentLedgerRepository repository) {
            Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
            return new AgentLedgerService(repository, Clock.systemUTC(), validator);
        }

        @Bean
        com.opencrm.ai.ledger.AgentLedgerController ledgerController(AgentLedgerService service) {
            return new com.opencrm.ai.ledger.AgentLedgerController(service);
        }

        @Bean
        AgentRouter agentRouter() {
            return new AgentRouter(List.of(), false);
        }

        @Bean
        OrchestrationController orchestrationController() {
            return new OrchestrationController(mock(WorkflowOrchestrator.class), false);
        }

        @Bean
        SellingProfileService sellingProfileService() {
            SellingProfileService service = mock(SellingProfileService.class);
            when(service.get(any())).thenReturn(Optional.empty());
            return service;
        }

        @Bean
        SellingProfileController sellingProfileController(SellingProfileService service) {
            return new SellingProfileController(service);
        }

        @Bean
        EnrichmentController enrichmentController() {
            EnrichmentProperties props = new EnrichmentProperties();
            EnrichmentEventTrigger trigger = new EnrichmentEventTrigger(
                    mock(AgentTaskService.class), props, new ObjectMapper());
            return new EnrichmentController(trigger, props);
        }

        @Bean
        DecisionController decisionController() {
            return new DecisionController(
                    mock(DecisionRubricService.class),
                    mock(DecisionEvaluationService.class),
                    false);
        }

        @Bean
        DecisionGovernanceController decisionGovernanceController() {
            return new DecisionGovernanceController(
                    mock(RubricSimulationService.class),
                    mock(OutcomeValidationService.class),
                    false);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private RequestMappingHandlerMapping handlerMapping;
    @Autowired
    private AgentLedgerRepository repository;

    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        Mockito.reset(repository);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    private MockHttpServletRequestBuilder request(String methodAndPath, String bearer) {
        String[] parts = methodAndPath.split(" ", 2);
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1].replace("/1", "/" + RUN))
                .contentType("application/json").content("{}");
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return request;
    }

    /** Status of the call; -1 when the request got past the chain and the controller threw. */
    private int status(String methodAndPath, String bearer) throws Exception {
        try {
            return mvc.perform(request(methodAndPath, bearer)).andReturn().getResponse().getStatus();
        } catch (jakarta.servlet.ServletException ex) {
            return -1;
        }
    }

    private Set<String> discoveredRoutes() {
        Set<String> routes = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<String> patterns = info.getPathPatternsCondition() == null
                    ? Set.of() : info.getPathPatternsCondition().getPatternValues();
            Set<org.springframework.web.bind.annotation.RequestMethod> methods = info.getMethodsCondition().getMethods();
            assertTrue(!methods.isEmpty(), "a handler with no declared method cannot be checked: " + info);
            for (String pattern : patterns) {
                for (var method : methods) {
                    routes.add(method.name() + " " + pattern.replaceAll("\\{[^}]+}", "1"));
                }
            }
        }
        return routes;
    }

    @Test
    @DisplayName("fitness: the mapped routes equal the declared routes exactly; no functional routes exist")
    void routeInventoryIsExact() {
        Set<String> declared = new TreeSet<>(DECLARED_OPEN);
        declared.addAll(DECLARED_GATED);
        assertEquals(declared, discoveredRoutes());
        assertEquals(31, declared.size(), "declared route count");
        assertEquals(0, context.getBeansOfType(RouterFunction.class).size(),
                "functional routes cannot be enumerated here; add them to the inventory first");
    }

    @Test
    @DisplayName("fitness: every gated route refuses anonymous (401) and a token with no app role (403)")
    void gatedRoutesRefuseNoRole() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String route : DECLARED_GATED) {
            assertEquals(401, status(route, null), "anonymous on " + route);
            assertEquals(403, status(route, noRole), "no role on " + route);
        }
    }

    @Test
    @DisplayName("open routes: a real-controller 200 for any authenticated token; anonymous is 401")
    void openRoutesAnswerFromTheRealController() throws Exception {
        String noRole = TestTokens.user("bob").bearer();
        for (String route : DECLARED_OPEN) {
            assertEquals(200, status(route, noRole), "authenticated on " + route);
            assertEquals(401, status(route, null), "anonymous on " + route);
        }
    }

    @Test
    @DisplayName("selling-profile: a commercial role gets a real-controller 200 on read; writes need Admin")
    void sellingProfileThroughTheRealController() throws Exception {
        assertEquals(200, status("GET /api/v1/ai/selling-profile", TestTokens.user("bob", "CPQ.User").bearer()));
        assertEquals(403, status("PUT /api/v1/ai/selling-profile", TestTokens.user("bob", "CPQ.User").bearer()));
        assertEquals(403, status("PUT /api/v1/ai/selling-profile",
                TestTokens.user("bob", "WorkspaceAdmin").bearer()));
        assertEquals(403, status("POST /api/v1/ai/selling-profile/ingest-url",
                TestTokens.user("bob", "CFO").bearer()));
        assertTrue(status("PUT /api/v1/ai/selling-profile", TestTokens.user("alice", "Admin").bearer()) != 403);
    }

    @Test
    @DisplayName("another tenant's run is 404 through the real controller; the owner tenant reads it")
    void otherTenantsRunIsNotFound() throws Exception {
        UUID id = UUID.fromString(RUN);
        Run run = new Run(id, TENANT_A, UUID.randomUUID(), Status.RUNNING, "azure", "gpt", 0, 0, 0,
                BigDecimal.ZERO.setScale(12), Instant.now(), null, null, null);
        when(repository.find(eq(TENANT_A), eq(id), anyBoolean())).thenReturn(Optional.of(run));
        String owner = TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer();
        String other = TestTokens.user("mallory", "Admin").tenant(TENANT_B).bearer();
        for (String route : List.of("GET /api/v1/ai/runs/1", "GET /api/v1/ai/runs/1/actions",
                "GET /api/v1/ai/runs/1/audit-events", "POST /api/v1/ai/runs/1/complete")) {
            assertEquals(404, status(route, other), "other tenant on " + route);
        }
        assertEquals(200, status("GET /api/v1/ai/runs/1", owner));
    }

    @Test
    @DisplayName("enrichment internal event intake: Internal.Invoke reaches controller (400 invalid / 403 disabled), commercial roles rejected 403 by chain")
    void enrichmentInternalEventIntakeSecurityThroughRealController() throws Exception {
        String contactRoute = "POST /api/v1/ai/enrichment/internal/events/contact-created";
        String orgRoute = "POST /api/v1/ai/enrichment/internal/events/organization-created";
        String internalBearer = TestTokens.service("crm-service", "Internal.Invoke").bearer();
        for (String route : List.of(contactRoute, orgRoute)) {
            assertEquals(401, status(route, null), "anonymous on " + route);
            assertEquals(403, status(route, TestTokens.user("bob", "CPQ.User").bearer()), "CPQ.User on " + route);
            assertEquals(403, status(route, TestTokens.user("alice", "Admin").bearer()), "Admin on " + route);
            // Internal.Invoke passes the security filter chain and reaches controller validation (400 on "{}")
            assertEquals(400, status(route, internalBearer),
                    "Internal.Invoke reaches controller validation on " + route);
        }
        // Valid payload with default opencrm.ai.enrichment.enabled=false -> fail-closed 403 ENRICHMENT_DISABLED
        var contactResult = mvc.perform(MockMvcRequestBuilders.post("/api/v1/ai/enrichment/internal/events/contact-created")
                .header(HttpHeaders.AUTHORIZATION, internalBearer)
                .contentType("application/json")
                .content("{\"tenantId\":\"" + TENANT_A + "\",\"contactId\":42}"))
                .andReturn();
        assertEquals(403, contactResult.getResponse().getStatus());
        assertTrue(contactResult.getResponse().getContentAsString().contains(EnrichmentController.ENRICHMENT_DISABLED_CODE));

        var orgResult = mvc.perform(MockMvcRequestBuilders.post("/api/v1/ai/enrichment/internal/events/organization-created")
                .header(HttpHeaders.AUTHORIZATION, internalBearer)
                .contentType("application/json")
                .content("{\"tenantId\":\"" + TENANT_A + "\",\"organizationId\":99}"))
                .andReturn();
        assertEquals(403, orgResult.getResponse().getStatus());
        assertTrue(orgResult.getResponse().getContentAsString().contains(EnrichmentController.ENRICHMENT_DISABLED_CODE));
    }

    @Test
    @DisplayName("DRG-1069..1071 decision service fails closed 403 DECISION_SERVICE_DISABLED when flag is off by default")
    void decisionServiceFailsClosedByDefault() throws Exception {
        var result = mvc.perform(MockMvcRequestBuilders.get("/api/v1/ai/decisions/rubrics/deal-priority")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer()))
                .andReturn();
        assertEquals(403, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains(DecisionController.DECISION_SERVICE_DISABLED));

        var simResult = mvc.perform(MockMvcRequestBuilders.post("/api/v1/ai/decisions/simulations")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer())
                        .contentType("application/json")
                        .content("{}"))
                .andReturn();
        assertEquals(403, simResult.getResponse().getStatus());
        assertTrue(simResult.getResponse().getContentAsString().contains(DecisionController.DECISION_SERVICE_DISABLED));

        var outcomeResult = mvc.perform(MockMvcRequestBuilders.post("/api/v1/ai/decisions/outcomes/validate")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("alice", "Admin").tenant(TENANT_A).bearer())
                        .contentType("application/json")
                        .content("{}"))
                .andReturn();
        assertEquals(403, outcomeResult.getResponse().getStatus());
        assertTrue(outcomeResult.getResponse().getContentAsString().contains(DecisionController.DECISION_SERVICE_DISABLED));
    }
}

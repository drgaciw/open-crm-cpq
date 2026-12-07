package com.opencrm.crm.config;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.duplicate.DuplicateCandidateAccess;
import com.opencrm.crm.duplicate.DuplicateCandidateController;
import com.opencrm.crm.duplicate.DuplicateCandidateService;
import com.opencrm.crm.fields.FieldDefinitionController;
import com.opencrm.crm.fields.FieldRegistryService;
import com.opencrm.crm.fields.SavedViewController;
import com.opencrm.crm.fields.SavedViewService;
import com.opencrm.crm.merge.AccountMergeController;
import com.opencrm.crm.merge.AccountMergeReadiness;
import com.opencrm.crm.merge.AccountMergeService;
import com.opencrm.crm.organization.OrganizationController;
import com.opencrm.crm.organization.OrganizationRepository;
import com.opencrm.crm.organization.OrganizationService;
import com.opencrm.crm.territory.TerritoryAssignmentController;
import com.opencrm.crm.territory.TerritoryAssignmentService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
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

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-961 slice A: the real {@link CrmSecurityConfiguration} chain in front of the real held controllers (merge,
 * duplicate candidates, territory, hierarchy, field definitions, saved views). Services are the real hold paths
 * with mocked repositories (the territory service is stubbed with its exact hold answer), so each 503/404 comes from the service, and a 403 with an empty body comes from the
 * chain. Roles only. A SalesOps.AccountMerge user holds the in-service merge authority and must reach the
 * in-service answer on the merge and duplicate-candidate routes, and nothing else.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CrmHeldRoutesGateSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-961 held routes: role gate in front of the in-service answers")
class CrmHeldRoutesGateSecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, GlobalExceptionHandler.class, CrmSecurityConfiguration.class})
    static class App {
        @Bean OrganizationRepository organizations() { return mock(OrganizationRepository.class); }
        @Bean ContactRepository contacts() { return mock(ContactRepository.class); }
        @Bean DuplicateCandidateAccess access() { return new DuplicateCandidateAccess(); }
        @Bean DuplicateCandidateService candidates(OrganizationRepository o, ContactRepository c,
                                                    DuplicateCandidateAccess access) {
            return new DuplicateCandidateService(o, c, access);
        }
        @Bean DuplicateCandidateController duplicateController(DuplicateCandidateService s, DuplicateCandidateAccess a) {
            return new DuplicateCandidateController(s, a);
        }
        @Bean AccountMergeController mergeController() {
            return new AccountMergeController(new AccountMergeService(null, null, null, null, null, null, null,
                    new AccountMergeReadiness(), null));
        }
        @Bean TerritoryAssignmentController territoryController() {
            // The service's repository types are package-private, so the real hold is stubbed with its exact answer
            // here (the real service hold is covered by TerritoryAssignmentHoldTest).
            return new TerritoryAssignmentController(mock(TerritoryAssignmentService.class, invocation -> {
                throw new BusinessException("Territory assignment is not ready", HttpStatus.SERVICE_UNAVAILABLE,
                        "TERRITORY_ASSIGNMENT_NOT_READY");
            }));
        }
        @Bean OrganizationController organizationController() {
            return new OrganizationController(mock(OrganizationService.class));
        }
        @Bean FieldDefinitionController fieldController() {
            return new FieldDefinitionController(mock(FieldRegistryService.class), Optional.empty());
        }
        @Bean SavedViewController savedViewController() {
            return new SavedViewController(mock(SavedViewService.class), Optional.empty());
        }
    }

    @Autowired WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void buildMockMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private MockHttpServletRequestBuilder req(HttpMethod method, String path, String bearer) {
        var request = MockMvcRequestBuilders.request(method, path).contentType(MediaType.APPLICATION_JSON);
        if (method == HttpMethod.POST || method == HttpMethod.PUT) {
            request.content("{\"survivorId\":1,\"mergedAwayId\":2}");
        }
        return bearer == null ? request : request.header(HttpHeaders.AUTHORIZATION, bearer);
    }

    private static final String SALES_OPS = "SalesOps.AccountMerge";

    @Test
    @DisplayName("SalesOps.AccountMerge reaches the in-service hold on merge and both duplicate-candidate routes")
    void salesOpsReachesInServiceAnswer() throws Exception {
        String bearer = TestTokens.user("alice", SALES_OPS).bearer();
        mvc.perform(req(HttpMethod.POST, "/api/v1/organizations/merge", bearer))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.errorCode").value("ACCOUNT_MERGE_HOLD"));
        for (String path : new String[]{"/api/v1/organizations/7/duplicate-candidates",
                "/api/v1/contacts/4/duplicate-candidates"}) {
            mvc.perform(req(HttpMethod.GET, path, bearer))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value("DUPLICATE_CANDIDATES_HOLD"));
        }
    }

    @Test
    @DisplayName("SalesOps.AccountMerge alone does not widen access to any other crm route")
    void salesOpsIsNotCommercial() throws Exception {
        String bearer = TestTokens.user("alice", SALES_OPS).bearer();
        for (String path : new String[]{"/api/v1/organizations/1/hierarchy", "/api/v1/organizations/1",
                "/api/v1/organizations/1/segment", "/api/v1/contacts/1", "/api/v1/leads/1",
                "/api/v1/organizations/territory-rules", "/api/v1/field-definitions", "/api/v1/saved-views",
                "/api/v1/audit-entries"}) {
            mvc.perform(req(HttpMethod.GET, path, bearer)).andExpect(status().isForbidden())
                    .andExpect(content().string(""));
        }
    }

    @Test
    @DisplayName("role-less is 403 from the chain and anonymous is 401 on the merge and duplicate-candidate routes")
    void roleLessAndAnonymous() throws Exception {
        String roleless = TestTokens.user("bob").bearer();
        for (String path : new String[]{"/api/v1/organizations/7/duplicate-candidates",
                "/api/v1/contacts/4/duplicate-candidates"}) {
            mvc.perform(req(HttpMethod.GET, path, roleless)).andExpect(status().isForbidden())
                    .andExpect(content().string(""));
            mvc.perform(req(HttpMethod.GET, path, null)).andExpect(status().isUnauthorized());
        }
        mvc.perform(req(HttpMethod.POST, "/api/v1/organizations/merge", roleless)).andExpect(status().isForbidden())
                .andExpect(content().string(""));
        mvc.perform(req(HttpMethod.POST, "/api/v1/organizations/merge", null)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("a commercial role passes the gate and gets the in-service answer (sales ops role required)")
    void commercialGetsInServiceAnswers() throws Exception {
        String seller = TestTokens.user("alice", "CPQ.User").bearer();
        mvc.perform(req(HttpMethod.POST, "/api/v1/organizations/merge", seller))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("ACCOUNT_MERGE_FORBIDDEN"));
        mvc.perform(req(HttpMethod.GET, "/api/v1/organizations/7/duplicate-candidates", seller))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("DUPLICATE_CANDIDATES_FORBIDDEN"));
        mvc.perform(req(HttpMethod.GET, "/api/v1/contacts/4/duplicate-candidates", seller))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("DUPLICATE_CANDIDATES_FORBIDDEN"));
    }

    @Test
    @DisplayName("other held routes: the role passes, then the hold answers (territory 503, segment 503, hierarchy 404, fields 503, saved views 503)")
    void otherHeldRoutesKeepTheirAnswers() throws Exception {
        String admin = TestTokens.user("alice", "Admin").bearer();
        String seller = TestTokens.user("bob", "CPQ.User").bearer();
        mvc.perform(req(HttpMethod.GET, "/api/v1/organizations/territory-rules", admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("TERRITORY_ASSIGNMENT_NOT_READY"));
        mvc.perform(req(HttpMethod.POST, "/api/v1/organizations/1/territory-assignment", admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("TERRITORY_ASSIGNMENT_NOT_READY"));
        mvc.perform(req(HttpMethod.GET, "/api/v1/organizations/territory-rules", seller))
                .andExpect(status().isForbidden()).andExpect(content().string(""));
        mvc.perform(req(HttpMethod.GET, "/api/v1/organizations/1/segment", seller))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("TERRITORY_ASSIGNMENT_NOT_READY"));
        mvc.perform(req(HttpMethod.GET, "/api/v1/organizations/1/hierarchy", seller)).andExpect(status().isNotFound());
        mvc.perform(req(HttpMethod.PUT, "/api/v1/organizations/1/parent", seller)).andExpect(status().isNotFound());
        mvc.perform(req(HttpMethod.GET, "/api/v1/field-definitions/1", seller))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("FIELD_REGISTRY_NOT_READY"));
        mvc.perform(req(HttpMethod.POST, "/api/v1/field-definitions", seller))
                .andExpect(status().isForbidden()).andExpect(content().string(""));
        mvc.perform(req(HttpMethod.POST, "/api/v1/field-definitions", admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("FIELD_REGISTRY_NOT_READY"));
        mvc.perform(req(HttpMethod.GET, "/api/v1/saved-views/1", seller))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("FIELD_REGISTRY_NOT_READY"));
    }
}

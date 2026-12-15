package com.opencrm.pricing.releasecheck;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.releasecheck.ReleaseReport.Draft;
import com.opencrm.pricing.releasecheck.ReleaseReport.Fixture;
import com.opencrm.pricing.releasecheck.ReleaseReport.Outcome;
import com.opencrm.pricing.releasecheck.ReleaseReport.Review;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ReleaseCheckControllerTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "opencrm.pricing.release-check.enabled=true"
})
class ReleaseCheckControllerTest {
    private static final String PATH = "/api/v1/pricing/release-checks";
    private static final UUID ID = UUID.fromString("3f32ad22-cb1c-403b-a9fb-d895ee5c2c71");
    private static final String RUN = PATH + "/" + ID;
    private static final String PLAN = """
            {"book":"standard","baselineVersion":"v1","candidateVersion":"v2","promotionsEnabled":false,"lines":[]}
            """;
    private static final String PLAN_ABSENT_PROMOTIONS = """
            {"book":"standard","baselineVersion":"v1","candidateVersion":"v2","lines":[]}
            """;
    private static final String PLAN_PROMOTIONS_ENABLED = """
            {"book":"standard","baselineVersion":"v1","candidateVersion":"v2","promotionsEnabled":true,
             "lines":[{"lineId":"L1","period":"p1","sku":"sku-1","billingUnit":"seat","account":"acct-1",
               "segment":"enterprise","channel":"direct","region":"US","currency":"USD","date":"2026-12-12",
               "quantity":1,"step":1,
               "baseline":{"procedure":"proc-1","rulesVersion":"rules-1","list":100,"rules":[]},
               "candidate":{"procedure":"proc-1","rulesVersion":"rules-1","list":100,"rules":[]}}]}
            """;
    private static final String REVIEW = """
            {"digest":"abc","reason":"Intentional discount"}
            """;
    private static final ReleaseReport HELD = new ReleaseReport(ID, "standard", "v1", "v2", "abc",
            Map.of(), List.of(), List.of(), true, null, null);

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, ReleaseCheckSecurityConfiguration.class,
            ReleaseCheckController.class, GlobalExceptionHandler.class})
    static class App {}

    @Autowired private WebApplicationContext context;
    @MockitoBean private ReleaseCheckService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    private static Authentication caller(String subject) {
        return argThat(auth -> auth instanceof JwtAuthenticationToken jwt && subject.equals(jwt.getToken().getSubject()));
    }

    @Test
    void controllerAndRecordedAdviceAreDisabledByDefault() {
        new ApplicationContextRunner()
                .withUserConfiguration(ReleaseCheckSecurityConfiguration.class, ReleaseCheckController.class)
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().doesNotHaveBean(ReleaseCheckController.class);
                    var properties = ctx.getBean(ReleaseCheckProperties.class);
                    assertThat(properties.enabled()).isFalse();
                    assertThat(properties.recordedAdviceEnabled()).isFalse();
                });
    }

    @Test
    void adminCanRunTheSubmittedPlan() throws Exception {
        when(service.run(caller("author"), eq(new ReleasePlan("standard", "v1", "v2", false, List.of()))))
                .thenReturn(HELD);
        mvc.perform(post(PATH).header(AUTHORIZATION, TestTokens.user("author", "Admin").bearer())
                        .contentType(APPLICATION_JSON).content(PLAN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runId").value(ID.toString()))
                .andExpect(jsonPath("$.data.hold").value(true));
        mvc.perform(post(PATH).header(AUTHORIZATION, TestTokens.user("author", "Admin").bearer())
                        .contentType(APPLICATION_JSON).content(PLAN_ABSENT_PROMOTIONS))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runId").value(ID.toString()));
    }

    @Test
    void promotionsEnabledTrueIsRejectedWithHttp400ThroughRealServiceAndPricingAdvice() {
        PricingExecutionService bulk = mock(PricingExecutionService.class);
        ReleaseRunStore store = mock(ReleaseRunStore.class);
        new WebApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(App.class)
                .withBean(ReleaseCheckService.class, () -> new ReleaseCheckService(
                        new ReleaseCheckProperties(true, "t", false), bulk, JsonMapper.builder().build(), store))
                .withPropertyValues(
                        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                        "opencrm.pricing.release-check.enabled=true")
                .run(ctx -> {
                    MockMvc realMvc = MockMvcBuilders.webAppContextSetup(ctx)
                            .addFilters(ctx.getBean("springSecurityFilterChain", Filter.class)).build();
                    realMvc.perform(post(PATH)
                                    .header(AUTHORIZATION, TestTokens.user("author", "Admin").tenant("t").bearer())
                                    .contentType(APPLICATION_JSON).content(PLAN_PROMOTIONS_ENABLED))
                            .andExpect(status().isBadRequest())
                            .andExpect(jsonPath("$.success").value(false))
                            .andExpect(jsonPath("$.errorCode").value("PROMOTIONS_DISABLED"))
                            .andExpect(jsonPath("$.data").doesNotExist());
                    realMvc.perform(post(PATH)
                                    .header(AUTHORIZATION, TestTokens.user("finance", "CFO").tenant("t").bearer())
                                    .contentType(APPLICATION_JSON).content(PLAN_PROMOTIONS_ENABLED))
                            .andExpect(status().isForbidden());
                    realMvc.perform(post(PATH)
                                    .contentType(APPLICATION_JSON).content(PLAN_PROMOTIONS_ENABLED))
                            .andExpect(status().isUnauthorized());
                    verifyNoInteractions(store, bulk);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"})
    void readersCanReadReplayAndRequestADraftWithoutAdvice(String role) throws Exception {
        String token = TestTokens.user("reader", role).bearer();
        when(service.read(caller("reader"), eq(ID))).thenReturn(HELD);
        when(service.replay(caller("reader"), eq(ID))).thenReturn(HELD);
        mvc.perform(get(RUN).header(AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.digest").value("abc"));
        verify(service).read(caller("reader"), eq(ID));
        mvc.perform(post(RUN + "/replay").header(AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.digest").value("abc"));
        verify(service).replay(caller("reader"), eq(ID));
        mvc.perform(post(RUN + "/draft").header(AUTHORIZATION, token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(service).draft(caller("reader"), eq(ID), isNull());
    }

    @Test
    void draftForwardsTheExactRecordedSelection() throws Exception {
        var fixture = new Fixture(ID, "abc", "v2", "case-1", Outcome.SELECTED);
        when(service.draft(caller("seller"), eq(ID), eq(fixture)))
                .thenReturn(Optional.of(new Draft(ID, "case-1", "DRAFT", null)));
        mvc.perform(post(RUN + "/draft").header(AUTHORIZATION, TestTokens.user("seller", "CPQ.User").bearer())
                        .contentType(APPLICATION_JSON).content("""
                                {"runId":"%s","digest":"abc","version":"v2","caseId":"case-1","outcome":"SELECTED"}
                                """.formatted(ID)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.caseId").value("case-1"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CFO", "Admin"})
    void reviewersCanRecordAReasonBoundToTheDigest(String role) throws Exception {
        when(service.review(caller("reviewer"), eq(ID), eq(new Review("abc", "Intentional discount"))))
                .thenReturn(new ReleaseReport(ID, "standard", "v1", "v2", "abc", Map.of(), List.of(),
                        List.of(), false, "reviewer", "Intentional discount"));
        mvc.perform(post(RUN + "/review").header(AUTHORIZATION, TestTokens.user("reviewer", role).bearer())
                        .contentType(APPLICATION_JSON).content(REVIEW))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hold").value(false))
                .andExpect(jsonPath("$.data.reviewer").value("reviewer"))
                .andExpect(jsonPath("$.data.reason").value("Intentional discount"));
    }

    @Test
    void unauthorizedRequestsNeverReachTheService() throws Exception {
        mvc.perform(get(RUN)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header(AUTHORIZATION, TestTokens.user("finance", "CFO").bearer())
                        .contentType(APPLICATION_JSON).content(PLAN))
                .andExpect(status().isForbidden());
        for (String role : List.of("CPQ.User", "DealDesk", "SalesVP")) {
            String token = TestTokens.user("reader", role).bearer();
            mvc.perform(post(PATH).header(AUTHORIZATION, token).contentType(APPLICATION_JSON).content(PLAN))
                    .andExpect(status().isForbidden());
            mvc.perform(post(RUN + "/review").header(AUTHORIZATION, token).contentType(APPLICATION_JSON).content(REVIEW))
                    .andExpect(status().isForbidden());
        }
        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(get(RUN).header(AUTHORIZATION, internal)).andExpect(status().isForbidden());
        mvc.perform(post(RUN + "/replay").header(AUTHORIZATION, internal)).andExpect(status().isForbidden());
        mvc.perform(post(RUN + "/draft").header(AUTHORIZATION, internal)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void adminCannotRunWhenReleaseChecksAreDisabled() {
        new WebApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(App.class)
                .withBean(ReleaseCheckService.class, () -> service)
                .withPropertyValues("opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                        "opencrm.pricing.release-check.enabled=false")
                .run(ctx -> {
                    MockMvc disabledMvc = MockMvcBuilders.webAppContextSetup(ctx)
                            .addFilters(ctx.getBean("springSecurityFilterChain", Filter.class)).build();
                    disabledMvc.perform(post(PATH).header(AUTHORIZATION, TestTokens.user("author", "Admin").bearer())
                                    .contentType(APPLICATION_JSON).content(PLAN))
                            .andExpect(status().isNotFound());
                    verifyNoInteractions(service);
                });
    }
}

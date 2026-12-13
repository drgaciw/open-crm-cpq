package com.opencrm.quote.release;

import com.opencrm.quote.security.QuoteReleaseAndDisputeAuthorization;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DRG-421 / DRG-576 / DRG-599 HTTP role-separation security test proving Sales ({@code CPQ.User})
 * can initiate disputes but cannot resolve them or publish/promote releases, while ProductAdmin/Admin can.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = QuoteReleaseAndDisputeSecurityTest.ProbeApp.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-421/576/599 HTTP role separation for release promotion & amendment mapping disputes")
class QuoteReleaseAndDisputeSecurityTest {

    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, QuoteReleaseAndDisputeAuthorization.class})
    static class ProbeApp {
        @Bean
        RouterFunction<ServerResponse> okProbe() {
            return RouterFunctions.route(RequestPredicates.all(), req -> ServerResponse.ok().body("ok"));
        }
    }

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("Sales (CPQ.User) can initiate dispute (200) but is refused (403) on resolve, publish, promote, and rollback")
    void salesDisputeAllowedButResolveAndReleaseTransitionsRefused() throws Exception {
        String sales = TestTokens.user("rep-1", "CPQ.User").bearer();
        String admin = TestTokens.user("admin-1", "Admin").bearer();
        String noRole = TestTokens.user("bob").bearer();

        // Anonymous -> 401; no-role -> 403
        assertEquals(401, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/dispute", null));
        assertEquals(403, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/dispute", noRole));

        // Sales initiates dispute -> 200; Sales & DealDesk cannot resolve dispute -> 403
        assertEquals(200, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/dispute", sales));
        assertEquals(403, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/resolve", sales));
        assertEquals(403, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/resolve",
                TestTokens.user("desk-1", "DealDesk").bearer()));

        // Product Admin (Admin app role) resolves dispute -> 200
        assertEquals(200, post("/api/v1/amendment-mapping-disputes/AMD-1/lines/2/resolve", admin));

        // Release publish/promote/rollback: Sales refused 403; Admin publishes; Admin/DealDesk promotes/rolls back
        assertEquals(403, post("/api/v1/commercial-releases/publish", sales));
        assertEquals(403, post("/api/v1/commercial-releases/promote", sales));
        assertEquals(403, post("/api/v1/commercial-releases/rollback", sales));
        assertEquals(200, post("/api/v1/commercial-releases/publish", admin));
        assertEquals(200, post("/api/v1/commercial-releases/promote", TestTokens.user("desk-1", "DealDesk").bearer()));
        assertEquals(200, post("/api/v1/commercial-releases/rollback", admin));
    }

    private int post(String path, String bearer) throws Exception {
        var req = MockMvcRequestBuilders.post(path).contentType("application/json").content("{}");
        if (bearer != null) {
            req.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }
}

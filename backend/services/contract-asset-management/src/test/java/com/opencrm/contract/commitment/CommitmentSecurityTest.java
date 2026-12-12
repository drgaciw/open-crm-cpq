package com.opencrm.contract.commitment;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = CommitmentSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
class CommitmentSecurityTest {
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, CommitmentSecurityConfiguration.class,
            CommitmentController.class, GlobalExceptionHandler.class})
    static class App {
        @Bean MinimumSpendService service() { return mock(MinimumSpendService.class); }
    }

    @Test
    void closeRejectsClientTermsGrantsAndTierAmountsEvenWithValidIdentifiers(
            @Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String bearer = TestTokens.user("u", "Admin").tenant("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa").bearer();
        for (String extra : new String[]{"\"agreement\":{}", "\"minimum\":0", "\"eligibleSkus\":[\"ANY\"]",
                "\"carry\":\"EXPIRE\"", "\"newCredits\":[]", "\"charges\":[]", "\"tiers\":[99999]"}) {
            mvc.perform(post(CommitmentController.PATH + "/close").header("Authorization", bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("""
                            {"agreementId":"A","agreementVersion":4,"periodStart":"2026-01-01",
                             "revision":1,"supersedes":null,"billedEvidenceRef":"invoice-1",%s}
                            """.formatted(extra))).andExpect(status().isBadRequest());
        }
    }

    @Test
    void t28_requiresRoleAndTokenTenantAndDefaultsOff(@Autowired WebApplicationContext context) throws Exception {
        assertThat(context.getBean(CommitmentProperties.class).enabled()).isFalse();
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String path = "/api/v1/contracts/commitments/close";
        String tenant = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
        String allowed = "Admin";
        String body = JsonMapper.builder().build().writeValueAsString(MinimumSpendServiceTest.input("invoice-1", 1, null));
        for (String denied : new String[]{TestTokens.user("u", "CPQ.User").tenant(tenant).bearer(),
                TestTokens.user("u", allowed).tenant(" ").bearer()}) {
            mvc.perform(post(path).header("Authorization", denied).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isForbidden());
        }
        mvc.perform(post(path).header("Authorization", TestTokens.user("u", allowed).tenant(tenant).bearer())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        String evidence = "/api/v1/contracts/commitments/settlements/A/2026-01-01/1";
        mvc.perform(get(evidence).header("Authorization", TestTokens.user("u", "CPQ.User").tenant(tenant).bearer()))
                .andExpect(status().isForbidden());
        for (String role : new String[]{"CFO", "Admin"}) {
            mvc.perform(get(evidence).header("Authorization", TestTokens.user("u", role).tenant(tenant).bearer()))
                    .andExpect(status().isOk());
        }
    }
}

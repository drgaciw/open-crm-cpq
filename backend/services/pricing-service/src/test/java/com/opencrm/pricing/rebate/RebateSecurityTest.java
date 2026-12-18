package com.opencrm.pricing.rebate;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.currency.CurrencyRounding;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = RebateSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-499 /api/v1/pricing/rebates/** RS256 RBAC & tenant security tests")
class RebateSecurityTest {

    private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({TestJwtDecoderConfiguration.class, RebateController.class, RebateService.class, GlobalExceptionHandler.class})
    @ComponentScan(basePackages = "com.opencrm.pricing.rebate", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*SecurityConfiguration"))
    static class App {
        @Bean
        RebateProgramRepository rebateProgramRepository() {
            return Mockito.mock(RebateProgramRepository.class);
        }

        @Bean
        RebateAccrualRepository rebateAccrualRepository() {
            return Mockito.mock(RebateAccrualRepository.class);
        }

        @Bean
        CurrencyRounding currencyRounding() {
            return new CurrencyRounding(RoundingMode.HALF_UP);
        }

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        ApplicationEventPublisher rebateEventPublisher() {
            return Mockito.mock(ApplicationEventPublisher.class);
        }
    }

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private RebateProgramRepository programRepository;
    @Autowired
    private RebateAccrualRepository accrualRepository;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        reset(programRepository);
        reset(accrualRepository);
    }

    @Test
    @DisplayName("anonymous receives 401 and unauthorized roles receive 403 without touching repositories")
    void anonymous401AndUnauthorizedRoles403() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get(RebateController.PATH + "/programs")).andExpect(status().isUnauthorized());
        mvc.perform(get(RebateController.PATH + "/programs/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get(RebateController.PATH + "/partners/p-1/balance")).andExpect(status().isUnauthorized());
        mvc.perform(post(RebateController.PATH + "/programs").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(RebateController.PATH + "/accruals").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("plain").bearer();
        mvc.perform(get(RebateController.PATH + "/programs").header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());
        mvc.perform(get(RebateController.PATH + "/partners/p-1/balance").header(HttpHeaders.AUTHORIZATION, noRole))
                .andExpect(status().isForbidden());

        String rep = TestTokens.user("rep-1", "CPQ.User").bearer();
        mvc.perform(post(RebateController.PATH + "/programs")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post(RebateController.PATH + "/accruals")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(programRepository, accrualRepository);
    }

    @Test
    @DisplayName("authorized caller lacking tid gets 403 TENANT_REQUIRED")
    void missingTenantReturns403() throws Exception {
        String deskNoTid = TestTokens.user("desk-1", "DealDesk").tenant("").bearer();
        mvc.perform(get(RebateController.PATH + "/programs").header(HttpHeaders.AUTHORIZATION, deskNoTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(RebateService.TENANT_REQUIRED));
        verifyNoInteractions(programRepository, accrualRepository);
    }

    @Test
    @DisplayName("authorized DealDesk defines program (201), Internal.Invoke accrues (201 then replay 200), and CPQ.User reads balance (200)")
    void authorizedEndToEndHttpFlow() throws Exception {
        when(programRepository.findByTenantIdAndProgramCode(TestTokens.TENANT, "REB-1")).thenReturn(Optional.empty());
        when(programRepository.findByTenantIdAndPartnerIdAndCurrency(TestTokens.TENANT, "p-1", "USD")).thenReturn(List.of());
        when(programRepository.saveAndFlush(any(RebateProgram.class))).thenAnswer(inv -> inv.getArgument(0));

        String defineBody = """
                {"partnerId":"p-1","programCode":"REB-1","name":"Partner Q4","currency":"USD",
                "rebateType":"PERCENT_OF_NET","ratePct":5.0,"effectiveFrom":"2026-10-01","status":"ACTIVE"}
                """;
        mvc.perform(post(RebateController.PATH + "/programs")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("desk-1", "DealDesk").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(defineBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.programCode").value("REB-1"))
                .andExpect(jsonPath("$.data.currency").value("USD"));

        UUID progId = UUID.randomUUID();
        RebateProgram prog = RebateProgram.builder()
                .id(progId).tenantId(TestTokens.TENANT).partnerId("p-1").programCode("REB-1").name("Partner Q4")
                .currency("USD").rebateType(RebateType.PERCENT_OF_NET).ratePct(new BigDecimal("5.0000"))
                .effectiveFrom(LocalDate.of(2026, 10, 1)).status(RebateProgramStatus.ACTIVE)
                .createdBy(TestTokens.oidOf("desk-1")).createdAt(NOW).updatedAt(NOW).build();
        when(programRepository.findByIdAndTenantId(progId, TestTokens.TENANT)).thenReturn(Optional.of(prog));
        when(accrualRepository.findByTenantIdAndProgramIdAndIdempotencyKey(TestTokens.TENANT, progId, "c-1:act"))
                .thenReturn(Optional.empty());
        when(accrualRepository.saveAndFlush(any(RebateAccrual.class))).thenAnswer(inv -> inv.getArgument(0));

        String accrueBody = """
                {"programId":"%s","partnerId":"p-1","contractId":"c-1","idempotencyKey":"c-1:act",
                "eligibleAmount":1000.00,"currency":"USD","activationDate":"2026-10-15"}
                """.formatted(progId);
        mvc.perform(post(RebateController.PATH + "/accruals")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.service("cam", "Internal.Invoke").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(accrueBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.accruedAmount").value(50.0))
                .andExpect(jsonPath("$.data.idempotentReplay").value(false));

        when(accrualRepository.findByTenantIdAndPartnerIdOrderByAccruedAtAsc(TestTokens.TENANT, "p-1"))
                .thenReturn(List.of());
        when(programRepository.findByTenantIdAndPartnerIdOrderByCreatedAtDesc(TestTokens.TENANT, "p-1"))
                .thenReturn(List.of(prog));
        mvc.perform(get(RebateController.PATH + "/partners/p-1/balance")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("rep-1", "CPQ.User").bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.partnerId").value("p-1"));
    }
}

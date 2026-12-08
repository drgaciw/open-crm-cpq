package com.opencrm.contract.precedence;

import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.AmendmentMode;
import com.opencrm.contract.domain.documents.ContractStatus;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.ContractPrecedenceStateDto;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceResponse;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-592 {@link ContractPrecedenceController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ContractPrecedenceAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class ContractPrecedenceAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID AMENDMENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final ContractPrecedenceService SERVICE = mock(ContractPrecedenceService.class);

    private static final String TRANSFER_BODY = """
            {"amendmentDocumentId":"22222222-2222-4222-8222-222222222222","successorContractNumber":"C-200"}
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            ContractPrecedenceSecurityConfiguration.class,
            ContractPrecedenceController.class
    })
    static class App {
        @Bean
        ContractPrecedenceService contractPrecedenceService() {
            return SERVICE;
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
        reset(SERVICE);
        when(SERVICE.getPrecedenceState(any(), any())).thenReturn(new ContractPrecedenceStateDto(
                CONTRACT_ID, "C-100", ContractStatus.ACTIVE, false, null, List.of()));
        when(SERVICE.establishNewContractPrecedence(any(), any(), any(), any())).thenReturn(
                new TransferPrecedenceResponse(
                        AMENDMENT_ID, AmendmentMode.NEW_CONTRACT,
                        CONTRACT_ID, "C-100", ContractStatus.ACTIVE, false,
                        UUID.randomUUID(), "C-200", ContractStatus.ACTIVE, true, CONTRACT_ID,
                        1, "h1", "h2"));
    }

    @Test
    void anonymousIs401AndNonAdminTransferIs403() throws Exception {
        String path = "/api/v1/contracts/" + CONTRACT_ID + "/precedence";

        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path + "/transfer").contentType(MediaType.APPLICATION_JSON).content(TRANSFER_BODY))
                .andExpect(status().isUnauthorized());

        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String roleless = TestTokens.user("nobody").tenant(TENANT_A.toString()).bearer();
        mvc.perform(post(path + "/transfer")
                        .header(HttpHeaders.AUTHORIZATION, cpq)
                        .contentType(MediaType.APPLICATION_JSON).content(TRANSFER_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, roleless))
                .andExpect(status().isForbidden());
        verifyNoInteractions(SERVICE);
    }

    @Test
    void commercialCanReadAndAdminCanTransfer() throws Exception {
        String path = "/api/v1/contracts/" + CONTRACT_ID + "/precedence";
        String cpq = TestTokens.user("sales", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String admin = TestTokens.user("ada", "Admin").tenant(TENANT_A.toString()).bearer();

        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, cpq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contractNumber").value("C-100"));

        mvc.perform(post(path + "/transfer")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON).content(TRANSFER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.successorPrecedenceFlag").value(true));
    }
}

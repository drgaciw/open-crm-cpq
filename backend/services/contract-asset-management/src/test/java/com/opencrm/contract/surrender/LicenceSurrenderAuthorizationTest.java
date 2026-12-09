package com.opencrm.contract.surrender;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.ActionCode;
import com.opencrm.contract.domain.documents.AmendmentDocument;
import com.opencrm.contract.domain.documents.AmendmentDocumentLine;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.domain.documents.ContractHeader;
import com.opencrm.contract.repository.documents.AmendmentDocumentLineRepository;
import com.opencrm.contract.repository.documents.AmendmentDocumentRepository;
import com.opencrm.contract.repository.documents.ContractHeaderRepository;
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

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RS256 MockMvc RBAC tests for DRG-574 {@link PerpetualLicenceSurrenderController}.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = LicenceSurrenderAuthorizationTest.App.class)
@TestPropertySource(properties = {
        "opencrm.security.mode=jwt",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER
})
@Tag("unit")
class LicenceSurrenderAuthorizationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID CONTRACT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DOC_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID LINE_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private static final String SCHEDULE_BODY = """
            {
              "contractId": "%s",
              "documentId": "%s",
              "sourceLineId": "%s",
              "actionCode": "TERMINATE",
              "terminationDisposition": "PERPETUAL_SURRENDER",
              "entitlementEndDate": "2026-06-30",
              "convertedFromLineIds": ["OLD-PERP-1"]
            }
            """.formatted(CONTRACT_ID, DOC_ID, LINE_ID);

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            GlobalExceptionHandler.class,
            LicenceSurrenderSecurityConfiguration.class,
            PerpetualLicenceSurrenderService.class,
            PerpetualLicenceSurrenderController.class
    })
    static class App {
        @Bean
        ContractHeaderRepository contractHeaderRepository() {
            ContractHeaderRepository repo = mock(ContractHeaderRepository.class);
            when(repo.findByIdAndTenantId(CONTRACT_ID, TENANT_A))
                    .thenReturn(Optional.of(ContractHeader.builder().id(CONTRACT_ID).tenantId(TENANT_A).build()));
            return repo;
        }

        @Bean
        AmendmentDocumentRepository amendmentDocumentRepository() {
            AmendmentDocumentRepository repo = mock(AmendmentDocumentRepository.class);
            when(repo.findById(DOC_ID))
                    .thenReturn(Optional.of(AmendmentDocument.builder()
                            .id(DOC_ID).tenantId(TENANT_A).contractId(CONTRACT_ID)
                            .status(AmendmentDocumentStatus.EXECUTED)
                            .executedRevisionNo(1)
                            .currentRevisionNo(1)
                            .build()));
            return repo;
        }

        @Bean
        AmendmentDocumentLineRepository amendmentDocumentLineRepository() {
            AmendmentDocumentLineRepository repo = mock(AmendmentDocumentLineRepository.class);
            when(repo.findById(LINE_ID))
                    .thenReturn(Optional.of(AmendmentDocumentLine.builder()
                            .id(LINE_ID)
                            .tenantId(TENANT_A)
                            .documentId(DOC_ID)
                            .revisionNo(1)
                            .actionCode(ActionCode.TERMINATE)
                            .terminationDisposition(TerminationDisposition.PERPETUAL_SURRENDER)
                            .entitlementEndDate(java.time.LocalDate.of(2026, 6, 30))
                            .build()));
            return repo;
        }

        @Bean
        PerpetualLicenceSurrenderRepository surrenderRepository() {
            Map<UUID, PerpetualLicenceSurrender> byId = new ConcurrentHashMap<>();
            Map<String, PerpetualLicenceSurrender> byKey = new ConcurrentHashMap<>();
            PerpetualLicenceSurrenderRepository repo = mock(PerpetualLicenceSurrenderRepository.class);
            when(repo.saveAndFlush(any(PerpetualLicenceSurrender.class))).thenAnswer(inv -> {
                PerpetualLicenceSurrender s = inv.getArgument(0);
                byId.put(s.getId(), s);
                byKey.put(s.getTenantId() + "::" + s.getDocumentId() + "::" + s.getSourceLineId(), s);
                return s;
            });
            when(repo.findByTenantIdAndDocumentIdAndSourceLineId(any(), any(), any())).thenAnswer(inv -> {
                String k = inv.getArgument(0) + "::" + inv.getArgument(1) + "::" + inv.getArgument(2);
                return Optional.ofNullable(byKey.get(k));
            });
            when(repo.findByIdAndTenantId(any(), any())).thenAnswer(inv -> {
                PerpetualLicenceSurrender found = byId.get(inv.getArgument(0));
                if (found != null && found.getTenantId().equals(inv.getArgument(1))) {
                    return Optional.of(found);
                }
                return Optional.empty();
            });
            return repo;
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
    void enforcesRbacAndSchedulesAndConfirmsRevocation() throws Exception {
        String schedulePath = PerpetualLicenceSurrenderController.BASE_PATH + "/schedule";

        // Anonymous -> 401
        mvc.perform(post(schedulePath).contentType(MediaType.APPLICATION_JSON).content(SCHEDULE_BODY))
                .andExpect(status().isUnauthorized());

        // Roleless -> 403
        mvc.perform(post(schedulePath)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("nobody").tenant(TENANT_A.toString()).bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE_BODY))
                .andExpect(status().isForbidden());

        // Commercial schedules (201)
        String rep = TestTokens.user("rep-1", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String resp = mvc.perform(post(schedulePath)
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON).content(SCHEDULE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.commitmentStatus").value("SURRENDER_PENDING"))
                .andExpect(jsonPath("$.data.revokeStatus").value("SCHEDULED"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(resp, "$.data.id");

        // GET /{id} -> 200
        mvc.perform(get(PerpetualLicenceSurrenderController.BASE_PATH + "/" + id)
                        .header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id));

        // POST /{id}/confirm-revocation -> 200 SURRENDERED
        mvc.perform(post(PerpetualLicenceSurrenderController.BASE_PATH + "/" + id + "/confirm-revocation")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"replacementConfirmed":true,"revocationEvidenceRef":"LIC-REV-101","effectiveAt":"2026-07-01"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commitmentStatus").value("SURRENDERED"))
                .andExpect(jsonPath("$.data.revokeStatus").value("CONFIRMED"));

        // Non-Admin DELETE hits Admin catch-all -> 403
        mvc.perform(delete(PerpetualLicenceSurrenderController.BASE_PATH + "/" + id)
                        .header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isForbidden());
    }
}

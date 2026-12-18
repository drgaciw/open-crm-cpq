package com.opencrm.pricing.conversion;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.ramp.migration.InMemoryMigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-573 RS256 MockMvc RBAC tests running the real ADR-016 security chain in {@code jwt} mode.
 */
@Tag("unit")
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = ConversionPricingSecurityTest.App.class,
        initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER)
@DisplayName("DRG-573 conversion pricing API: RS256 RBAC and fail-closed 422")
class ConversionPricingSecurityTest {

    private static final String EVALUATE_PATH = ConversionPricingController.PATH + "/evaluate";
    private static final String CONSUME_PATH = ConversionPricingController.PATH + "/consume";

    private static final String CREDIT_CONSUME_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-12-15",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 100,
              "quantityMappingRatio": 1.6,
              "relationshipVersion": 1,
              "priorAnnualMaintenanceSpend": 20000.00,
              "spendParityMultiple": 2.5,
              "credits": [
                {
                  "type": "UNUSED_PREPAID",
                  "label": "Unused Prepaid Maintenance",
                  "amount": 5000.00,
                  "creditRef": "CRED-HTTP-5000"
                },
                {
                  "type": "TRADE_IN_PCT_OF_BOOK",
                  "label": "Perpetual Trade-In",
                  "bookValue": 10000.00,
                  "tradeInPct": 40,
                  "maxCapAmount": 3500.00,
                  "creditRef": "CRED-HTTP-3500"
                }
              ],
              "capTotalCreditAtGross": true,
              "creditTransfer": {
                "sourceAgreement": "CONTRACT-ONPREM-1",
                "targetAgreement": "CONTRACT-SAAS-1",
                "expiry": "2027-06-30"
              }
            }
            """;

    private static final String DUPLICATE_CREDIT_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-12-15",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 100,
              "quantityMappingRatio": 1.6,
              "priorAnnualMaintenanceSpend": 20000.00,
              "spendParityMultiple": 2.5,
              "credits": [
                {
                  "type": "FIXED",
                  "label": "Credit 1",
                  "amount": 1000.00,
                  "creditRef": "CRED-DUP-HTTP"
                },
                {
                  "type": "FIXED",
                  "label": "Credit 2",
                  "amount": 1000.00,
                  "creditRef": "CRED-DUP-HTTP"
                }
              ],
              "creditTransfer": {
                "sourceAgreement": "CONTRACT-ONPREM-1",
                "targetAgreement": "CONTRACT-SAAS-1",
                "expiry": "2027-06-30"
              }
            }
            """;

    private static final String VALID_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-07-01",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 80,
              "quantityMappingRatio": 2,
              "relationshipVersion": 3,
              "priorAnnualMaintenanceSpend": 40000.00,
              "spendParityMultiple": 2.5
            }
            """;

    private static final String MISSING_MULTIPLE_BODY = """
            {
              "currencyCode": "USD",
              "effectiveDate": "2026-07-01",
              "basis": "SPEND_PARITY",
              "sourceQuantity": 80,
              "quantityMappingRatio": 2,
              "priorAnnualMaintenanceSpend": 40000.00
            }
            """;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            ConversionPricingSecurityConfiguration.class,
            ConversionPricingController.class,
            ConversionPricingService.class,
            GlobalExceptionHandler.class
    })
    static class App {
        @Bean
        InMemoryMigrationCreditConsumptionLedger migrationCreditConsumptionLedger() {
            return new InMemoryMigrationCreditConsumptionLedger();
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private InMemoryMigrationCreditConsumptionLedger ledger;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ledger.clear();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    @DisplayName("anonymous caller receives 401 and roleless token receives 403")
    void anonymousIs401AndRolelessIs403() throws Exception {
        mvc.perform(post(EVALUATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isUnauthorized());

        String noRole = TestTokens.user("norole").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, noRole)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("commercial roles and Internal.Invoke receive 200 on POST /evaluate and 422 on missing multiple")
    void commercialRolesAndInternalInvokePass() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO", "Admin"}) {
            String bearer = TestTokens.user("user-" + role, role).bearer();
            mvc.perform(post(EVALUATE_PATH)
                            .header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(VALID_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.targetQuantity").value(160))
                    .andExpect(jsonPath("$.data.grossAnnualAmount").value(100000.00))
                    .andExpect(jsonPath("$.data.netConversionAmount").value(100000.00))
                    .andExpect(jsonPath("$.data.traceDigest").isString());
        }

        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grossAnnualAmount").value(100000.00));

        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MISSING_MULTIPLE_BODY))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ConversionPricingService.SPEND_PARITY_MULTIPLE_REQUIRED));
    }

    @Test
    @DisplayName("other HTTP methods under /api/v1/pricing/conversions/** are 403 for non-Admin and pass RBAC for Admin")
    void otherMethodsAreAdminOnly() throws Exception {
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String bearer = TestTokens.user("user-" + role, role).bearer();
            mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(delete(ConversionPricingController.PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
            mvc.perform(patch(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isForbidden());
        }

        String internal = TestTokens.service("quote-service", "Internal.Invoke").bearer();
        mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, internal))
                .andExpect(status().isForbidden());

        String admin = TestTokens.user("alice", "Admin").bearer();
        int adminGetStatus = mvc.perform(get(EVALUATE_PATH).header(HttpHeaders.AUTHORIZATION, admin))
                .andReturn().getResponse().getStatus();
        assertThat(adminGetStatus).isNotEqualTo(401).isNotEqualTo(403);
    }

    @Test
    @DisplayName("POST /conversions/consume stays Admin-only (explicit negative CPQ.User/non-Admin 403, positive Admin 200/409/tenant isolation) and preview guards blank tid")
    void consumeEndpointEnforcesAdminOnlyRbacDeduplicationTenantIsolationAndPreviewGuards() throws Exception {
        // 1. Anonymous 401 and roleless 403 on POST /consume
        mvc.perform(post(CONSUME_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.user("norole").bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isForbidden());

        // 2. Explicit negative test: non-Admin roles (including CPQ.User and Internal.Invoke) are 403 on POST /consume
        for (String role : new String[]{"CPQ.User", "DealDesk", "SalesVP", "CFO"}) {
            String nonAdmin = TestTokens.user("user-" + role, role)
                    .tenant("11111111-1111-4111-8111-111111111111").bearer();
            mvc.perform(post(CONSUME_PATH)
                            .header(HttpHeaders.AUTHORIZATION, nonAdmin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(CREDIT_CONSUME_BODY))
                    .andExpect(status().isForbidden());
        }
        String internal = TestTokens.service("quote-service", "Internal.Invoke")
                .tenant("11111111-1111-4111-8111-111111111111").bearer();
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, internal)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isForbidden());
        assertThat(ledger.size()).isZero();

        // 3. Blank tid rejected 403 on both preview /evaluate (with creditRef) and Admin /consume
        String blankTidRep = TestTokens.user("rep", "CPQ.User").tenant("   ").bearer();
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, blankTidRep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED));
        String blankTidAdmin = TestTokens.user("alice", "Admin").tenant("   ").bearer();
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, blankTidAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED));

        // 4. Duplicate creditRef in single request rejected 409 before writing
        String adminTenantA = TestTokens.user("alice", "Admin").tenant("11111111-1111-4111-8111-111111111111").bearer();
        String repTenantA = TestTokens.user("rep", "CPQ.User").tenant("11111111-1111-4111-8111-111111111111").bearer();
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminTenantA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DUPLICATE_CREDIT_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED));
        assertThat(ledger.size()).isZero();

        // 5. Read-only /evaluate (CPQ.User) with fresh creditRef returns 200 with per-credit source/target/remainingValue and 0 ledger writes
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, repTenantA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.credits[0].source").value("CONTRACT-ONPREM-1"))
                .andExpect(jsonPath("$.data.credits[0].target").value("CONTRACT-SAAS-1"))
                .andExpect(jsonPath("$.data.credits[0].remainingValue").value(0.00))
                .andExpect(jsonPath("$.data.credits[1].source").value("CONTRACT-ONPREM-1"))
                .andExpect(jsonPath("$.data.credits[1].target").value("CONTRACT-SAAS-1"))
                .andExpect(jsonPath("$.data.credits[1].remainingValue").value(0.00));
        assertThat(ledger.size()).isZero();

        // 6. Positive Admin case: POST /consume claims both credits in tenant A
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminTenantA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedTotalCredit").value(8500.00))
                .andExpect(jsonPath("$.data.netConversionAmount").value(41500.00));
        assertThat(ledger.size()).isEqualTo(2);

        // 7. Post-consume Admin /consume AND CPQ.User /evaluate in tenant A fail closed 409
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminTenantA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED));
        mvc.perform(post(EVALUATE_PATH)
                        .header(HttpHeaders.AUTHORIZATION, repTenantA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED));

        // 8. Different tenant Admin succeeds independently
        String adminTenantB = TestTokens.user("bob", "Admin").tenant("22222222-2222-4222-8222-222222222222").bearer();
        mvc.perform(post(CONSUME_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminTenantB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CREDIT_CONSUME_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.appliedTotalCredit").value(8500.00));
        assertThat(ledger.size()).isEqualTo(4);
    }
}

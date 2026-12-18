package com.opencrm.contract.asset;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.config.GlobalExceptionHandler;
import org.mockito.ArgumentMatchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-938 PR A: an invalid direction and asOf with a full window are 400 VALIDATION_REJECTED. */
class AssetReadRequestValidationTest {
    private static final String ACCOUNT = "cust-938";
    private static final String DIRECTION_MESSAGE = "direction must be predecessors, successors, or both";
    private static final String AS_OF_MESSAGE = "asOf cannot be combined with windowStart and windowEnd";

    private final AssetHistoryStore store = new InMemoryAssetHistoryStore();
    private final AssetHistoryProjection history = new AssetHistoryProjection(store);
    private final AssetReportService reports = new AssetReportService(history, store);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new AssetQueryController(history), new AssetReportController(reports))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void invalidDirectionIsRejectedWithAFixedMessage() throws Exception {
        AssetReadTestCaller.signIn();
        mvc.perform(get("/api/v1/assets/a/supersede-chain").param("direction", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_REJECTED"))
                .andExpect(jsonPath("$.message").value(DIRECTION_MESSAGE));
    }

    @Test
    void forbiddenAndNotFoundStayAheadOfDirection() throws Exception {
        signInWithoutRole();
        mvc.perform(get("/api/v1/assets/a/supersede-chain").param("direction", "sideways"))
                .andExpect(status().isForbidden());

        AssetReadTestCaller.signIn();
        AssetRepository assets = mock(AssetRepository.class);
        when(assets.findAll(ArgumentMatchers.<Specification<Asset>>notNull())).thenReturn(List.of());
        MockMvc scoped = MockMvcBuilders.standaloneSetup(
                        new AssetQueryController(new AssetHistoryProjection(store, assets)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        scoped.perform(get("/api/v1/assets/missing/supersede-chain").param("direction", "sideways"))
                .andExpect(status().isNotFound());
    }

    @Test
    void asOfWithAFullWindowIsRejected() throws Exception {
        AssetReadTestCaller.signIn();
        mvc.perform(get("/api/v1/assets/reports/upcoming-renewals")
                        .param("accountId", ACCOUNT)
                        .param("windowStart", "2026-06-01")
                        .param("windowEnd", "2026-06-30")
                        .param("asOf", "2026-06-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_REJECTED"))
                .andExpect(jsonPath("$.message").value(AS_OF_MESSAGE));
    }

    @Test
    void existingWindowChecksStayAheadOfAsOf() {
        AssetReadTestCaller.signIn();
        LocalDate asOf = LocalDate.parse("2026-06-01");
        assertThatThrownBy(() -> reports.upcomingRenewals(" ", LocalDate.parse("2026-06-01"),
                LocalDate.parse("2026-06-30"), null, asOf))
                .isInstanceOf(BusinessException.class).hasMessage("accountId is required");
        assertThatThrownBy(() -> reports.upcomingRenewals(ACCOUNT, LocalDate.parse("2026-06-01"),
                LocalDate.parse("2026-06-30"), 5, asOf))
                .isInstanceOf(BusinessException.class)
                .hasMessage("provide either windowStart and windowEnd, or withinDays");
        assertThatThrownBy(() -> reports.upcomingRenewals(ACCOUNT, LocalDate.parse("2026-06-01"), null, null, asOf))
                .isInstanceOf(BusinessException.class)
                .hasMessage("windowStart and windowEnd are required when withinDays is omitted");
        assertThatThrownBy(() -> reports.upcomingRenewals(ACCOUNT, LocalDate.parse("2026-06-30"),
                LocalDate.parse("2026-06-01"), null, asOf))
                .isInstanceOf(BusinessException.class)
                .hasMessage("windowStart must be on or before windowEnd");
    }

    private static void signInWithoutRole() {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject("caller")
                .claim("scp", "access_as_user").claim("tid", AssetReadTestCaller.TENANT).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("ROLE_CPQ_USER"))));
    }
}

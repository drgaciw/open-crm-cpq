package com.opencrm.quote.approval;

import com.opencrm.quote.client.AmendmentRoutingView;
import com.opencrm.quote.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-1002: proves Spring Boot 4's Jackson 3 HTTP converter (where FAIL_ON_UNKNOWN_PROPERTIES is off by default)
 * still rejects unknown fields on AmendmentDecisionRequest with HTTP 400 before calling AmendmentApprovalBff.
 */
@Tag("unit")
@DisplayName("DRG-1002: AmendmentDecisionRequest rejects unknown JSON fields under Boot 4 Jackson 3 HTTP converter")
class AmendmentDecisionRequestStrictJsonTest {

    private AmendmentApprovalBff bff;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        bff = mock(AmendmentApprovalBff.class);
        mvc = MockMvcBuilders.standaloneSetup(new AmendmentApprovalBffController(bff))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("unknown fields like tier and approverId return HTTP 400 on both approve and reject")
    void rejectsUnknownFieldsWith400() throws Exception {
        for (String payload : List.of(
                "{\"comment\":\"ok\",\"tier\":\"DEAL_DESK\"}",
                "{\"reason\":\"no\",\"approverId\":\"user-9\"}",
                "{\"comment\":123}")) {
            mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/approve")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest());

            mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/reject")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(bff);
    }

    @Test
    @DisplayName("valid comment/reason payloads, empty object, and absent body succeed")
    void acceptsValidPayloadsAndEmptyBody() throws Exception {
        AmendmentRoutingView approved = AmendmentRoutingView.builder()
                .id(901L).quoteId("77").status("APPROVED").build();
        AmendmentRoutingView rejected = AmendmentRoutingView.builder()
                .id(901L).quoteId("77").status("REJECTED").build();
        when(bff.approve(77L, 901L, "ok")).thenReturn(approved);
        when(bff.approve(77L, 901L, null)).thenReturn(approved);
        when(bff.reject(77L, 901L, "margin", "too steep")).thenReturn(rejected);

        mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/approve"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/quotes/77/amendment-approvals/901/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"margin\",\"comment\":\"too steep\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));

        verify(bff).approve(77L, 901L, "ok");
        verify(bff).reject(77L, 901L, "margin", "too steep");
    }
}

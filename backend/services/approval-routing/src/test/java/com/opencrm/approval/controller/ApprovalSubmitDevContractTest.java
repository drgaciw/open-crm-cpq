package com.opencrm.approval.controller;

import com.opencrm.approval.config.GlobalExceptionHandler;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapperImpl;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ApprovalHistoryService;
import com.opencrm.approval.service.ApprovalService;
import com.opencrm.approval.service.IdempotentApprovalSubmission;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class ApprovalSubmitDevContractTest {
    private final ApprovalRequestRepository requests = mock(ApprovalRequestRepository.class);
    private final IdempotentApprovalSubmission receipts = mock(IdempotentApprovalSubmission.class);
    private final CurrentActor actor = new CurrentActor("service:approval-routing", true);
    private final ApprovalService service = new ApprovalService(requests, mock(OutboxEventPublisher.class),
            new ApprovalRequestMapperImpl(), actor);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new ApprovalController(service, mock(ApprovalHistoryService.class), receipts))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void localQuoteWithoutTokenRecordsServiceActorAndNoTenant() throws Exception {
        when(requests.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        mvc.perform(post("/api/v1/approvals").contentType(MediaType.APPLICATION_JSON).content("""
                {"quoteId":"42","tier":"DEAL_DESK","actingUserId":null,"quoteTenantId":null,"actingAccountId":"account-a"}
                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.requesterId").value(actor.self()));
        var saved = ArgumentCaptor.forClass(ApprovalRequest.class);
        verify(requests).save(saved.capture());
        assertThat(saved.getValue().getTenantId()).isNull();
        assertThat(saved.getValue().getAccountId()).isEqualTo("account-a");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"quoteId\":\"42\",\"tier\":\"DEAL_DESK\",\"quoteTenantId\":\"tenant-a\"}",
            "{\"quoteId\":\"42\",\"tier\":\"DEAL_DESK\",\"actingUserId\":\" \"}",
            "{\"quoteId\":\"42\",\"tier\":\"DEAL_DESK\",\"actingUserId\":\"00000000-0000-4000-8000-000000000001\"}"
    })
    void partialIdentityAndInvalidBodiesFailBeforeReceipt(String body) throws Exception {
        mvc.perform(post("/api/v1/approvals").header("Idempotency-Key", "Q-42")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST_BODY"));
        verifyNoInteractions(requests, receipts);
    }
}

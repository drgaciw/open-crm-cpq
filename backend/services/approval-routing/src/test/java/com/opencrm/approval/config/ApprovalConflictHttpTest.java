package com.opencrm.approval.config;

import com.opencrm.approval.controller.ApprovalController;
import com.opencrm.approval.service.ApprovalHistoryService;
import com.opencrm.approval.service.ApprovalService;
import com.opencrm.approval.service.IdempotentApprovalSubmission;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApprovalConflictHttpTest {
    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject"})
    void concurrentDecisionReturnsConflict(String decision) throws Exception {
        ApprovalService service = mock(ApprovalService.class);
        var conflict = new ObjectOptimisticLockingFailureException("internal entity", 17L);
        when(service.approve(17L, null, null)).thenThrow(conflict);
        when(service.reject(17L, "pricing", null)).thenThrow(conflict);
        var controller = new ApprovalController(service, mock(ApprovalHistoryService.class),
                mock(IdempotentApprovalSubmission.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(post("/api/v1/approvals/17/" + decision).param("reason", "pricing"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("APPROVAL_CONFLICT"))
                .andExpect(jsonPath("$.message").value("This record changed. Refresh to see the latest status."));
    }
}

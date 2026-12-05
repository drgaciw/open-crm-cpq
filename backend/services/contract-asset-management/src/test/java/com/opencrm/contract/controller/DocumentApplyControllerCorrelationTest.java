package com.opencrm.contract.controller;

import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.config.GlobalExceptionHandler;
import com.opencrm.contract.domain.documents.AmendmentDocumentStatus;
import com.opencrm.contract.documents.apply.ApplyCommand;
import com.opencrm.contract.documents.apply.ApplyResult;
import com.opencrm.contract.documents.apply.DocumentApplyOrchestrator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("DRG-303: document apply uses the filter-resolved correlation id, not the raw header")
class DocumentApplyControllerCorrelationTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bad value", "x\r\nforged-log-line", "ok-corr-1"})
    void applyCommandCarriesTheResolvedId(String inbound) throws Exception {
        DocumentApplyOrchestrator orchestrator = mock(DocumentApplyOrchestrator.class);
        ArgumentCaptor<ApplyCommand> command = ArgumentCaptor.forClass(ApplyCommand.class);
        when(orchestrator.apply(command.capture()))
                .thenReturn(new ApplyResult(AmendmentDocumentStatus.values()[0], false));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DocumentApplyController(orchestrator))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorrelationIdFilter())
                .build();
        var request = post("/internal/v1/amendments/{amendmentId}:apply", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON);
        if (inbound != null) {
            request.header(CorrelationIdFilter.HEADER, inbound);
        }

        String echoed = mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);

        assertThat(echoed).isNotBlank().doesNotContain("forged").doesNotContain(" ");
        assertThat(command.getValue().correlationId()).isEqualTo(echoed);
        if ("ok-corr-1".equals(inbound)) {
            assertThat(echoed).isEqualTo("ok-corr-1");
        }
    }
}

package com.opencrm.pricing.execution;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-311: the replay endpoint returns the comparison report; a match and a mismatch are both 200. */
@Tag("unit")
@DisplayName("DRG-311 replay endpoint")
class CalculationTraceControllerTest {

    private final CalculationReplayService service = mock(CalculationReplayService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CalculationTraceController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void returnsTheReport() throws Exception {
        when(service.replay(5L)).thenReturn(new CalculationReplayResult(5L, "u-5",
                CalculationReplayResult.Outcome.MISMATCH, "f".repeat(64), "pricebook:none", "ruleset:none",
                "ruleset:none", 3, List.of(new CalculationReplayResult.ElementDifference("lineResults[0]", null, null))));

        mvc.perform(post(CalculationTraceController.PATH + "/5/replay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("MISMATCH"))
                .andExpect(jsonPath("$.data.auditId").value(5))
                .andExpect(jsonPath("$.data.differences[0].element").value("lineResults[0]"));
    }

    @Test
    void notReplayableIsUnprocessable() throws Exception {
        when(service.replay(6L)).thenThrow(new BusinessException("no trace", HttpStatus.UNPROCESSABLE_CONTENT,
                "TRACE_NOT_CAPTURED"));

        mvc.perform(post(CalculationTraceController.PATH + "/6/replay"))
                .andExpect(status().is(422));
    }
}

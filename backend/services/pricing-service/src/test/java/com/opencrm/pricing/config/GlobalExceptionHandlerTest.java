package com.opencrm.pricing.config;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.pricing.renewal.RenewalResolveController;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("GlobalExceptionHandler")
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void notFound_returns404() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleResourceNotFoundException(new ResourceNotFoundException("Rule", 1L));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void business_4xx_warns() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleBusinessException(new BusinessException("nope", "BAD"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getErrorCode()).isEqualTo("BAD");
    }

    @Test
    void business_5xx_errors() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleBusinessException(new BusinessException("boom", HttpStatus.INTERNAL_SERVER_ERROR));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void validation_returns422() {
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "req");
        binding.addError(new FieldError("req", "name", "required"));
        MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
        when(ex.getBindingResult()).thenReturn(binding);
        ResponseEntity<ApiResponse<Void>> response = handler.handleValidationException(ex);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().getErrorCode()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void constraintViolation_returns422() {
        @SuppressWarnings("unchecked")
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("id");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getMessage()).thenReturn("must be positive");
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleConstraintViolationException(new ConstraintViolationException(Set.of(violation)));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().getErrorCode()).isEqualTo("CONSTRAINT_VIOLATION");
    }

    @Test
    void dataIntegrity_returns409() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleDataIntegrityViolationException(new DataIntegrityViolationException("dup"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void generic_returns500() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericException(new RuntimeException("x"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getErrorCode()).isEqualTo("INTERNAL_SERVER_ERROR");
    }

    @Test
    void unreadableRenewalBody_returns400_andOtherRouteReturns500() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException("bad json", mock(HttpInputMessage.class));
        MockHttpServletRequest renewalRequest = new MockHttpServletRequest("POST", RenewalResolveController.PATH);
        MockHttpServletRequest otherRequest = new MockHttpServletRequest("POST", "/api/v1/pricing/execute");

        MDC.put("traceId", "trace-renewal-400");
        try {
            ResponseEntity<ApiResponse<Void>> renewalResponse = handler.handleUnreadable(ex, renewalRequest);
            assertThat(renewalResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(renewalResponse.getBody()).isNotNull();
            assertThat(renewalResponse.getBody().getErrorCode()).isEqualTo("MALFORMED_REQUEST");
            assertThat(renewalResponse.getBody().getMessage()).isEqualTo("Malformed renewal resolve request");
            assertThat(renewalResponse.getBody().getTraceId()).isEqualTo("trace-renewal-400");

            ResponseEntity<ApiResponse<Void>> otherResponse = handler.handleUnreadable(ex, otherRequest);
            assertThat(otherResponse.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(otherResponse.getBody()).isNotNull();
            assertThat(otherResponse.getBody().getErrorCode()).isEqualTo("INTERNAL_SERVER_ERROR");
        } finally {
            MDC.remove("traceId");
        }
    }

    @Test
    void noHandlerFoundException_returnsSanitized404WithTraceCorrelation() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .addFilters(new CorrelationIdFilter())
                .build();

        String traceId = "trace-nhf-001";
        MvcResult result = mvc.perform(get("/probe/no-handler")
                        .header(CorrelationIdFilter.HEADER, traceId))
                .andExpect(status().isNotFound())
                .andExpect(header().string(CorrelationIdFilter.HEADER, traceId))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Resource not found"))
                .andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("/api/v1/pricing/ssp/resolve")
                .doesNotContain("secret-param")
                .doesNotContain("NoHandlerFoundException")
                .doesNotContain("at com.opencrm");
    }

    @Test
    void noResourceFoundException_returnsSanitized404WithTraceCorrelation() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .addFilters(new CorrelationIdFilter())
                .build();

        String traceId = "trace-nrf-002";
        MvcResult result = mvc.perform(get("/probe/no-resource")
                        .header(CorrelationIdFilter.HEADER, traceId))
                .andExpect(status().isNotFound())
                .andExpect(header().string(CorrelationIdFilter.HEADER, traceId))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Resource not found"))
                .andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("/api/v1/pricing/ssp/resolve")
                .doesNotContain("api/v1/pricing/ssp/resolve")
                .doesNotContain("NoResourceFoundException")
                .doesNotContain("at com.opencrm");
    }

    @Test
    void probeController_preservesDomain404AndGeneric500() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .addFilters(new CorrelationIdFilter())
                .build();

        mvc.perform(get("/probe/domain-404").header(CorrelationIdFilter.HEADER, "trace-dom-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Rule not found with identifier: 42"))
                .andExpect(jsonPath("$.traceId").value("trace-dom-404"));

        MvcResult boom = mvc.perform(get("/probe/boom").header(CorrelationIdFilter.HEADER, "trace-boom-500"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.traceId").value("trace-boom-500"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertThat(boom.getResponse().getContentAsString())
                .doesNotContain("sensitive-db-detail");
    }

    @Test
    void directRouteNotFoundHandlers_returnStaticSanitized404() {
        NoHandlerFoundException noHandler =
                new NoHandlerFoundException("POST", "/api/v1/pricing/ssp/resolve?token=secret", new HttpHeaders());
        NoResourceFoundException noResource =
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/pricing/secret-path", "api/v1/pricing/secret-path");

        MDC.put("traceId", "trace-direct-404");
        try {
            ResponseEntity<ApiResponse<Void>> nhf = handler.handleNoHandlerFoundException(noHandler);
            assertThat(nhf.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(nhf.getBody()).isNotNull();
            assertThat(nhf.getBody().isSuccess()).isFalse();
            assertThat(nhf.getBody().getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(nhf.getBody().getMessage()).isEqualTo("Resource not found");
            assertThat(nhf.getBody().getTraceId()).isEqualTo("trace-direct-404");
            assertThat(nhf.getBody().getData()).isNull();

            ResponseEntity<ApiResponse<Void>> nrf = handler.handleNoResourceFoundException(noResource);
            assertThat(nrf.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(nrf.getBody()).isNotNull();
            assertThat(nrf.getBody().isSuccess()).isFalse();
            assertThat(nrf.getBody().getErrorCode()).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(nrf.getBody().getMessage()).isEqualTo("Resource not found");
            assertThat(nrf.getBody().getTraceId()).isEqualTo("trace-direct-404");
            assertThat(nrf.getBody().getData()).isNull();
        } finally {
            MDC.remove("traceId");
        }

        ResponseEntity<ApiResponse<Void>> noMdc = handler.handleNoResourceFoundException(noResource);
        assertThat(noMdc.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(noMdc.getBody()).isNotNull();
        assertThat(noMdc.getBody().getTraceId()).isNull();
    }

    @RestController
    static class ProbeController {
        @GetMapping("/probe/no-handler")
        void noHandler() throws NoHandlerFoundException {
            throw new NoHandlerFoundException("POST", "/api/v1/pricing/ssp/resolve?secret-param=1", new HttpHeaders());
        }

        @GetMapping("/probe/no-resource")
        void noResource() throws NoResourceFoundException {
            throw new NoResourceFoundException(HttpMethod.POST, "/api/v1/pricing/ssp/resolve", "api/v1/pricing/ssp/resolve");
        }

        @GetMapping("/probe/domain-404")
        void domainNotFound() {
            throw new ResourceNotFoundException("Rule", 42L);
        }

        @GetMapping("/probe/boom")
        void boom() {
            throw new IllegalStateException("sensitive-db-detail");
        }
    }
}

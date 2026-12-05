package com.opencrm.quote.lineitem;

import com.opencrm.quote.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DRG-448 / BC-05-02. HTTP surface of AddLine (configurationHash) and GroupLines. */
@DisplayName("DRG-448: line composition endpoints")
class QuoteLineCompositionControllerTest {

    private static final String LINES = "/api/v1/quotes/1/line-items";
    private static final String HASH = "0123456789abcdef".repeat(4);

    private QuoteLineItemService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(QuoteLineItemService.class);
        mvc = MockMvcBuilders.standaloneSetup(new QuoteLineItemController(service))
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("AddLine binds configurationHash and returns the line number")
    void addLineBindsTheHash() throws Exception {
        when(service.addLineItem(eq(1L), any())).thenReturn(QuoteLineItemDto.builder()
                .id(10L).lineNumber(1).configurationHash(HASH).build());

        mvc.perform(post(LINES).contentType(MediaType.APPLICATION_JSON).content("""
                        {"productExternalId":"PROD-CFG","listPrice":25,"configurationHash":"%s"}
                        """.formatted(HASH)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.lineNumber").value(1))
                .andExpect(jsonPath("$.data.configurationHash").value(HASH));

        ArgumentCaptor<LineItemCreateRequest> request = ArgumentCaptor.forClass(LineItemCreateRequest.class);
        verify(service).addLineItem(eq(1L), request.capture());
        assertThat(request.getValue().getConfigurationHash()).isEqualTo(HASH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-hash", "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"})
    @DisplayName("AddLine refuses a malformed configurationHash with 422 before the service")
    void addLineRefusesMalformedHash(String hash) throws Exception {
        mvc.perform(post(LINES).contentType(MediaType.APPLICATION_JSON).content("""
                        {"productExternalId":"PROD-CFG","listPrice":25,"configurationHash":"%s"}
                        """.formatted(hash)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("GroupLines delegates the selection, group name and expected version")
    void groupLinesDelegates() throws Exception {
        when(service.groupLines(eq(1L), any())).thenReturn(List.of(
                QuoteLineItemDto.builder().id(40L).lineNumber(1).groupName("Hardware").build()));

        mvc.perform(post(LINES + "/group").contentType(MediaType.APPLICATION_JSON).content("""
                        {"lineItemIds":[40],"groupName":"Hardware","expectedQuoteVersion":5}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].groupName").value("Hardware"))
                .andExpect(jsonPath("$.data[0].lineNumber").value(1));

        ArgumentCaptor<GroupLinesRequest> request = ArgumentCaptor.forClass(GroupLinesRequest.class);
        verify(service).groupLines(eq(1L), request.capture());
        assertThat(request.getValue().lineItemIds()).containsExactly(40L);
        assertThat(request.getValue().groupName()).isEqualTo("Hardware");
        assertThat(request.getValue().expectedQuoteVersion()).isEqualTo(5L);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"lineItemIds\":[],\"groupName\":\"Hardware\",\"expectedQuoteVersion\":5}",
            "{\"lineItemIds\":[40],\"groupName\":\"Hardware\"}",
            "{\"lineItemIds\":[0],\"groupName\":\"Hardware\",\"expectedQuoteVersion\":5}",
            "{\"lineItemIds\":[40],\"groupName\":\"GROUP_NAME_TOO_LONG\",\"expectedQuoteVersion\":5}"})
    @DisplayName("GroupLines refuses an invalid body with 422 before the service")
    void groupLinesValidates(String body) throws Exception {
        String content = body.replace("GROUP_NAME_TOO_LONG", "g".repeat(101));
        mvc.perform(post(LINES + "/group").contentType(MediaType.APPLICATION_JSON).content(content))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        verifyNoInteractions(service);
    }
}

package com.opencrm.contract.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.dto.RampScheduleDto;
import com.opencrm.contract.dto.SubscriptionDto;
import com.opencrm.contract.dto.SubscriptionLineDto;
import com.opencrm.contract.service.SubscriptionDetailService;
import com.opencrm.contract.service.SubscriptionService;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("SubscriptionController - DTO API boundary")
class SubscriptionControllerTest {

    private static final Set<String> FORBIDDEN_ENTITY_FIELDS = Set.of(
            "deleted", "isDeleted", "hibernateLazyInitializer", "handler"
    );

    @Mock
    private SubscriptionService subscriptionService;

    @Mock
    private SubscriptionDetailService subscriptionDetailService;

    @InjectMocks
    private SubscriptionController subscriptionController;

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;
    private SubscriptionDto sampleDto;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        JacksonJsonHttpMessageConverter converter = new JacksonJsonHttpMessageConverter();
        mockMvc = MockMvcBuilders.standaloneSetup(subscriptionController)
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .setMessageConverters(converter)
                .build();

        sampleDto = SubscriptionDto.builder()
                .id(1L)
                .uuid("uuid-1")
                .subscriptionNumber("SUB-001")
                .customerId("C-001")
                .quoteId("Q-001")
                .status(SubscriptionStatus.PENDING)
                .planName("Enterprise Plan")
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2027, 1, 1))
                .renewalDate(LocalDate.of(2026, 12, 2))
                .arr(BigDecimal.valueOf(12000))
                .currencyCode("USD")
                .erpSyncStatus("PENDING")
                .createdAt(Instant.parse("2026-01-01T00:00:00Z"))
                .updatedAt(Instant.parse("2026-01-01T00:00:00Z"))
                .version(0L)
                .build();
    }

    @Test
    @DisplayName("GET / returns paginated DTOs with PageInfo and no entity leak fields")
    void listReturnsPageMetadataAndDtoOnly() throws Exception {
        Pageable pageable = PageRequest.of(0, 20);
        when(subscriptionService.list(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(sampleDto), pageable, 1));

        MvcResult result = mockMvc.perform(get("/api/v1/subscriptions")
                        .param("page", "0")
                        .param("size", "20")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.pagination.page").value(0))
                .andExpect(jsonPath("$.pagination.size").value(20))
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.pagination.totalPages").value(1))
                .andExpect(jsonPath("$.pagination.hasNext").value(false))
                .andExpect(jsonPath("$.pagination.hasPrevious").value(false))
                .andExpect(jsonPath("$.data.content[0].subscriptionNumber").value("SUB-001"))
                .andExpect(jsonPath("$.data.content[0].status").value("PENDING"))
                .andReturn();

        assertNoEntityLeakFields(result.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("GET /{id} returns DTO JSON without BaseEntity deleted flag")
    void getByIdReturnsDtoOnly() throws Exception {
        // DRG-469: the single GET is served by the detail read; assertions unchanged.
        when(subscriptionDetailService.getById(1L)).thenReturn(sampleDto);

        MvcResult result = mockMvc.perform(get("/api/v1/subscriptions/1")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.subscriptionNumber").value("SUB-001"))
                .andExpect(jsonPath("$.data.deleted").doesNotExist())
                .andExpect(jsonPath("$.data.isDeleted").doesNotExist())
                .andReturn();

        assertNoEntityLeakFields(result.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("activate returns DTO with ERP fields")
    void activateReturnsDto() throws Exception {
        SubscriptionDto activated = SubscriptionDto.builder()
                .id(1L)
                .subscriptionNumber("SUB-001")
                .customerId("C-001")
                .quoteId("Q-001")
                .status(SubscriptionStatus.ACTIVE)
                .planName("Enterprise Plan")
                .startDate(sampleDto.getStartDate())
                .endDate(sampleDto.getEndDate())
                .erpSyncStatus("SYNCED")
                .erpSubscriptionId("ERP-SUB-001")
                .build();
        when(subscriptionService.activate(1L)).thenReturn(activated);

        mockMvc.perform(post("/api/v1/subscriptions/1/activate")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Subscription activated"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.erpSyncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.data.erpSubscriptionId").value("ERP-SUB-001"))
                .andExpect(jsonPath("$.data.deleted").doesNotExist());
    }

    @Test
    @DisplayName("suspend / cancel return DTOs")
    void lifecycleEndpointsReturnDto() throws Exception {
        when(subscriptionService.suspend(1L)).thenReturn(sampleDto.toBuilder()
                .status(SubscriptionStatus.SUSPENDED).build());
        when(subscriptionService.cancel(1L)).thenReturn(sampleDto.toBuilder()
                .status(SubscriptionStatus.CANCELLED).build());

        mockMvc.perform(post("/api/v1/subscriptions/1/suspend"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.deleted").doesNotExist());

        mockMvc.perform(post("/api/v1/subscriptions/1/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
    }

    @Test
    @DisplayName("POST /{id}/renew is deprecated and does not renew")
    void dateOnlyRenewIsGone() throws Exception {
        mockMvc.perform(post("/api/v1/subscriptions/1/renew")
                        .param("newEndDate", "2028-01-01")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isGone())
                .andExpect(header().string("Deprecation", "true"))
                .andExpect(header().string("Link", Matchers.containsString("/api/v1/quotes/continuations")))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("SUBSCRIPTION_RENEW_DEPRECATED"))
                .andExpect(jsonPath("$.message", Matchers.containsString("DRG-543")))
                .andExpect(jsonPath("$.message", Matchers.containsString("2028-01-01")))
                .andExpect(jsonPath("$.message", Matchers.containsString("/api/v1/quotes/continuations")))
                .andExpect(jsonPath("$.data").doesNotExist());

        verifyNoInteractions(subscriptionService);
    }

    @Test
    @DisplayName("POST /{id}/renew still requires newEndDate")
    void dateOnlyRenewRequiresEndDate() throws Exception {
        mockMvc.perform(post("/api/v1/subscriptions/1/renew")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(subscriptionService);
    }

    @Test
    @DisplayName("customer and status lists return DTO arrays")
    void filteredListsReturnDtos() throws Exception {
        when(subscriptionService.getByCustomerId("C-001")).thenReturn(List.of(sampleDto));
        when(subscriptionService.getByStatus(SubscriptionStatus.PENDING)).thenReturn(List.of(sampleDto));

        mockMvc.perform(get("/api/v1/subscriptions/customer/C-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].customerId").value("C-001"))
                .andExpect(jsonPath("$.data[0].deleted").doesNotExist());

        mockMvc.perform(get("/api/v1/subscriptions/status/PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data[0].deleted").doesNotExist());
    }

    @Test
    @DisplayName("DRG-469 AC-2: GET /{id} shows lines, term and ramp schedule")
    void getByIdShowsLinesTermAndRampSchedule() throws Exception {
        UUID canonical = UUID.fromString("22222222-2222-4222-8222-222222222222");
        RampScheduleDto.Period p1 = new RampScheduleDto.Period(1, 1, 12, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 31), new BigDecimal("10"), new BigDecimal("25"),
                new BigDecimal("250"), new BigDecimal("3000"), null, null, true, false);
        RampScheduleDto.Period p2 = new RampScheduleDto.Period(2, 13, 12, LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31), LocalDate.of(2027, 12, 31), new BigDecimal("20"), new BigDecimal("25"),
                new BigDecimal("500"), new BigDecimal("6000"), null, null, false, false);
        RampScheduleDto ramp = new RampScheduleDto("SUB-001", "C-001", "USD", SubscriptionStatus.ACTIVE,
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31), 0L,
                List.of(new RampScheduleDto.Line("line-a", "SKU-A", "Plan A", "ACCEPTED_PRICED", "SAAS_SEAT_NAMED",
                        "SAAS_SEAT_NAMED", "MONTHLY", LocalDate.of(2026, 1, 1), List.of(p1, p2), null)),
                new BigDecimal("250"), new BigDecimal("3000"), new BigDecimal("500"), new BigDecimal("6000"),
                null, null, null);
        SubscriptionDto detail = sampleDto.toBuilder()
                .termMonths(24)
                .lines(List.of(
                        new SubscriptionLineDto("line-a", canonical, "SKU-A", "Plan A", null, "MONTHLY"),
                        new SubscriptionLineDto("line-b", null, "SKU-B", "Plan B", new BigDecimal("3"), "ANNUAL")))
                .rampSchedule(ramp)
                .build();
        when(subscriptionDetailService.getById(1L)).thenReturn(detail);

        MvcResult result = mockMvc.perform(get("/api/v1/subscriptions/1").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.startDate").value("2026-01-01"))
                .andExpect(jsonPath("$.data.endDate").value("2027-01-01"))
                .andExpect(jsonPath("$.data.termMonths").value(24))
                .andExpect(jsonPath("$.data.lines.length()").value(2))
                .andExpect(jsonPath("$.data.lines[0].acceptedLineUuid").value("line-a"))
                .andExpect(jsonPath("$.data.lines[0].contractLineId").value(canonical.toString()))
                .andExpect(jsonPath("$.data.lines[0].productExternalId").value("SKU-A"))
                .andExpect(jsonPath("$.data.lines[0].billingFrequency").value("MONTHLY"))
                .andExpect(jsonPath("$.data.lines[1].acceptedLineUuid").value("line-b"))
                .andExpect(jsonPath("$.data.lines[1].contractLineId").doesNotExist())
                .andExpect(jsonPath("$.data.lines[1].quantity").value(3))
                .andExpect(jsonPath("$.data.rampSchedule.subscriptionNumber").value("SUB-001"))
                .andExpect(jsonPath("$.data.rampSchedule.lines[0].acceptedLineUuid").value("line-a"))
                .andExpect(jsonPath("$.data.rampSchedule.lines[0].periods.length()").value(2))
                .andExpect(jsonPath("$.data.rampSchedule.lines[0].periods[1].quantity").value(20))
                .andReturn();

        assertNoEntityLeakFields(result.getResponse().getContentAsString());
        verifyNoInteractions(subscriptionService);
    }

    @Test
    @DisplayName("DRG-469 AC-2: flat subscription GET /{id} has lines and no rampSchedule key")
    void getByIdFlatSubscriptionOmitsRampSchedule() throws Exception {
        when(subscriptionDetailService.getById(1L)).thenReturn(sampleDto.toBuilder()
                .lines(List.of(new SubscriptionLineDto("line-a", null, "SKU-A", "Plan A", new BigDecimal("1"), "MONTHLY")))
                .build());

        mockMvc.perform(get("/api/v1/subscriptions/1").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[0].acceptedLineUuid").value("line-a"))
                .andExpect(jsonPath("$.data.rampSchedule").doesNotExist());
    }

    @Test
    @DisplayName("DRG-469 R3: list endpoints never call the detail read and carry no lines/ramp/term")
    void listEndpointsDoNotLoadLinesOrRamp() throws Exception {
        Pageable pageable = PageRequest.of(0, 20);
        when(subscriptionService.list(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(sampleDto), pageable, 1));
        when(subscriptionService.getByCustomerId("C-001")).thenReturn(List.of(sampleDto));
        when(subscriptionService.getByStatus(SubscriptionStatus.PENDING)).thenReturn(List.of(sampleDto));

        mockMvc.perform(get("/api/v1/subscriptions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].lines").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].rampSchedule").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].termMonths").doesNotExist());
        mockMvc.perform(get("/api/v1/subscriptions/customer/C-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].lines").doesNotExist())
                .andExpect(jsonPath("$.data[0].rampSchedule").doesNotExist());
        mockMvc.perform(get("/api/v1/subscriptions/status/PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].lines").doesNotExist())
                .andExpect(jsonPath("$.data[0].rampSchedule").doesNotExist());

        verifyNoInteractions(subscriptionDetailService);
    }

    private void assertNoEntityLeakFields(String json) throws Exception {
        JsonNode root = objectMapper.readTree(json);
        assertFalse(containsForbiddenField(root), "JSON must not contain entity leak fields: " + FORBIDDEN_ENTITY_FIELDS);
    }

    private boolean containsForbiddenField(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isObject()) {
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (FORBIDDEN_ENTITY_FIELDS.contains(name)) {
                    return true;
                }
                if (containsForbiddenField(node.get(name))) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            return StreamSupport.stream(node.spliterator(), false)
                    .anyMatch(this::containsForbiddenField);
        }
        return false;
    }
}

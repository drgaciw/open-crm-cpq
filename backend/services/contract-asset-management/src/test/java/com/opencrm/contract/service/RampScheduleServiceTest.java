package com.opencrm.contract.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.domain.Subscription;
import com.opencrm.contract.domain.SubscriptionRatePeriod;
import com.opencrm.contract.domain.SubscriptionStatus;
import com.opencrm.contract.repository.SubscriptionRepository;
import com.opencrm.contract.repository.SubscriptionRatePeriodRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RampScheduleServiceTest {
    @Mock SubscriptionRepository subscriptions;
    @Mock SubscriptionRatePeriodRepository periods;
    @Mock JdbcTemplate jdbc;
    RampScheduleService service;
    Subscription subscription;

    @BeforeEach void setUp() {
        service = new RampScheduleService(subscriptions, periods, jdbc);
        subscription = Subscription.builder().id(42L).subscriptionNumber("SUB-RAMP").customerId("C-1")
                .currencyCode("USD").commercialRevision(7L).status(SubscriptionStatus.ACTIVE)
                .startDate(LocalDate.of(2027,1,1)).endDate(LocalDate.of(2029,12,31)).build();
    }

    @Test
    void aServiceCallerDoesNotSeeAnotherTenantsScheduleByNumber() {
        UUID mine = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("quote-service")
                .claim("oid", "svc").claim("azp", "quote-service").claim("idtyp", "app")
                .claim("tid", mine.toString()).claim("roles", List.of("Internal.Invoke")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_INVOKE"))));
        try {
            when(subscriptions.findBySubscriptionNumberAndTenantIdAndDeletedFalse("SUB-RAMP", mine))
                    .thenReturn(Optional.empty());
            assertThatThrownBy(() -> service.byNumber("SUB-RAMP", null)).isInstanceOf(ResourceNotFoundException.class);
            verify(subscriptions, never()).findBySubscriptionNumberAndDeletedFalse(any());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest @CsvSource({"2027-12-31,2000", "2028-01-01,2250", "2029-12-31,2500", "2030-01-01,0"})
    void inclusiveBoundariesReturnAcceptedHistoricalRate(String asOf, String expected) {
        when(subscriptions.findBySubscriptionNumberAndDeletedFalse("SUB-RAMP")).thenReturn(Optional.of(subscription));
        when(periods.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(42L))
                .thenReturn(List.of(period(1, "2027-01-01", "2027-12-31", "2000"),
                        period(2, "2028-01-01", "2028-12-31", "2250"), period(3, "2029-01-01", "2029-12-31", "2500")));
        var result = service.byNumber("SUB-RAMP", LocalDate.parse(asOf));
        assertThat(result.activeMrr()).isEqualByComparingTo(expected);
        assertThat(result.exitMrr()).isEqualByComparingTo("2500");
        assertThat(result.commercialRevision()).isEqualTo(7L);
        assertThat(result.lines().getFirst().billingAnchorDate()).isEqualTo(subscription.getStartDate());
    }

    @Test void verifiedCustomerAccountIsOnlySerializedOnTheInternalSchedule() throws Exception {
        UUID account = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        subscription.setContractLineId(lineId);
        when(subscriptions.findBySubscriptionNumberAndDeletedFalse("SUB-RAMP")).thenReturn(Optional.of(subscription));
        var accepted = period(1, "2027-01-01", "2029-12-31", "100");
        accepted.setProductExternalId("verified-product");
        when(periods.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(42L))
                .thenReturn(List.of(accepted));
        var row = mock(ResultSet.class);
        when(row.getObject(anyString(), eq(UUID.class))).thenAnswer(call -> {
            String column = call.getArgument(0);
            return switch (column) {
                case "id" -> lineId;
                case "customer_account_id" -> account;
                default -> throw new AssertionError("Unexpected result column " + column);
            };
        });
        when(row.getString("accepted_line_uuid")).thenReturn("line-1");
        when(row.getString("product_external_id")).thenReturn("verified-product");
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), eq(42L), eq(lineId), eq(7L)))
                .thenAnswer(call -> {
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(row, 0));
                });
        var json = new ObjectMapper().findAndRegisterModules();

        var internal = service.internalByNumber("SUB-RAMP", null);
        var publicSchedule = service.byNumber("SUB-RAMP", null);

        assertThat(internal.canonicalLinkageVerified()).isTrue();
        assertThat(json.valueToTree(internal).path("canonicalCustomerAccountId").asText()).isEqualTo(account.toString());
        assertThat(json.valueToTree(publicSchedule).has("canonicalCustomerAccountId")).isFalse();
    }

    @Test void internalScheduleCarriesOnlyPersistedPeriodPricingEvidence() {
        when(subscriptions.findBySubscriptionNumberAndDeletedFalse("SUB-RAMP")).thenReturn(Optional.of(subscription));
        var earlier = period(1, "2027-01-01", "2027-12-31", "100");
        var exit = period(2, "2028-01-01", "2029-12-31", "80");
        exit.setQuantity(new BigDecimal("2.5000"));
        exit.setNetUnitPrice(new BigDecimal("32.0000"));
        exit.setDiscountRate(new BigDecimal("0.20123456"));
        exit.setExplanationCodes(List.of("RENEWAL_UPLIFT_APPLIED"));
        exit.setEffectiveEndDate(LocalDate.of(2029, 11, 30));
        when(periods.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(42L))
                .thenReturn(List.of(earlier, exit));
        var json = new ObjectMapper().findAndRegisterModules()
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var internal = json.valueToTree(service.internalByNumber("SUB-RAMP", null)).at("/lines/0/periods");
        assertThat(internal.get(0).has("discountRate")).isFalse();
        assertThat(internal.get(1).path("discountRate").decimalValue()).isEqualByComparingTo("0.20123456");
        assertThat(internal.get(0).has("explanationCodes")).isFalse();
        assertThat(internal.get(1).at("/explanationCodes/0").asText()).isEqualTo("RENEWAL_UPLIFT_APPLIED");
        assertThat(internal.get(1).path("quantity").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(internal.get(1).path("startDate").asText()).isEqualTo("2028-01-01");
        assertThat(internal.get(1).path("endDate").asText()).isEqualTo("2029-11-30");
        assertThat(internal.get(1).path("contractedEndDate").asText()).isEqualTo("2029-12-31");
        when(subscriptions.findById(42L)).thenReturn(Optional.of(subscription));
        for (var schedule : List.of(service.byNumber("SUB-RAMP", null), service.byId(42L, null))) {
            var publicPeriod = json.valueToTree(schedule).at("/lines/0/periods/1");
            assertThat(publicPeriod.has("discountRate")).isFalse();
            assertThat(publicPeriod.has("explanationCodes")).isFalse();
        }
    }

    @Test void unknownOrDeletedSubscriptionIsNotExposed() {
        when(subscriptions.findById(42L)).thenReturn(Optional.of(subscription));
        subscription.setDeleted(true);
        assertThatThrownBy(() -> service.byId(42L, LocalDate.of(2028,1,1))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.byNumber("missing", null)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(periods);
    }

    @Test void legacyAggregateNeverInventsAUnitOrQuantity() {
        when(subscriptions.findById(42L)).thenReturn(Optional.of(subscription));
        var legacy = period(1, "2027-01-01", "2029-12-31", "100");
        legacy.setProvenance("LEGACY_AGGREGATE");
        when(periods.findBySubscriptionIdAndDeletedFalseOrderByStartDateAscAcceptedLineUuidAscSequenceAsc(42L)).thenReturn(List.of(legacy));
        var result = service.byId(42L, LocalDate.of(2028,1,1));
        assertThat(result.lines().getFirst().periods().getFirst().netUnitPrice()).isNull();
        assertThat(result.lines().getFirst().periods().getFirst().quantity()).isNull();
        assertThat(result.lines().getFirst().provenance()).isEqualTo("LEGACY_AGGREGATE");
    }

    private SubscriptionRatePeriod period(int sequence, String start, String end, String monthly) {
        return SubscriptionRatePeriod.builder().subscriptionId(42L).acceptedLineUuid("line-1").productName("Seat")
                .sequence(sequence).startDate(LocalDate.parse(start)).endDate(LocalDate.parse(end)).effectiveEndDate(LocalDate.parse(end))
                .billingAnchorDate(subscription.getStartDate()).netMonthly(new BigDecimal(monthly))
                .annualRunRate(new BigDecimal(monthly).multiply(BigDecimal.valueOf(12))).provenance("ACCEPTED_PRICED").build();
    }
}

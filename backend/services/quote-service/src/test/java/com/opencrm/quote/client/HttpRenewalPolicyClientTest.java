package com.opencrm.quote.client;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.quote.QuoteContinuationService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
class HttpRenewalPolicyClientTest {

    @Test
    void fetchUsesTheInternalPathAndCannotSendATenant() throws Exception {
        for (Method method : RenewalPolicyClient.class.getDeclaredMethods()) {
            assertThat(method.getParameterCount()).isEqualTo(4);
            for (java.lang.reflect.Parameter parameter : method.getParameters()) {
                assertThat(parameter.getName()).doesNotContain("tenant");
            }
        }
        assertThat(HttpRenewalPolicyClient.class.getAnnotation(Component.class)).isNull();
        for (Constructor<?> constructor : QuoteContinuationService.class.getDeclaredConstructors()) {
            for (Class<?> type : constructor.getParameterTypes()) {
                assertThat(type.getName()).doesNotContain("RenewalPolicy");
            }
        }

        UUID account = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        var builder = RestClient.builder().baseUrl("http://cam.test").requestInterceptor((request, body, execution) -> {
            request.getHeaders().setBearerAuth("synthetic-service-token");
            return execution.execute(request, body);
        });
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://cam.test/internal/v1/renewal-policies?accountId=" + account + "&asOf=2026-11-01"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-service-token"))
                .andRespond(withSuccess("""
                        {"success":true,"data":[{"id":"dddddddd-dddd-dddd-dddd-dddddddddddd","scopeKind":"ACCOUNT",
                        "scopeRef":"cccccccc-cccc-cccc-cccc-cccccccccccc","policyVersion":1,"mode":"SAME",
                        "status":"ACTIVE","maxIncreasePct":12,"notBelowExitNet":false}]}
                        """, MediaType.APPLICATION_JSON));
        var views = new HttpRenewalPolicyClient(builder.build())
                .fetchRungs(account, null, null, LocalDate.of(2026, 11, 1));
        assertThat(views).hasSize(1);
        assertThat(views.getFirst().mode()).isEqualTo("SAME");
        assertThat(views.getFirst().scopeRef()).isEqualTo(account);
        assertThat(views.getFirst().maxIncreasePct()).isEqualByComparingTo("12");
        server.verify();
    }

    @Test
    void aRefusalDoesNotBecomeAnEmptyPolicy() {
        var builder = RestClient.builder().baseUrl("http://cam.test");
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/internal/v1/renewal-policies")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> new HttpRenewalPolicyClient(builder.build())
                .fetchRungs(UUID.randomUUID(), null, null, null))
                .isInstanceOf(BusinessException.class);
        server.verify();
    }

    @Test
    void additiveFieldsDoNotExcuseMissingRequiredPolicyFacts() {
        var builder = RestClient.builder().baseUrl("http://cam.test");
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/internal/v1/renewal-policies")))
                .andRespond(withSuccess("""
                        {"success":true,"data":[{"scopeKind":"ACCOUNT",
                        "scopeRef":"cccccccc-cccc-cccc-cccc-cccccccccccc","policyVersion":1,"mode":"SAME"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new HttpRenewalPolicyClient(builder.build())
                .fetchRungs(UUID.randomUUID(), null, null, null))
                .isInstanceOf(BusinessException.class);
        server.verify();
    }

    @Test
    void deserializesPartialNonModeRungsLockOverrideValidityDatesAndRejectsEmptyRung() {
        UUID account = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        UUID agreement = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        UUID line = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        var builder = RestClient.builder().baseUrl("http://cam.test");
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://cam.test/internal/v1/renewal-policies?accountId=" + account
                        + "&agreementId=" + agreement + "&lineId=" + line + "&asOf=2027-04-01"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"success":true,"data":[
                          {"id":"11111111-1111-1111-1111-111111111111","scopeKind":"CLAUSE","scopeRef":"%s",
                           "policyVersion":2,"mode":"UPLIFT_PCT","basis":"EXIT_NET",
                           "effectiveFrom":"2027-01-01","effectiveTo":"2027-12-31",
                           "priceLockUntil":"2027-03-31","overrideUnitAmount":108.5000,"notBelowExitNet":true},
                          {"id":"22222222-2222-2222-2222-222222222222","scopeKind":"LINE","scopeRef":"%s",
                           "policyVersion":1,"upliftPercentPoints":7.0000},
                          {"id":"33333333-3333-3333-3333-333333333333","scopeKind":"AGREEMENT","scopeRef":"%s",
                           "policyVersion":1,"maxIncreasePct":5.0000,"retentionMarker":"priceLockUntil=2027-03-31"},
                          {"id":"44444444-4444-4444-4444-444444444444","scopeKind":"RULES","scopeRef":null,
                           "policyVersion":1,"upliftPercentPoints":4.0000,"retentionMarker":"RULE_DEFAULT"}
                        ]}
                        """.formatted(agreement, line, agreement), MediaType.APPLICATION_JSON));

        var views = new HttpRenewalPolicyClient(builder.build())
                .fetchRungs(account, agreement, line, LocalDate.of(2027, 4, 1));
        assertThat(views).hasSize(4);
        assertThat(views.get(0).priceLockUntil()).isEqualTo(LocalDate.of(2027, 3, 31));
        assertThat(views.get(0).overrideUnitAmount()).isEqualByComparingTo("108.5000");
        assertThat(views.get(0).notBelowExitNet()).isTrue();
        assertThat(views.get(0).effectiveFrom()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(views.get(0).effectiveTo()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(views.get(1).mode()).isNull();
        assertThat(views.get(1).upliftPercentPoints()).isEqualByComparingTo("7.0000");
        assertThat(views.get(2).effectivePriceLockUntil()).isEqualTo(LocalDate.of(2027, 3, 31));
        assertThat(views.get(3).scopeKind()).isEqualTo("RULES");
        assertThat(views.get(3).scopeRef()).isNull();
        server.verify();

        // Empty rung with no policy facts at all fails closed
        var emptyBuilder = RestClient.builder().baseUrl("http://cam.test");
        var emptyServer = MockRestServiceServer.bindTo(emptyBuilder).build();
        emptyServer.expect(requestTo(org.hamcrest.Matchers.containsString("/internal/v1/renewal-policies")))
                .andRespond(withSuccess("""
                        {"success":true,"data":[{"id":"55555555-5555-5555-5555-555555555555",
                        "scopeKind":"ACCOUNT","scopeRef":"cccccccc-cccc-cccc-cccc-cccccccccccc","policyVersion":1}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> new HttpRenewalPolicyClient(emptyBuilder.build())
                .fetchRungs(account, null, null, null))
                .isInstanceOf(BusinessException.class);
        emptyServer.verify();
    }
}

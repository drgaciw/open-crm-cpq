package com.opencrm.common.web;

import com.opencrm.common.event.EventCorrelation;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("DRG-303: correlationId over HTTP hops")
class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    private record Seen(String header, String mdc, String eventCorrelation) {
    }

    private Seen run(MockHttpServletRequest request, MockHttpServletResponse response) throws Exception {
        AtomicReference<Seen> seen = new AtomicReference<>();
        FilterChain chain = (req, res) -> seen.set(new Seen(
                res instanceof MockHttpServletResponse r ? r.getHeader(CorrelationIdFilter.HEADER) : null,
                MDC.get(CorrelationIdFilter.MDC_KEY),
                EventCorrelation.current().map(EventCorrelation.Context::correlationId).orElse(null)));
        filter.doFilter(request, response, chain);
        return seen.get();
    }

    @Test
    @DisplayName("an inbound X-Correlation-Id is kept, logged, echoed and carried into published events")
    void inboundIdIsPropagated() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/quotes");
        request.addHeader(CorrelationIdFilter.HEADER, "quote-7f3a");
        MockHttpServletResponse response = new MockHttpServletResponse();

        Seen seen = run(request, response);

        assertThat(seen.mdc()).isEqualTo("quote-7f3a");
        assertThat(seen.eventCorrelation()).isEqualTo("quote-7f3a");
        assertThat(seen.header()).isEqualTo("quote-7f3a");
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("quote-7f3a");
    }

    @Test
    @DisplayName("a request without one gets a new id")
    void missingIdIsMinted() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Seen seen = run(new MockHttpServletRequest("GET", "/api/v1/accounts"), response);

        assertThat(seen.mdc()).isNotBlank();
        assertThat(seen.eventCorrelation()).isEqualTo(seen.mdc());
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(seen.mdc());
    }

    @Test
    @DisplayName("an unsafe inbound value is replaced, so it cannot forge log lines")
    void unsafeIdIsReplaced() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/accounts");
        request.addHeader(CorrelationIdFilter.HEADER, "abc\n2026-12-05 INFO forged");
        MockHttpServletResponse response = new MockHttpServletResponse();

        Seen seen = run(request, response);

        assertThat(seen.mdc()).doesNotContain("\n").doesNotContain("forged").isNotBlank();
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(seen.mdc());
    }

    @Test
    @DisplayName("an over-long inbound value is replaced")
    void overLongIdIsReplaced() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "a".repeat(200));

        Seen seen = run(request, new MockHttpServletResponse());

        assertThat(seen.mdc()).hasSizeLessThanOrEqualTo(128).isNotEqualTo("a".repeat(200));
    }

    @Test
    @DisplayName("the MDC entry and correlation scope are cleared after the request, even when it fails")
    void contextIsClearedAfterwards() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "abc-123");
        FilterChain failing = (req, res) -> {
            throw new IllegalStateException("boom");
        };

        try {
            filter.doFilter(request, new MockHttpServletResponse(), failing);
        } catch (Exception expected) {
            // the request failed; the context must still be gone
        }

        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
        assertThat(EventCorrelation.current()).isEmpty();
    }

    @Test
    @DisplayName("servlet services get the filter registered ahead of Spring Security")
    void autoConfigurationRegistersTheFilterInServletApps() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CorrelationIdAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(FilterRegistrationBean.class);
                    FilterRegistrationBean<?> registration = ctx.getBean(FilterRegistrationBean.class);
                    assertThat(registration.getFilter()).isInstanceOf(CorrelationIdFilter.class);
                    // Spring Security's chain is registered at -100; correlation must already be set when it logs.
                    assertThat(registration.getOrder()).isLessThan(-100);
                });
    }

    @Test
    @DisplayName("opencrm.correlation.enabled=false turns the filter off")
    void canBeTurnedOff() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CorrelationIdAutoConfiguration.class))
                .withPropertyValues("opencrm.correlation.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(FilterRegistrationBean.class));
    }

    @Test
    @DisplayName("the id is also set as MDC traceId, which the GlobalExceptionHandlers put in error bodies")
    void traceIdMdcIsSetAndCleared() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "abc-123");
        AtomicReference<String> traceId = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> traceId.set(MDC.get(CorrelationIdFilter.TRACE_ID_MDC_KEY)));

        assertThat(traceId.get()).isEqualTo("abc-123");
        assertThat(MDC.get(CorrelationIdFilter.TRACE_ID_MDC_KEY)).isNull();
    }

    @Test
    @DisplayName("controllers read the resolved id from the request, not the raw header")
    void resolvedIdIsExposedOnTheRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "bad value\nforged");
        AtomicReference<String> resolved = new AtomicReference<>();
        AtomicReference<String> mdc = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            resolved.set(CorrelationIdFilter.resolvedId((jakarta.servlet.http.HttpServletRequest) req));
            mdc.set(MDC.get(CorrelationIdFilter.MDC_KEY));
        });

        assertThat(resolved.get()).isNotBlank().doesNotContain("forged").isEqualTo(mdc.get());
    }

    @Test
    @DisplayName("without the filter, resolvedId keeps a safe header and drops an unsafe or missing one")
    void resolvedIdWithoutTheFilter() {
        MockHttpServletRequest safe = new MockHttpServletRequest();
        safe.addHeader(CorrelationIdFilter.HEADER, "corr-1");
        MockHttpServletRequest unsafe = new MockHttpServletRequest();
        unsafe.addHeader(CorrelationIdFilter.HEADER, "a b");

        assertThat(CorrelationIdFilter.resolvedId(safe)).isEqualTo("corr-1");
        assertThat(CorrelationIdFilter.resolvedId(unsafe)).isNull();
        assertThat(CorrelationIdFilter.resolvedId(new MockHttpServletRequest())).isNull();
    }

    @Test
    @DisplayName("non-servlet contexts (the reactive gateway) do not get it")
    void notRegisteredOutsideServletApps() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CorrelationIdAutoConfiguration.class))
                .run(ctx -> assertThat(ctx).doesNotHaveBean(FilterRegistrationBean.class));
    }
}

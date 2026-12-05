package com.opencrm.common.web;

import com.opencrm.common.event.EventCorrelation;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/**
 * Sends the current {@link EventCorrelation} id as {@code X-Correlation-Id} on outbound service-to-service calls
 * (DRG-303). An id the caller set explicitly is left alone; outside any correlation scope nothing is added.
 * {@code OutboundAuth} applies it in both of its interceptors, so every OpenCRM {@code RestClient} carries it.
 */
public final class CorrelationIdPropagation {

    private CorrelationIdPropagation() {
    }

    /** A {@code RestClient} interceptor that only adds the header. */
    public static ClientHttpRequestInterceptor interceptor() {
        return (request, body, execution) -> {
            apply(request);
            return execution.execute(request, body);
        };
    }

    /** Adds the header to {@code request} when there is a current id and the header is not already set. */
    public static void apply(HttpRequest request) {
        if (request.getHeaders().getFirst(CorrelationIdFilter.HEADER) != null) {
            return;
        }
        EventCorrelation.current()
                .map(EventCorrelation.Context::correlationId)
                .ifPresent(id -> request.getHeaders().set(CorrelationIdFilter.HEADER, id));
    }
}

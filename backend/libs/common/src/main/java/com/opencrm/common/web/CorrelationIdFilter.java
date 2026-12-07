package com.opencrm.common.web;

import com.opencrm.common.event.EventCorrelation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Carries a correlation id across the HTTP hop into a service (DRG-303, ADR-018 D4).
 *
 * <p>For each request it takes the inbound {@code X-Correlation-Id}, or mints a UUID when there is none or the value
 * is not a plain token (so a caller cannot forge log lines through it). For the rest of the request the id is:
 * <ul>
 *   <li>in the SLF4J MDC as {@code correlationId}, and as {@code traceId}, which the services'
 *       {@code GlobalExceptionHandler}s put in error bodies;</li>
 *   <li>the request attribute {@link #REQUEST_ATTRIBUTE}; controllers read it through {@link #resolvedId} instead of
 *       the raw header;</li>
 *   <li>the active {@link EventCorrelation}, so events published through the outbox carry it on to the broker, and
 *       {@link CorrelationIdPropagation} sends it on outbound calls;</li>
 *   <li>echoed in the response's {@code X-Correlation-Id} header.</li>
 * </ul>
 * All of it is cleared when the request ends.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";
    /** The MDC key the services' {@code GlobalExceptionHandler}s read into {@code ApiResponse.traceId}. */
    public static final String TRACE_ID_MDC_KEY = "traceId";
    public static final String REQUEST_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".id";

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String correlationId = resolve(request.getHeader(HEADER));
        String previousCorrelation = MDC.get(MDC_KEY);
        String previousTrace = MDC.get(TRACE_ID_MDC_KEY);
        MDC.put(MDC_KEY, correlationId);
        MDC.put(TRACE_ID_MDC_KEY, correlationId);
        request.setAttribute(REQUEST_ATTRIBUTE, correlationId);
        response.setHeader(HEADER, correlationId);
        try (EventCorrelation.Scope ignored = EventCorrelation.begin(correlationId, null)) {
            chain.doFilter(request, response);
        } finally {
            restore(MDC_KEY, previousCorrelation);
            restore(TRACE_ID_MDC_KEY, previousTrace);
        }
    }

    /**
     * The correlation id for {@code request}: the one this filter resolved, or, when the filter did not run
     * ({@code opencrm.correlation.enabled=false}), a safe inbound header. {@code null} when there is neither.
     */
    public static String resolvedId(HttpServletRequest request) {
        if (request.getAttribute(REQUEST_ATTRIBUTE) instanceof String resolved) {
            return resolved;
        }
        return safeOrNull(request.getHeader(HEADER));
    }

    static String resolve(String inbound) {
        String safe = safeOrNull(inbound);
        return safe != null ? safe : UUID.randomUUID().toString();
    }

    static String safeOrNull(String inbound) {
        if (inbound == null) {
            return null;
        }
        String trimmed = inbound.trim();
        return SAFE.matcher(trimmed).matches() ? trimmed : null;
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previous);
        }
    }
}

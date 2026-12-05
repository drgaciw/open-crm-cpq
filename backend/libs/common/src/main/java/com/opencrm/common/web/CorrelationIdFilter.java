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
 *   <li>in the SLF4J MDC as {@code correlationId}, so every log line written while handling the request carries it;</li>
 *   <li>the active {@link EventCorrelation}, so events published through the outbox carry it on to the broker;</li>
 *   <li>echoed in the response's {@code X-Correlation-Id} header.</li>
 * </ul>
 * Both are cleared when the request ends.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String correlationId = resolve(request.getHeader(HEADER));
        String previousMdc = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, correlationId);
        response.setHeader(HEADER, correlationId);
        try (EventCorrelation.Scope ignored = EventCorrelation.begin(correlationId, null)) {
            chain.doFilter(request, response);
        } finally {
            if (previousMdc == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previousMdc);
            }
        }
    }

    static String resolve(String inbound) {
        if (inbound != null) {
            String trimmed = inbound.trim();
            if (SAFE.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }
}

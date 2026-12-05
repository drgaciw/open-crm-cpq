package com.opencrm.gateway.routes;

import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DRG-299 (BC-00-01): a request to an API version the gateway does not publish gets {@code 404} with a versioning
 * hint instead of a bare "Not Found".
 * <p>
 * It only acts on the {@code 404} raised when no handler matched the request, so it never shadows a route: a
 * version that gains routes later is served by them, and an upstream's own {@code 404} passes through untouched. It
 * runs after Spring Security, so an unauthenticated call still gets {@code 401}. Unmapped paths under a supported
 * version keep the default {@code 404}.
 */
@Component
@Order(-2) // before Boot's DefaultErrorWebExceptionHandler (-1)
public class UnregisteredApiVersionHandler implements WebExceptionHandler {

    /** Versions with routes under {@code /api/{version}/...}. */
    public static final List<String> SUPPORTED_VERSIONS = List.of("v1");

    public static final String ERROR_CODE = "API_VERSION_NOT_FOUND";

    private static final Pattern VERSIONED_API_PATH = Pattern.compile("^/api/(v\\d+)(/.*)?$");

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (!isNotFound(ex) || exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }
        Matcher matcher = VERSIONED_API_PATH.matcher(exchange.getRequest().getPath().value());
        if (!matcher.matches() || SUPPORTED_VERSIONS.contains(matcher.group(1))) {
            return Mono.error(ex);
        }
        String requested = matcher.group(1);
        String rest = matcher.group(2) == null ? "" : matcher.group(2);
        String current = SUPPORTED_VERSIONS.getLast();
        String hint = "API version " + requested + " is not published by this gateway. Supported versions: "
                + String.join(", ", SUPPORTED_VERSIONS) + ". Try /api/" + current + rest + ".";
        String body = "{\"error\":\"" + ERROR_CODE + "\""
                + ",\"status\":404"
                + ",\"requestedVersion\":\"" + json(requested) + "\""
                + ",\"supportedVersions\":[" + String.join(",", SUPPORTED_VERSIONS.stream().map(v -> "\"" + v + "\"").toList()) + "]"
                + ",\"hint\":\"" + json(hint) + "\"}";
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.NOT_FOUND);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private static boolean isNotFound(Throwable ex) {
        if (ex instanceof ResponseStatusException status) {
            HttpStatusCode code = status.getStatusCode();
            return code.value() == HttpStatus.NOT_FOUND.value();
        }
        return false;
    }

    /** Escapes a value for a JSON string literal. The path is percent-encoded already; this is belt and braces. */
    private static String json(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}

package com.opencrm.contract.renewal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * In-process HTTP wire double for {@code POST /internal/v1/pricing/renewals/resolve} used by CAM unit and
 * integration tests so every test exercises the real {@link RestPricingRenewalResolveClient} serialization,
 * {@code OutboundAuth} header attachment, and response/error parsing without a live {@code pricing-service} process.
 */
final class FakePricingResolveHttpServer {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final Map<String, Integer> RANK = Map.of(
            "CLAUSE", 0, "LINE", 1, "AGREEMENT", 2, "ACCOUNT", 3, "RULES", 4);

    private FakePricingResolveHttpServer() {
    }

    static RestPricingRenewalResolveClient client(boolean requireAuthHeader) {
        RestClient restClient = RestClient.builder()
                .baseUrl("http://pricing.test")
                .requestInterceptor(interceptor(requireAuthHeader))
                .build();
        return RestPricingRenewalResolveClient.forRestClient(restClient);
    }

    static ClientHttpRequestInterceptor interceptor(boolean requireAuthHeader) {
        return (request, body, execution) -> {
            if (requireAuthHeader) {
                String auth = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                if (auth == null || !auth.startsWith("Bearer ")) {
                    return jsonResponse(HttpStatus.UNAUTHORIZED,
                            "{\"success\":false,\"errorCode\":\"UNAUTHORIZED\",\"message\":\"Missing service bearer token\"}");
                }
            }
            if (!request.getURI().getPath().endsWith(RestPricingRenewalResolveClient.RESOLVE_PATH)) {
                return jsonResponse(HttpStatus.NOT_FOUND,
                        "{\"success\":false,\"errorCode\":\"NOT_FOUND\",\"message\":\"Unknown path\"}");
            }
            return handleResolve(body);
        };
    }

    private static MockClientHttpResponse handleResolve(byte[] body) throws IOException {
        JsonNode req = JSON.readTree(body);
        if (req.has("tenantId")) {
            return jsonResponse(HttpStatus.BAD_REQUEST,
                    "{\"success\":false,\"errorCode\":\"TENANT_OVERRIDE\",\"message\":\"tenantId forbidden\"}");
        }
        BigDecimal exitNet = req.path("exitNet").decimalValue();
        BigDecimal quantity = req.path("quantity").decimalValue();
        int termMonths = req.path("termMonths").asInt(12);
        LocalDate effectiveOn = req.hasNonNull("effectiveOn")
                ? LocalDate.parse(req.path("effectiveOn").asText())
                : null;
        boolean upliftAlreadyApplied = req.path("upliftAlreadyApplied").asBoolean(false);

        List<JsonNode> rungs = new java.util.ArrayList<>();
        if (req.path("rungs").isArray()) {
            for (JsonNode r : req.path("rungs")) {
                if (isEffective(r, effectiveOn)) {
                    rungs.add(r);
                }
            }
        }
        rungs.sort(Comparator.comparingInt(r -> RANK.getOrDefault(r.path("kind").asText(""), 99)));

        // Resolve per-field winners across CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES
        // (RULES supplies upliftPercentPoints only).
        FieldWin<String> mode = null;
        FieldWin<String> basis = null;
        FieldWin<BigDecimal> pct = null;
        FieldWin<BigDecimal> maxInc = null;
        FieldWin<BigDecimal> minInc = null;
        FieldWin<BigDecimal> minUnit = null;
        FieldWin<Boolean> notBelow = null;
        FieldWin<String> priceAsOf = null;
        FieldWin<BigDecimal> overrideUnit = null;
        FieldWin<LocalDate> lockUntil = null;

        for (JsonNode r : rungs) {
            String kind = r.path("kind").asText();
            String sourceId = r.path("sourceId").asText("rung-" + kind);
            boolean rules = "RULES".equals(kind);

            if (!rules && mode == null && r.hasNonNull("mode")) {
                mode = new FieldWin<>(r.path("mode").asText(), kind, sourceId);
            }
            if (!rules && basis == null && r.hasNonNull("basis")) {
                String rawBasis = r.path("basis").asText();
                if ("EXIT_NET".equals(rawBasis)) {
                    return jsonResponse(HttpStatus.BAD_REQUEST,
                            "{\"success\":false,\"errorCode\":\"INVALID_BASIS\",\"message\":\"EXIT_NET must be normalized to CONTRACTED_NET\"}");
                }
                basis = new FieldWin<>(rawBasis, kind, sourceId);
            }
            if (pct == null && r.hasNonNull("upliftPercentPoints")) {
                pct = new FieldWin<>(r.path("upliftPercentPoints").decimalValue(), kind, sourceId);
            }
            if (!rules && maxInc == null && r.hasNonNull("maxIncreasePct")) {
                maxInc = new FieldWin<>(r.path("maxIncreasePct").decimalValue(), kind, sourceId);
            }
            if (!rules && minInc == null && r.hasNonNull("minIncreasePct")) {
                minInc = new FieldWin<>(r.path("minIncreasePct").decimalValue(), kind, sourceId);
            }
            if (!rules && minUnit == null && r.hasNonNull("minUnitAmount")) {
                minUnit = new FieldWin<>(r.path("minUnitAmount").decimalValue(), kind, sourceId);
            }
            if (!rules && notBelow == null && r.hasNonNull("notBelowExitNet")) {
                notBelow = new FieldWin<>(r.path("notBelowExitNet").asBoolean(), kind, sourceId);
            }
            if (!rules && priceAsOf == null && r.hasNonNull("priceAsOf")) {
                priceAsOf = new FieldWin<>(r.path("priceAsOf").asText(), kind, sourceId);
            }
            if (!rules && overrideUnit == null && r.hasNonNull("overrideUnitAmount")) {
                overrideUnit = new FieldWin<>(r.path("overrideUnitAmount").decimalValue(), kind, sourceId);
            }
            if (!rules && lockUntil == null && r.hasNonNull("priceLockUntil")) {
                lockUntil = new FieldWin<>(LocalDate.parse(r.path("priceLockUntil").asText()), kind, sourceId);
            }
        }

        if (mode == null) {
            return jsonResponse(HttpStatus.UNPROCESSABLE_CONTENT,
                    "{\"success\":false,\"errorCode\":\"UNRESOLVED_RENEWAL_MODE\",\"message\":\"Renewal mode is unresolved\"}");
        }
        if ("START_FROM_SCRATCH".equals(mode.value())) {
            ObjectNode res = JSON.createObjectNode();
            res.put("resolution", "START_FROM_SCRATCH");
            res.putNull("unitPrice");
            res.putNull("extendedAmount");
            res.set("mode", fieldNode(mode));
            res.set("basis", fieldNode(new FieldWin<>("CURRENT_LIST", null, null)));
            res.set("priceAsOf", fieldNode(priceAsOf != null ? priceAsOf : new FieldWin<>("EFFECTIVE_DATE", null, null)));
            res.put("priceLocked", false);
            res.put("upliftAlreadyApplied", false);
            res.put("startFromScratch", true);
            return wrapSuccess(res);
        }

        boolean locked = lockUntil != null && effectiveOn != null && !effectiveOn.isAfter(lockUntil.value());
        if (locked || upliftAlreadyApplied) {
            BigDecimal held = exitNet.setScale(4, RoundingMode.HALF_UP);
            ObjectNode res = baseResolution("PRICED", held, quantity, termMonths, mode, basis, null, priceAsOf,
                    maxInc, minInc, minUnit, notBelow);
            res.put("priceLocked", locked);
            res.put("upliftAlreadyApplied", upliftAlreadyApplied);
            res.put("startFromScratch", false);
            return wrapSuccess(res);
        }

        BigDecimal candidateExact;
        if (overrideUnit != null) {
            candidateExact = overrideUnit.value();
        } else if ("SAME".equals(mode.value())) {
            candidateExact = exitNet;
        } else if ("UPLIFT_PCT".equals(mode.value())) {
            if (pct == null) {
                return jsonResponse(HttpStatus.UNPROCESSABLE_CONTENT,
                        "{\"success\":false,\"errorCode\":\"UNRESOLVED_UPLIFT\",\"message\":\"Renewal uplift percent is missing\"}");
            }
            candidateExact = exitNet.multiply(BigDecimal.ONE.add(pct.value().movePointLeft(2)));
        } else {
            return jsonResponse(HttpStatus.UNPROCESSABLE_CONTENT,
                    "{\"success\":false,\"errorCode\":\"MODE_OUT_OF_SLICE\",\"message\":\"Unsupported mode\"}");
        }

        BigDecimal capExact = maxInc != null
                ? exitNet.multiply(BigDecimal.ONE.add(maxInc.value().movePointLeft(2)))
                : null;
        BigDecimal normalizedCap = capExact == null ? null : capExact.setScale(4, RoundingMode.FLOOR);

        BigDecimal floorExact = null;
        if (notBelow == null || Boolean.TRUE.equals(notBelow.value())) {
            floorExact = exitNet;
        }
        if (minInc != null) {
            BigDecimal minIncAmt = exitNet.multiply(BigDecimal.ONE.add(minInc.value().movePointLeft(2)));
            floorExact = floorExact == null ? minIncAmt : floorExact.max(minIncAmt);
        }
        if (minUnit != null) {
            floorExact = floorExact == null ? minUnit.value() : floorExact.max(minUnit.value());
        }
        BigDecimal normalizedFloor = floorExact == null ? null : floorExact.setScale(4, RoundingMode.CEILING);

        if (normalizedCap != null && normalizedFloor != null && normalizedFloor.compareTo(normalizedCap) > 0) {
            return conflictResponse(mode, normalizedCap, normalizedFloor);
        }

        BigDecimal normalizedCandidate = candidateExact.setScale(4, RoundingMode.HALF_UP);
        if (overrideUnit != null || "SAME".equals(mode.value())) {
            if ((normalizedCap != null && normalizedCandidate.compareTo(normalizedCap) > 0)
                    || (normalizedFloor != null && normalizedCandidate.compareTo(normalizedFloor) < 0)) {
                return conflictResponse(mode, normalizedCap, normalizedFloor);
            }
        }

        BigDecimal unit = normalizedCandidate;
        boolean capApplied = false;
        boolean floorApplied = false;
        if (normalizedCap != null && unit.compareTo(normalizedCap) > 0) {
            unit = normalizedCap;
            capApplied = true;
        }
        if (normalizedFloor != null && unit.compareTo(normalizedFloor) < 0) {
            unit = normalizedFloor;
            floorApplied = true;
        }

        ObjectNode res = baseResolution("PRICED", unit, quantity, termMonths, mode, basis, pct, priceAsOf,
                maxInc, minInc, minUnit, notBelow);
        if (normalizedCap != null) {
            res.set("capBound", boundNode(capExact, normalizedCap));
        }
        if (normalizedFloor != null) {
            res.set("floorBound", boundNode(floorExact, normalizedFloor));
        }
        if (capApplied) {
            res.set("capApplied", boundNode(capExact, normalizedCap));
        } else {
            res.putNull("capApplied");
        }
        if (floorApplied) {
            res.set("floorApplied", boundNode(floorExact, normalizedFloor));
        } else {
            res.putNull("floorApplied");
        }
        res.put("priceLocked", false);
        res.put("upliftAlreadyApplied", false);
        res.put("startFromScratch", false);
        return wrapSuccess(res);
    }

    private static boolean isEffective(JsonNode rung, LocalDate effectiveOn) {
        if (effectiveOn == null) {
            return true;
        }
        if (rung.hasNonNull("effectiveFrom") && effectiveOn.isBefore(LocalDate.parse(rung.path("effectiveFrom").asText()))) {
            return false;
        }
        return !rung.hasNonNull("effectiveTo") || !effectiveOn.isAfter(LocalDate.parse(rung.path("effectiveTo").asText()));
    }

    private static ObjectNode baseResolution(
            String outcome, BigDecimal unit, BigDecimal quantity, int termMonths,
            FieldWin<String> mode, FieldWin<String> basis, FieldWin<BigDecimal> pct, FieldWin<String> priceAsOf,
            FieldWin<BigDecimal> maxInc, FieldWin<BigDecimal> minInc, FieldWin<BigDecimal> minUnit,
            FieldWin<Boolean> notBelow) {
        ObjectNode res = JSON.createObjectNode();
        res.put("resolution", outcome);
        res.put("unitPrice", unit);
        res.put("extendedAmount", unit.multiply(quantity).multiply(BigDecimal.valueOf(termMonths))
                .setScale(2, RoundingMode.HALF_UP));
        res.set("mode", fieldNode(mode));
        res.set("basis", fieldNode(basis != null ? basis : new FieldWin<>("CONTRACTED_NET", null, null)));
        if (pct != null) {
            res.set("percentPoints", fieldNode(pct));
        }
        if (maxInc != null) {
            res.set("maxIncreasePct", fieldNode(maxInc));
        }
        if (minInc != null) {
            res.set("minIncreasePct", fieldNode(minInc));
        }
        if (minUnit != null) {
            res.set("minUnitAmount", fieldNode(minUnit));
        }
        if (notBelow != null) {
            res.set("notBelowExitNet", fieldNode(notBelow));
        }
        res.set("priceAsOf", fieldNode(priceAsOf != null ? priceAsOf : new FieldWin<>("EFFECTIVE_DATE", null, null)));
        return res;
    }

    private static MockClientHttpResponse conflictResponse(
            FieldWin<String> mode, BigDecimal cap, BigDecimal floor) throws IOException {
        ObjectNode res = JSON.createObjectNode();
        res.put("resolution", "PRICE_PROTECTION_CONFLICT");
        res.putNull("unitPrice");
        res.set("mode", fieldNode(mode));
        if (cap != null) {
            res.set("capBound", boundNode(cap, cap));
        }
        if (floor != null) {
            res.set("floorBound", boundNode(floor, floor));
        }
        return wrapSuccess(res);
    }

    private static ObjectNode fieldNode(FieldWin<?> win) {
        ObjectNode node = JSON.createObjectNode();
        if (win.value() instanceof BigDecimal bd) {
            node.put("value", bd);
        } else if (win.value() instanceof Boolean b) {
            node.put("value", b);
        } else if (win.value() != null) {
            node.put("value", win.value().toString());
        } else {
            node.putNull("value");
        }
        if (win.rung() == null) {
            node.putNull("rung");
        } else {
            node.put("rung", win.rung());
        }
        if (win.sourceId() == null) {
            node.putNull("sourceId");
        } else {
            node.put("sourceId", win.sourceId());
        }
        return node;
    }

    private static ObjectNode boundNode(BigDecimal exact, BigDecimal normalized) {
        ObjectNode node = JSON.createObjectNode();
        node.put("exact", exact);
        node.put("normalized", normalized);
        return node;
    }

    private static MockClientHttpResponse wrapSuccess(ObjectNode resolution) throws IOException {
        ObjectNode data = JSON.createObjectNode();
        data.put("preview", true);
        data.put("apiVersion", "v1");
        data.set("resolution", resolution);
        ObjectNode root = JSON.createObjectNode();
        root.put("success", true);
        root.set("data", data);
        return jsonResponse(HttpStatus.OK, JSON.writeValueAsString(root));
    }

    private static MockClientHttpResponse jsonResponse(HttpStatus status, String body) {
        MockClientHttpResponse response = new MockClientHttpResponse(
                body.getBytes(StandardCharsets.UTF_8), status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return response;
    }

    private record FieldWin<T>(T value, String rung, String sourceId) {
    }
}

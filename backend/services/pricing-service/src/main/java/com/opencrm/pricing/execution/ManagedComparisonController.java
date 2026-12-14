package com.opencrm.pricing.execution;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.managed.ManagedPolicyController;
import com.opencrm.pricing.managed.PolicyRegistry;
import com.opencrm.pricing.pooling.PoolAccess;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Compare an authorized snapshot against ordinary pricing without an audit or a quote write. */
@RestController
@RequestMapping(ManagedPolicyController.PATH)
@RequiredArgsConstructor
public class ManagedComparisonController {
    private final PricingExecutionService pricing;
    private final PolicyRegistry registry;
    private final ObjectMapper json;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Row(PricingResult baseline, PricingResult candidate, BigDecimal delta, String currency, String error) {}
    public record Comparison(List<Row> results, Map<String, BigDecimal> totals, boolean liveEnabled) {}

    @PostMapping("/{id}/compare")
    public ApiResponse<Comparison> compare(@PathVariable long id, @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || !body.path("contexts").isArray() || body.path("contexts").isEmpty()) {
            throw new BusinessException("Provide at least one pricing context", HttpStatus.BAD_REQUEST, "INVALID_CONTEXT");
        }
        for (var name : body.propertyNames()) {
            if (!"digest".equals(name) && !"contexts".equals(name)) {
                throw new BusinessException("Only digest and contexts are accepted",
                        HttpStatus.BAD_REQUEST, PolicyRegistry.IDENTITY_NOT_ACCEPTED);
            }
        }
        String digest = body.path("digest").textValue();
        if (digest == null || digest.isBlank()) {
            throw new BusinessException("Digest is required", HttpStatus.BAD_REQUEST, PolicyRegistry.DIGEST_REQUIRED);
        }
        var revision = registry.candidate(id, digest);
        String token = registry.beginComparison(id, digest);
        var rows = new ArrayList<Row>();
        var totals = new LinkedHashMap<String, BigDecimal>();
        boolean matched = false;
        for (var input : body.path("contexts")) {
            String currency = input.path("currency").asText("").trim().toUpperCase(Locale.ROOT);
            try {
                CurrencyRounding.fractionDigitsOf(currency);
                var context = json.treeToValue(input, PricingContext.class);
                context.setCurrency(currency);
                PoolAccess.rejectPublic(context);
                var pair = pricing.comparePolicy(context, revision);
                BigDecimal delta = pair.candidate().getWaterfall().getNetPrice()
                        .subtract(pair.baseline().getWaterfall().getNetPrice());
                rows.add(new Row(pair.baseline(), pair.candidate(), delta, currency, null));
                totals.merge(currency, delta, BigDecimal::add);
                matched |= pair.matched();
            } catch (BusinessException ex) {
                rows.add(new Row(null, null, null, currency, ex.getErrorCode() + ": " + ex.getMessage()));
            } catch (tools.jackson.core.JacksonException | IllegalArgumentException ex) {
                rows.add(new Row(null, null, null, currency, "Check the pricing context and ISO currency code."));
            }
        }
        if (rows.stream().allMatch(row -> row.error() == null)) {
            if (!matched) {
                throw new BusinessException("No line matched this revision. Check dates, scope, line type, term and quantity.",
                        HttpStatus.UNPROCESSABLE_CONTENT, "MANAGED_COMPARISON_NO_MATCH");
            }
            registry.recordComparison(id, digest, token);
        }
        return ApiResponse.success(new Comparison(rows, totals, registry.liveEnabled()));
    }
}

package com.opencrm.pricing.allocation;

import com.opencrm.pricing.pooling.PoolLine;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/** Trusted quote manifests until the quote owner supplies a versioned reader. Never bind these from HTTP. */
@Component
@Getter
@Setter
@ConfigurationProperties("opencrm.pricing.allocation")
public class DealAllocationProperties {
    private boolean enabled;
    private List<Quote> quotes = List.of();

    public enum Eligibility { ELIGIBLE, LOCKED, PASS_THROUGH, INELIGIBLE }

    /** One extended charge per dated period. The pool member ID is unique across periods. */
    public record Item(String lineId, String sku, int quantity, Eligibility eligibility, PoolLine pool) {
        public Item {
            if (lineId == null || lineId.isBlank() || sku == null || sku.isBlank() || quantity <= 0
                    || eligibility == null || pool == null || pool.start() == null) {
                throw new IllegalArgumentException("Incomplete commercial allocation line");
            }
        }
    }

    public record Quote(String tenantId, String quoteId, String version, String account, String currency, String region,
                        LocalDate pricingDate, LocalDate termStartDate, int durationInMonths, List<Item> items) {
        public Quote {
            if (List.of(tenantId, quoteId, version, account, currency, region).stream().anyMatch(String::isBlank)
                    || pricingDate == null || termStartDate == null || durationInMonths < 1 || items.isEmpty()) {
                throw new IllegalArgumentException("Incomplete commercial quote");
            }
            var order = Comparator.comparing(Item::lineId).thenComparing(item -> item.pool().start());
            items = items.stream().sorted(order).toList();
            for (int i = 1; i < items.size(); i++) {
                if (order.compare(items.get(i - 1), items.get(i)) == 0) {
                    throw new IllegalArgumentException("Duplicate allocation line and period");
                }
            }
        }
    }
}

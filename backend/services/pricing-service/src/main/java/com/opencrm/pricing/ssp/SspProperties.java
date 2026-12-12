package com.opencrm.pricing.ssp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

/** Finance publishes whole releases through controlled deployment configuration. Off and empty by default. */
@ConfigurationProperties("opencrm.pricing.ssp")
record SspProperties(boolean enabled, List<Release> releases) {
    SspProperties {
        releases = releases == null ? List.of() : List.copyOf(releases);
    }

    record Release(String tenantId, String version, boolean financeApproved, String approvalRef, List<Entry> entries) {
        Release {
            if (blank(tenantId) || blank(version) || (financeApproved && blank(approvalRef))) {
                throw new IllegalArgumentException("SSP releases require tenant, version and evidence of approval");
            }
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    record Entry(String productExternalId, String unit, String currencyCode, String segment,
                 LocalDate validFrom, LocalDate validTo, BigDecimal ssp, String source) {
        Entry {
            if (blank(productExternalId) || blank(unit) || blank(currencyCode) || blank(source)
                    || (segment != null && segment.isBlank()) || validFrom == null
                    || (validTo != null && validTo.isBefore(validFrom))) {
                throw new IllegalArgumentException("Invalid SSP key, source or effective period");
            }
            int scale = Currency.getInstance(currencyCode).getDefaultFractionDigits();
            if (scale < 0 || ssp == null || ssp.signum() <= 0 || ssp.stripTrailingZeros().scale() > scale) {
                throw new IllegalArgumentException("SSP must be positive and exact in currency minor units");
            }
            ssp = ssp.setScale(scale);
        }

        boolean matches(SspRequest.Obligation obligation, String currency, LocalDate date) {
            return productExternalId.equals(obligation.productExternalId()) && unit.equals(obligation.unit())
                    && currencyCode.equals(currency) && Objects.equals(segment, obligation.segment())
                    && !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

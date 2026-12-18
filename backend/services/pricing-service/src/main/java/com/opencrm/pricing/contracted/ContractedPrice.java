package com.opencrm.pricing.contracted;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-436 contracted price: the negotiated unit price of one SKU for one account in one currency, valid for
 * {@code [validFrom, validTo]} (inclusive, open when {@code validTo} is null). Recorded values never change.
 * Overlapping live windows for one customer, product and currency are rejected by the V17 exclusion constraint.
 */
@Entity
@Table(name = "contracted_prices")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class ContractedPrice extends BaseEntity {
    @java.io.Serial
    private static final long serialVersionUID = -7032160229768696678L;

    @Column(name = "customer_external_id", nullable = false, updatable = false)
    private String customerExternalId;

    @Column(name = "product_external_id", nullable = false, updatable = false)
    private String productExternalId;

    @Column(name = "currency_code", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(name = "unit_price", nullable = false, updatable = false, precision = 19, scale = 6)
    private BigDecimal unitPrice;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    /** Inclusive; null = open-ended. */
    @Column(name = "valid_to", updatable = false)
    private LocalDate validTo;

    @Column(name = "agreement_reference", updatable = false)
    private String agreementReference;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "application_mode", nullable = false, updatable = false, length = 16)
    @Builder.Default
    private ContractedPriceApplicationMode applicationMode = ContractedPriceApplicationMode.FINAL;

    @Column(name = "allowed_adjustments", updatable = false)
    private String allowedAdjustments;
}

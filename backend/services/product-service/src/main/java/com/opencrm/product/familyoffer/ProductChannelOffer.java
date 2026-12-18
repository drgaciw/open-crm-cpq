package com.opencrm.product.familyoffer;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

/**
 * DRG-1065 (N3.1..N3.2): Layer 3 — Dated commercial channel offer referencing a {@link ProductSellableVariant},
 * keeping currency amounts in Pricing via {@code priceBookRef} and supporting independent withdrawal cutoffs
 * and partner/dealer account authorization.
 */
@Entity
@Table(name = "product_channel_offers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductChannelOffer extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "variant_id", nullable = false)
    private Long variantId;

    @Column(name = "offer_code", nullable = false, length = 128)
    private String offerCode;

    @Column(name = "offer_version", nullable = false)
    @Builder.Default
    private int offerVersion = 1;

    @Column(name = "channel", nullable = false, length = 64)
    private String channel;

    @Column(name = "market", nullable = false, length = 64)
    private String market;

    @Column(name = "term_code", nullable = false, length = 64)
    private String termCode;

    @Column(name = "assortment", length = 128)
    private String assortment;

    @Column(name = "localized_content_json", columnDefinition = "TEXT")
    private String localizedContentJson;

    @Column(name = "price_book_ref", nullable = false, length = 128)
    private String priceBookRef;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "ACTIVE";

    @Column(name = "requires_partner_auth", nullable = false)
    @Builder.Default
    private boolean requiresPartnerAuth = false;

    @Column(name = "authorized_partner_accounts_json", columnDefinition = "TEXT")
    private String authorizedPartnerAccountsJson;
}

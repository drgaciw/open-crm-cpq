package com.opencrm.product.sellpermission;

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
 * DRG-418 (A1.1..A1.2): Dated commercial sell permissions separated from product lifecycle status.
 */
@Entity
@Table(name = "product_sell_permissions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductSellPermission extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "successor_product_id")
    private Long successorProductId;

    @Column(name = "new_sales_allowed", nullable = false)
    @Builder.Default
    private boolean newSalesAllowed = true;

    @Column(name = "new_sales_effective_from")
    private LocalDate newSalesEffectiveFrom;

    @Column(name = "new_sales_cutoff_date")
    private LocalDate newSalesCutoffDate;

    @Column(name = "new_sales_exception_intent", length = 64)
    private String newSalesExceptionIntent;

    @Column(name = "renewals_allowed", nullable = false)
    @Builder.Default
    private boolean renewalsAllowed = true;

    @Column(name = "renewals_cutoff_date")
    private LocalDate renewalsCutoffDate;

    @Column(name = "co_terms_allowed", nullable = false)
    @Builder.Default
    private boolean coTermsAllowed = true;

    @Column(name = "co_terms_cutoff_date")
    private LocalDate coTermsCutoffDate;

    @Column(name = "expansion_allowed", nullable = false)
    @Builder.Default
    private boolean expansionAllowed = true;

    @Column(name = "expansion_cutoff_date")
    private LocalDate expansionCutoffDate;

    @Column(name = "support_allowed", nullable = false)
    @Builder.Default
    private boolean supportAllowed = true;

    @Column(name = "support_cutoff_date")
    private LocalDate supportCutoffDate;

    @Column(name = "require_incumbent_entitlement", nullable = false)
    @Builder.Default
    private boolean requireIncumbentEntitlement = false;
}

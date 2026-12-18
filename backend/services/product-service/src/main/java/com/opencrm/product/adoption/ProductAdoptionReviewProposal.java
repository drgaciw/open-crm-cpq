package com.opencrm.product.adoption;

import com.opencrm.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * DRG-1068 (N6.2): Deduplicated human-review proposal ({@code FIX}, {@code PROMOTE}, {@code MIGRATE}, {@code SUNSET})
 * created without triggering any automated migration job or product lifecycle mutation.
 */
@Entity
@Table(name = "product_adoption_review_proposals")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductAdoptionReviewProposal extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "release_id", nullable = false, length = 64)
    private String releaseId;

    @Column(name = "offer_sku", nullable = false, length = 100)
    private String offerSku;

    @Column(name = "proposal_action", nullable = false, length = 32)
    private String proposalAction;

    @Column(name = "dedup_key", nullable = false, length = 256)
    private String dedupKey;

    @Column(name = "summary_json", nullable = false, columnDefinition = "TEXT")
    private String summaryJson;

    @Column(name = "renewal_contract_count", nullable = false)
    @Builder.Default
    private int renewalContractCount = 0;

    @Column(name = "contested_hold_count", nullable = false)
    @Builder.Default
    private int contestedHoldCount = 0;

    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "OPEN";
}

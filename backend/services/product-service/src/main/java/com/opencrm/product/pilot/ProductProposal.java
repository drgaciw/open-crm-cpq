package com.opencrm.product.pilot;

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
import lombok.Setter;

import java.time.LocalDate;

/**
 * DRG-1067 (N5.1..N5.2): Consolidated product proposal tracking problem, owner, target segment,
 * commercial model, success metric, baseline, review date, stop condition, and linked source requests.
 */
@Entity
@Table(name = "product_proposals")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductProposal extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "capability_key", nullable = false, length = 128)
    private String capabilityKey;

    @Column(name = "linked_sku", length = 100)
    private String linkedSku;

    @Column(name = "customer_problem", nullable = false, columnDefinition = "TEXT")
    private String customerProblem;

    @Column(name = "owner_id", length = 128)
    private String ownerId;

    @Column(name = "target_segment", length = 128)
    private String targetSegment;

    @Column(name = "proposed_commercial_model", length = 128)
    private String proposedCommercialModel;

    @Column(name = "success_metric", length = 256)
    private String successMetric;

    @Column(name = "baseline", length = 256)
    private String baseline;

    @Column(name = "review_date")
    private LocalDate reviewDate;

    @Column(name = "stop_condition", length = 512)
    private String stopCondition;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 32)
    @Builder.Default
    private ProposalDecision decision = ProposalDecision.INTAKE;

    @Column(name = "source_references_json", nullable = false, columnDefinition = "TEXT")
    private String sourceReferencesJson;

    @Column(name = "pilot_scope_json", columnDefinition = "TEXT")
    private String pilotScopeJson;
}

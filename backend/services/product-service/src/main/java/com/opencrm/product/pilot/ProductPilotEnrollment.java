package com.opencrm.product.pilot;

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
 * DRG-1067 (N5.2): Per-account pilot enrollment record scoped strictly to eligible accounts and dates.
 */
@Entity
@Table(name = "product_pilot_enrollments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductPilotEnrollment extends BaseEntity {

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "proposal_id", nullable = false)
    private Long proposalId;

    @Column(name = "account_id", nullable = false, length = 128)
    private String accountId;

    @Column(name = "eligible", nullable = false)
    private boolean eligible;

    @Column(name = "pilot_start_date", nullable = false)
    private LocalDate pilotStartDate;

    @Column(name = "pilot_end_date", nullable = false)
    private LocalDate pilotEndDate;

    @Column(name = "status", nullable = false, length = 32)
    private String status;
}

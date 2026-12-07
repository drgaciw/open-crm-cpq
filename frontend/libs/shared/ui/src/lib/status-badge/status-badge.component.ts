import { Component, ChangeDetectionStrategy, input, computed } from '@angular/core';
import { MatChipsModule } from '@angular/material/chips';
import {
  LeadStatus,
  DealStage,
  QuoteStatus,
  QUOTE_STATUS_LABELS,
  CRM_STATUS_TONES,
  CrmStatusToneName,
  STAGE_LABELS,
} from '@frontend/shared-models';

export type StatusType = 'lead' | 'deal' | 'product' | 'quote';

export type ProductStatusBadge =
  | 'DRAFT'
  | 'ACTIVE'
  | 'DEPRECATED'
  | 'RETIRED';

interface StatusConfig {
  tone: CrmStatusToneName;
  label: string;
}

const pill = (tone: CrmStatusToneName, label: string): StatusConfig => ({ tone, label });

/** `PENDING_APPROVAL` -> `Pending Approval`; used for statuses without a curated label. */
export function humanizeStatus(value: string): string {
  return String(value ?? '')
    .trim()
    .toLowerCase()
    .split(/[_\s-]+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ');
}

/**
 * SLDS 2-style status pill for lead, deal, product, and quote statuses: fully rounded, light tone
 * container fill, ink text (contrast-safe on every container) and a faint 1px tone border.
 * Tones resolve through UI-CRM-SLDS `--crm-*` tokens (see CRM_STATUS_TONES).
 *
 * The host stays a `mat-chip`: browser UAT locates detail-page status chips by that tag.
 */
@Component({
  selector: 'app-status-badge',
  standalone: true,
  imports: [MatChipsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-chip
      class="status-badge status-badge--pill"
      disableRipple
      [attr.data-tone]="statusConfig().tone"
      [style.--crm-status-badge-fill]="toneColors().container"
      [style.--crm-status-badge-tone]="toneColors().ink"
    >
      {{ statusConfig().label }}
    </mat-chip>
  `,
  styles: [`
    :host {
      display: inline-flex;
      vertical-align: middle;
    }

    .status-badge {
      --mat-chip-container-height: 22px;
      --mat-chip-container-shape-radius: var(--crm-radius-badge, 15rem);
      --mat-chip-elevated-container-color: var(--crm-status-badge-fill);
      --mat-chip-label-text-color: var(--crm-color-ink, #181818);
      --mat-chip-label-text-size: var(--crm-font-size-xs, 12px);
      --mat-chip-label-text-weight: var(--crm-font-weight-semibold, 600);
      --mat-chip-label-text-line-height: 18px;
      --mat-chip-label-text-tracking: 0;
      --mat-chip-outline-width: 0;
      --mat-chip-hover-state-layer-opacity: 0;
      --mat-chip-focus-state-layer-opacity: 0;
      height: 22px;
      min-height: 22px;
      border-radius: var(--crm-radius-badge, 15rem);
      background-color: var(--crm-status-badge-fill);
      color: var(--crm-color-ink, #181818);
      box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--crm-status-badge-tone) 35%, transparent);
      font-size: var(--crm-font-size-xs, 12px);
      font-weight: var(--crm-font-weight-semibold, 600);
      letter-spacing: 0;
      white-space: nowrap;
      cursor: default;
    }

    :host ::ng-deep .status-badge .mat-mdc-chip-action {
      padding-left: var(--crm-space-sm, 8px);
      padding-right: var(--crm-space-sm, 8px);
    }

    :host ::ng-deep .status-badge .mat-mdc-chip-action-label {
      padding: 0;
    }
  `],
})
export class StatusBadgeComponent {
  status = input.required<string>();
  type = input.required<StatusType>();

  /** Ink + container token references for the resolved tone. */
  readonly toneColors = computed(() => CRM_STATUS_TONES[this.statusConfig().tone]);

  statusConfig = computed(() => {
    const statusValue = this.status();
    const typeValue = this.type();

    if (typeValue === 'lead') {
      return this.getLeadStatusConfig(statusValue as LeadStatus);
    }
    if (typeValue === 'product') {
      return this.getProductStatusConfig(statusValue as ProductStatusBadge);
    }
    if (typeValue === 'quote') {
      return this.getQuoteStatusConfig(statusValue as QuoteStatus);
    }
    return this.getDealStageConfig(statusValue as DealStage);
  });

  private getLeadStatusConfig(status: LeadStatus): StatusConfig {
    const configs: Record<LeadStatus, StatusConfig> = {
      NEW: pill('info', 'New'),
      CONTACTED: pill('infoStrong', 'Contacted'),
      QUALIFIED: pill('accent', 'Qualified'),
      UNQUALIFIED: pill('warning', 'Unqualified'),
      CONVERTED: pill('success', 'Converted'),
      LOST: pill('danger', 'Lost'),
    };

    return configs[status] || pill('muted', humanizeStatus(status));
  }

  private getDealStageConfig(stage: DealStage): StatusConfig {
    const configs: Record<DealStage, StatusConfig> = {
      PROSPECTING: pill('info', STAGE_LABELS['PROSPECTING'] ?? 'Prospecting'),
      QUALIFICATION: pill('infoStrong', STAGE_LABELS['QUALIFICATION'] ?? 'Qualification'),
      NEEDS_ANALYSIS: pill('teal', STAGE_LABELS['NEEDS_ANALYSIS'] ?? 'Needs Analysis'),
      PROPOSAL: pill('warning', STAGE_LABELS['PROPOSAL'] ?? 'Proposal'),
      NEGOTIATION: pill('accent', STAGE_LABELS['NEGOTIATION'] ?? 'Negotiation'),
      WON: pill('success', STAGE_LABELS['WON'] ?? 'Won'),
      LOST: pill('danger', STAGE_LABELS['LOST'] ?? 'Lost'),
    };

    return configs[stage] || pill('muted', humanizeStatus(stage));
  }

  private getProductStatusConfig(status: ProductStatusBadge): StatusConfig {
    const configs: Record<ProductStatusBadge, StatusConfig> = {
      DRAFT: pill('muted', 'Draft'),
      ACTIVE: pill('success', 'Active'),
      DEPRECATED: pill('warning', 'Deprecated'),
      RETIRED: pill('danger', 'Retired'),
    };

    return configs[status] || pill('muted', humanizeStatus(status));
  }

  private getQuoteStatusConfig(status: QuoteStatus): StatusConfig {
    const configs: Record<QuoteStatus, StatusConfig> = {
      DRAFT: pill('muted', QUOTE_STATUS_LABELS.DRAFT),
      IN_REVIEW: pill('info', QUOTE_STATUS_LABELS.IN_REVIEW),
      PENDING_APPROVAL: pill('warning', QUOTE_STATUS_LABELS.PENDING_APPROVAL),
      APPROVED: pill('success', QUOTE_STATUS_LABELS.APPROVED),
      SENT: pill('teal', QUOTE_STATUS_LABELS.SENT),
      ACCEPTED: pill('successStrong', QUOTE_STATUS_LABELS.ACCEPTED),
      EXPIRED: pill('neutral', QUOTE_STATUS_LABELS.EXPIRED),
      CANCELLED: pill('muted', QUOTE_STATUS_LABELS.CANCELLED),
      REJECTED: pill('danger', QUOTE_STATUS_LABELS.REJECTED),
    };

    return configs[status] || pill('muted', humanizeStatus(status));
  }
}

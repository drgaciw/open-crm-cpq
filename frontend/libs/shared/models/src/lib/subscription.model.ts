/**
 * Subscription / contract-commitment models.
 * Mirrors: com.opencrm.contract.dto.SubscriptionDto (contract-asset-management).
 *
 * Browser OHS: GET /api/v1/subscriptions (gateway → CAM), shown read-only by
 * @frontend/cpq-contracts at /contracts (DRG-761). Amendments remain
 * unreleased on the gateway; see amendment.model.ts for typed future UI.
 */

/** Mirrors: com.opencrm.contract.domain.SubscriptionStatus */
export type SubscriptionStatus =
  | 'PENDING'
  | 'ACTIVE'
  | 'SUSPENDED'
  | 'CANCELLED'
  | 'EXPIRED';

export const SUBSCRIPTION_STATUSES: readonly SubscriptionStatus[] = [
  'PENDING',
  'ACTIVE',
  'SUSPENDED',
  'CANCELLED',
  'EXPIRED',
] as const;

export const SUBSCRIPTION_STATUS_LABELS: Record<SubscriptionStatus, string> = {
  PENDING: 'Pending',
  ACTIVE: 'Active',
  SUSPENDED: 'Suspended',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
};

export function isSubscriptionStatus(value: unknown): value is SubscriptionStatus {
  return typeof value === 'string' && (SUBSCRIPTION_STATUSES as readonly string[]).includes(value);
}

/**
 * Mirrors: com.opencrm.contract.dto.SubscriptionDto
 * Returned by GET /api/v1/subscriptions, GET /api/v1/subscriptions/:id
 */
export interface SubscriptionDto {
  id: number;
  uuid: string;
  /** DRG-1020: nullable CAM ContractHeader UUID for linking amendments. */
  contractId?: string | null;
  subscriptionNumber?: string;
  customerId?: string;
  quoteId?: string;
  status: SubscriptionStatus;
  planName?: string;
  startDate?: string;
  endDate?: string;
  renewalDate?: string;
  mrr?: number;
  arr?: number;
  currencyCode?: string;
  usageBand?: string;
  erpSyncStatus?: string;
  erpSubscriptionId?: string;
  createdAt?: string;
  updatedAt?: string;
  createdBy?: string;
  updatedBy?: string;
  version?: number;
  /** DRG-469 AC-2: single GET only. Whole months start..end; absent when not whole. */
  termMonths?: number;
  /** DRG-469 AC-2: single GET only. Accepted lines from stored rate periods. */
  lines?: SubscriptionLineDto[];
  /** DRG-469 AC-2: single GET only. Absent for a flat (non-ramp) subscription. */
  rampSchedule?: SubscriptionRampScheduleDto;
}

/**
 * Mirrors: com.opencrm.contract.dto.SubscriptionLineDto (DRG-469 AC-2).
 * contractLineId is the canonical contract_lines id when one exists, else null.
 */
export interface SubscriptionLineDto {
  acceptedLineUuid: string;
  contractLineId: string | null;
  productExternalId: string | null;
  productName: string | null;
  quantity: number | null;
  billingFrequency: string | null;
}

/** Mirrors: com.opencrm.contract.dto.RampScheduleDto.Period */
export interface SubscriptionRampPeriodDto {
  sequence?: number;
  startMonth?: number;
  months?: number;
  startDate?: string;
  endDate?: string;
  contractedEndDate?: string;
  quantity?: number;
  netUnitPrice?: number;
  netMonthly?: number;
  periodAmount?: number;
  grossPeriodAmount?: number;
  migrationCredit?: number;
  applied: boolean;
  retired: boolean;
}

/** Mirrors: com.opencrm.contract.dto.RampScheduleDto.Line */
export interface SubscriptionRampLineDto {
  acceptedLineUuid: string;
  productExternalId: string | null;
  productName: string | null;
  provenance: string | null;
  productType: string | null;
  lineItemType: string | null;
  billingFrequency: string | null;
  billingAnchorDate: string | null;
  periods: SubscriptionRampPeriodDto[];
  canonicalContractLineId?: string;
}

/**
 * Mirrors: com.opencrm.contract.dto.RampScheduleDto
 * Same payload as GET /api/v1/subscriptions/:id/ramp-schedule.
 */
export interface SubscriptionRampScheduleDto {
  subscriptionNumber: string;
  customerId: string;
  currencyCode: string | null;
  status: SubscriptionStatus;
  startDate: string;
  endDate: string;
  commercialRevision: number | null;
  lines: SubscriptionRampLineDto[];
  activeMrr: number;
  activeArr: number;
  exitMrr: number;
  exitArr: number;
  subscriptionId?: number;
  canonicalLinkageVerified?: boolean;
  canonicalCustomerAccountId?: string;
}

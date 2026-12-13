import type { Present } from './wire';
import { type components as ContractWireComponents } from './generated/contract-asset-management';

type ContractWire = ContractWireComponents['schemas'];
/**
 * Subscription / contract-commitment models.
 * Mirrors: com.opencrm.contract.dto.SubscriptionDto (contract-asset-management).
 *
 * Browser OHS: GET /api/v1/subscriptions (gateway → CAM), shown read-only by
 * @frontend/cpq-contracts at /contracts (DRG-761). Amendments remain
 * unreleased on the gateway; see amendment.model.ts for typed future UI.
 */

/** Mirrors: com.opencrm.contract.domain.SubscriptionStatus */
export type SubscriptionStatus = NonNullable<
  ContractWire['SubscriptionDto']['status']
>;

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

export function isSubscriptionStatus(
  value: unknown,
): value is SubscriptionStatus {
  return (
    typeof value === 'string' &&
    (SUBSCRIPTION_STATUSES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.contract.dto.SubscriptionDto
 * Returned by GET /api/v1/subscriptions, GET /api/v1/subscriptions/:id
 */
export type SubscriptionDto = Omit<
  Present<ContractWire['SubscriptionDto'], 'id' | 'uuid' | 'status'>,
  'lines' | 'contractId'
> & {
  lines?: SubscriptionLineDto[];
  contractId?: string | null;
};

/**
 * Mirrors: com.opencrm.contract.dto.SubscriptionLineDto (DRG-469 AC-2).
 * contractLineId is the canonical contract_lines id when one exists, else null.
 */
export type SubscriptionLineDto = Present<
  ContractWire['SubscriptionLineDto'],
  'acceptedLineUuid'
>;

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

import type { Present } from './wire';
import { type components as ContractWireComponents } from './generated/contract-asset-management';

type ContractWire = ContractWireComponents['schemas'];
/**
 * Asset / installed-base models.
 * Mirrors: com.opencrm.contract.asset.* (contract-asset-management OHS).
 *
 * Read in the SPA by @frontend/cpq-contracts (/assets and contract detail, DRG-761); also keeps
 * OHS/report clients and renewal-from-assets continuation payloads typed.
 */

/** Mirrors: com.opencrm.contract.asset.AssetStatus */
export type AssetStatus = NonNullable<ContractWire['AssetDto']['status']>;

export const ASSET_STATUSES: readonly AssetStatus[] = [
  'ACTIVE',
  'AMENDED',
  'SUPERSEDED',
  'TERMINATED',
] as const;

export const ASSET_STATUS_LABELS: Record<AssetStatus, string> = {
  ACTIVE: 'Active',
  AMENDED: 'Amended',
  SUPERSEDED: 'Superseded',
  TERMINATED: 'Terminated',
};

export function isAssetStatus(value: unknown): value is AssetStatus {
  return (
    typeof value === 'string' &&
    (ASSET_STATUSES as readonly string[]).includes(value)
  );
}

/** Mirrors: com.opencrm.contract.asset.AssetChurnKind */
export type AssetChurnKind = NonNullable<
  ContractWire['AssetChurnEventDto']['churnKind']
>;

export const ASSET_CHURN_KINDS: readonly AssetChurnKind[] = [
  'TERMINATED',
  'DOWNSIZED',
] as const;

export function isAssetChurnKind(value: unknown): value is AssetChurnKind {
  return (
    typeof value === 'string' &&
    (ASSET_CHURN_KINDS as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.contract.asset.AssetDto
 * Returned by GET /api/v1/assets, GET /api/v1/assets/:id
 */
export type AssetDto = Present<
  ContractWire['AssetDto'],
  'id' | 'uuid' | 'accountId' | 'status'
>;

/**
 * Mirrors: com.opencrm.contract.asset.InstalledAssetDto
 * Returned by GET /api/v1/assets?accountId=&asOf= (installed base as-of)
 */
export type InstalledAssetDto = Present<
  ContractWire['InstalledAssetDto'],
  'assetId' | 'accountId' | 'status'
>;

/**
 * Mirrors: com.opencrm.contract.asset.AssetHistoryEntryDto
 * Returned by GET /api/v1/assets/:id/history
 */
export type AssetHistoryEntryDto = Present<
  ContractWire['AssetHistoryEntryDto'],
  'assetId' | 'accountId'
>;

/**
 * Mirrors: com.opencrm.contract.asset.SupersedeHopDto
 * One step along a supersede chain. Distance 1 is the adjacent asset.
 */
export type SupersedeHopDto = Present<
  ContractWire['SupersedeHopDto'],
  'assetId' | 'distance'
>;

/**
 * Mirrors: com.opencrm.contract.asset.SupersedeChainDto
 * Returned by GET /api/v1/assets/:id/supersede-chain?direction=both
 */
export type SupersedeChainDto = Omit<
  Present<ContractWire['SupersedeChainDto'], 'assetId' | 'direction'>,
  'predecessors' | 'successors'
> & {
  predecessors: SupersedeHopDto[];
  successors: SupersedeHopDto[];
};

/**
 * Mirrors: com.opencrm.contract.asset.UpcomingRenewalsReport
 * GET /api/v1/assets/reports/upcoming-renewals
 */
export type UpcomingRenewalsReport = Omit<
  Present<
    ContractWire['UpcomingRenewalsReport'],
    'accountId' | 'windowStart' | 'windowEnd' | 'assetCount'
  >,
  'assets'
> & {
  assets: InstalledAssetDto[];
};

/**
 * Mirrors: com.opencrm.contract.asset.AssetChurnEventDto
 */
export type AssetChurnEventDto = Present<
  ContractWire['AssetChurnEventDto'],
  'assetId' | 'accountId' | 'churnKind' | 'effectiveDate'
>;

/**
 * Mirrors: com.opencrm.contract.asset.AssetChurnReport
 * GET /api/v1/assets/reports/churn
 */
export type AssetChurnReport = Omit<
  Present<
    ContractWire['AssetChurnReport'],
    'accountId' | 'periodStart' | 'periodEnd' | 'assetCount' | 'eventCount'
  >,
  'events'
> & {
  events: AssetChurnEventDto[];
};

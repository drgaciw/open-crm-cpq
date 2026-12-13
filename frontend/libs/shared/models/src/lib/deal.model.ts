import type { Present } from './wire';
import { type components as CrmWireComponents } from './generated/crm-service';
import { CRM_STATUS_TONES } from './status-tokens';

type CrmWire = CrmWireComponents['schemas'];

/**
 * Mirrors: com.opencrm.crm.deal.DealStage
 */
export type DealStage = NonNullable<CrmWire['DealDto']['stage']>;

/**
 * Mirrors: com.opencrm.crm.deal.DealType
 */
export type DealType = NonNullable<CrmWire['DealDto']['type']>;

/** Solid fills for kanban / pipeline bars — CSS vars from UI-CRM-SLDS tokens. */
export const STAGE_COLORS: Record<string, string> = {
  PROSPECTING: CRM_STATUS_TONES.info.ink,
  QUALIFICATION: CRM_STATUS_TONES.warning.ink,
  NEEDS_ANALYSIS: CRM_STATUS_TONES.teal.ink,
  PROPOSAL: CRM_STATUS_TONES.accent.ink,
  NEGOTIATION: CRM_STATUS_TONES.danger.ink,
  WON: CRM_STATUS_TONES.success.ink,
  LOST: CRM_STATUS_TONES.muted.ink,
};

export const STAGE_LABELS: Record<string, string> = {
  PROSPECTING: 'Prospecting',
  QUALIFICATION: 'Qualification',
  NEEDS_ANALYSIS: 'Needs Analysis',
  PROPOSAL: 'Proposal',
  NEGOTIATION: 'Negotiation',
  WON: 'Won',
  LOST: 'Lost',
};

/** Lead / pipeline status solids for dashboard chips — CSS vars from UI-CRM-SLDS tokens. */
export const STATUS_COLORS: Record<string, string> = {
  NEW: CRM_STATUS_TONES.info.ink,
  CONTACTED: CRM_STATUS_TONES.warning.ink,
  QUALIFIED: CRM_STATUS_TONES.success.ink,
  UNQUALIFIED: CRM_STATUS_TONES.warning.ink,
  CONVERTED: CRM_STATUS_TONES.accent.ink,
  LOST: CRM_STATUS_TONES.muted.ink,
};

/**
 * Mirrors: com.opencrm.crm.deal.DealDto
 * Returned by GET /api/v1/deals, GET /api/v1/deals/:id
 *
 * NOTE: Backend returns flat organizationId/organizationName and primaryContactId/primaryContactName,
 * NOT nested DTO objects.
 */
export type DealDto = Present<
  CrmWire['DealDto'],
  'id' | 'uuid' | 'name' | 'stage' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.crm.deal.DealCreateRequest
 * Sent to POST /api/v1/deals
 */
export type DealCreateRequest = CrmWire['DealCreateRequest'];

/**
 * Mirrors: com.opencrm.crm.deal.DealUpdateRequest
 * Sent to PUT /api/v1/deals/:id
 */
export type DealUpdateRequest = CrmWire['DealUpdateRequest'];

/**
 * Mirrors: com.opencrm.crm.deal.DealLoseRequest
 * Sent to POST /api/v1/deals/:id/lose
 */
export type DealLoseRequest = CrmWire['DealLoseRequest'];

/**
 * Mirrors: com.opencrm.crm.deal.PipelineSummaryDto
 * The backend returns List<PipelineSummaryDto> from GET /api/v1/deals/pipeline
 * Each entry represents one stage's summary.
 */
export type PipelineSummaryDto = Present<
  CrmWire['PipelineSummaryDto'],
  'stage' | 'count' | 'totalAmount' | 'weightedAmount'
>;

/** Fallback when an older backend omits baseCurrency. */
export const DEFAULT_BASE_CURRENCY = 'USD';

/**
 * Mirrors: com.opencrm.crm.deal.SellerReadinessDtos.ContributingFact
 * DRG-503 / DRG-684 (A5.1): one observable qualification fact contributing to seller readiness.
 */
export type ContributingFactDto = Present<
  CrmWire['SellerReadinessDtosContributingFact'],
  'code' | 'summary' | 'pointsAwarded'
>;

/**
 * Mirrors: com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessAssessment
 * DRG-503 / DRG-684 (A5.1 / A5.2): actionable seller qualification readiness for one opportunity or lead,
 * strictly separate from forecast probability and weighted pipeline totals.
 */
export type SellerReadinessAssessmentDto = Omit<
  Present<
    CrmWire['SellerReadinessDtosSellerReadinessAssessment'],
    | 'targetType'
    | 'targetId'
    | 'targetName'
    | 'horizon'
    | 'readinessScore'
    | 'readinessLabel'
    | 'calibratedOutcomeModelApproved'
    | 'forecastProbabilityUnchanged'
    | 'closeWonGuard'
    | 'acceptedQuoteLinked'
    | 'evidenceAgeDays'
    | 'missingItems'
    | 'nextPlaybookQuestion'
  >,
  'contributingFacts'
> & {
  contributingFacts: ContributingFactDto[];
};

/**
 * Mirrors: com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessResponse
 * Returned by GET /api/v1/deals/analytics/readiness
 */
export type SellerReadinessResponseDto = Omit<
  Present<
    CrmWire['SellerReadinessDtosSellerReadinessResponse'],
    | 'targetType'
    | 'horizon'
    | 'readinessLabel'
    | 'calibratedOutcomeModelApproved'
    | 'forecastProbabilityUnchanged'
    | 'missingItems'
  >,
  'contributingFacts' | 'assessments'
> & {
  contributingFacts: ContributingFactDto[];
  assessments: SellerReadinessAssessmentDto[];
};

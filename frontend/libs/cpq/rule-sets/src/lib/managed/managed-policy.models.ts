import type { PricingContext, PricingLineRequest, PricingResult } from '@frontend/shared-models';

/** Controller base path. Responses use ApiResponse<T> from com.opencrm.common.dto.ApiResponse. */
export const MANAGED_POLICIES_PATH = '/api/v1/rule-sets/managed';

export type PolicyStatus = 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'PUBLISHED' | 'SUPERSEDED';

export type ConflictPolicy = 'EXCLUSIVE' | 'STACK';

export type TierAction = 'PERCENT_OFF' | 'FIXED_OFF' | 'OVERRIDE' | 'SURCHARGE' | 'GRADUATED';

export type ConditionOperator = 'ALL' | 'ANY' | 'EQ';

export type ConditionField = 'PRODUCT' | 'REGION' | 'SEGMENT' | 'DEAL_TYPE';

export type ManagedEndpointAction = 'submit' | 'approve' | 'publish' | 'compare';

export type ActionAvailability = 'ready' | 'disabled' | 'blocked';

/**
 * Mirrors com.opencrm.pricing.managed.Tier.
 * PERCENT_OFF value is percentage points (12 means 12%).
 */
export interface PolicyTier {
  minimumQuantity: number;
  action: TierAction;
  value: number;
}

/** Mirrors com.opencrm.pricing.managed.Condition. */
export interface PolicyCondition {
  operator: ConditionOperator;
  field?: ConditionField | null;
  value?: string | null;
  children?: PolicyCondition[] | null;
}

/** Mirrors com.opencrm.pricing.managed.Decision. */
export interface PolicyDecision {
  key: string;
  name: string;
  priority: number;
  explanationCode: string;
  lineItemType: string;
  minimumMonths: number;
  tiers: PolicyTier[];
  floor?: number | null;
  ceiling?: number | null;
  conflictPolicy: ConflictPolicy;
  condition?: PolicyCondition | null;
}

/**
 * Mirrors com.opencrm.pricing.managed.PolicyDefinition.
 * effectiveDate is inclusive. expirationDate is exclusive. Null scope is a wildcard.
 */
export interface PolicyDefinition {
  key: string;
  name: string;
  effectiveDate: string;
  expirationDate?: string | null;
  region?: string | null;
  segment?: string | null;
  dealType?: string | null;
  rules: PolicyDecision[];
}

/** Mirrors com.opencrm.pricing.managed.PolicyRevision. */
export interface PolicyRevision {
  id: number;
  version: number;
  status: PolicyStatus;
  definition: PolicyDefinition;
  digest: string;
  author?: string | null;
  approver?: string | null;
  actions: string[];
}

/** One row of POST /api/v1/rule-sets/managed/{id}/compare. */
export interface ManagedCompareRow {
  baseline?: PricingResult;
  candidate?: PricingResult;
  delta?: number;
  currency: string;
  error?: string;
}

/** Body data of the compare response, inside ApiResponse. */
export interface ManagedCompareResponse {
  results: ManagedCompareRow[];
  totals: Record<string, number>;
  liveEnabled: boolean;
}

/**
 * PricingContext plus the Java date fields the shared interface does not declare.
 * segment and dealType travel in metadata; they are not top-level context fields.
 */
export interface ManagedPricingContext extends PricingContext {
  termStartDate?: string;
  pricingDate?: string;
}

export interface ManagedLineDraft {
  productExternalId: string;
  lineItemType: string;
  quantity: number | null;
  listPriceOverride: number | null;
}

export interface ManagedContextDraft {
  customerExternalId: string;
  quoteExternalId: string;
  region: string;
  currency: string;
  durationInMonths: number | null;
  pricingDate: string;
  termStartDate: string;
  subscriptionType: string;
  segment: string;
  dealType: string;
  lines: ManagedLineDraft[];
}

export interface ClassifiedAction {
  availability: ActionAvailability;
  reason: string | null;
}

export type { PricingLineRequest, PricingResult };

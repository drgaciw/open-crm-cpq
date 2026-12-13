import type { Present } from './wire';
import { type components as PricingWireComponents } from './generated/pricing-service';
import { type components as BookWireComponents } from './generated/pricebook-service';
import { pricingProductTypeValues, type components } from './generated/pricing';
import { CATALOG_PRODUCT_TYPE_LABELS } from './product.model';

type PricingWire = PricingWireComponents['schemas'];
type BookWire = BookWireComponents['schemas'];

/**
 * Pricing domain models.
 * Aligned to pricing-service / pricebook-service (`com.opencrm.pricing.*`, `com.opencrm.pricebook.*`).
 *
 * NOTE: Pricing ProductType values differ from catalog ProductType.
 * Use {@link PricingProductType} here; use {@link CatalogProductType} from
 * `product.model.ts` for catalog DTOs. Do not merge the two enums.
 */

/** Mirrors: com.opencrm.pricing.product.ProductType */
export const PRICING_PRODUCT_TYPES = pricingProductTypeValues;
export type PricingProductType = components['schemas']['PricingProductType'];

export const PRICING_PRODUCT_TYPE_LABELS: Record<PricingProductType, string> = {
  ...CATALOG_PRODUCT_TYPE_LABELS,
  SAAS_MAU: 'SaaS MAU',
  SAAS_USAGE: 'SaaS Usage',
  SAAS_CREDITS: 'SaaS Credits',
  SAAS_TIERED: 'SaaS Tiered',
  SAAS_BASE_OVERAGE: 'SaaS Base + Overage',
  SAAS_COMMITTED: 'SaaS Committed',
  SAAS_OUTCOME: 'SaaS Outcome',
  ONPREM_SERVER: 'On-Prem Server',
  ONPREM_CAPACITY: 'On-Prem Capacity',
  ONPREM_SITE: 'On-Prem Site',
  ONPREM_MODULE: 'On-Prem Module',
  ONPREM_MIGRATION: 'On-Prem Migration',
  HYBRID_BUNDLE: 'Hybrid Bundle',
  HYBRID_BRIDGE: 'Hybrid Bridge',
};

export function isPricingProductType(
  value: unknown,
): value is PricingProductType {
  return (
    typeof value === 'string' &&
    (PRICING_PRODUCT_TYPES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.pricing.product.ProductCategory
 * Same literals as catalog ProductCategory today; separate alias documents package drift risk.
 */
export type PricingProductCategory =
  'SUBSCRIPTION' | 'LICENSE' | 'SUPPORT' | 'SERVICES' | 'ADD_ON';

/** Mirrors: com.opencrm.pricing.customer.CustomerSegment */
export type CustomerSegment =
  'STARTUP' | 'SMB' | 'MID_MARKET' | 'ENTERPRISE' | 'STRATEGIC';

export const CUSTOMER_SEGMENT_LABELS: Record<CustomerSegment, string> = {
  STARTUP: 'Startup',
  SMB: 'SMB',
  MID_MARKET: 'Mid-Market',
  ENTERPRISE: 'Enterprise',
  STRATEGIC: 'Strategic',
};

/** Mirrors: com.opencrm.pricing.customer.CustomerRegion */
export type CustomerRegion = 'NA' | 'EMEA' | 'APAC' | 'LATAM';

export const CUSTOMER_REGION_LABELS: Record<CustomerRegion, string> = {
  NA: 'North America',
  EMEA: 'EMEA',
  APAC: 'APAC',
  LATAM: 'LATAM',
};

/** Mirrors: com.opencrm.pricing.rule.RuleType */
export type RuleType =
  'PRICING' | 'CONFIGURATION' | 'APPROVAL' | 'RENEWAL' | 'RISK';

export const RULE_TYPE_LABELS: Record<RuleType, string> = {
  PRICING: 'Pricing',
  CONFIGURATION: 'Configuration',
  APPROVAL: 'Approval',
  RENEWAL: 'Renewal',
  RISK: 'Risk',
};

/** Mirrors: com.opencrm.pricing.rule.RuleStatus */
export type RuleStatus = 'DRAFT' | 'ACTIVE' | 'DISABLED';

export const RULE_STATUS_LABELS: Record<RuleStatus, string> = {
  DRAFT: 'Draft',
  ACTIVE: 'Active',
  DISABLED: 'Disabled',
};

/** Mirrors: com.opencrm.pricing.ruleset.RuleSetStatus */
export type RuleSetStatus = 'DRAFT' | 'ACTIVE' | 'DEPRECATED' | 'ARCHIVED';

export const RULE_SET_STATUS_LABELS: Record<RuleSetStatus, string> = {
  DRAFT: 'Draft',
  ACTIVE: 'Active',
  DEPRECATED: 'Deprecated',
  ARCHIVED: 'Archived',
};

/**
 * Subscription type on PricingContext (Java field is free string; common values documented).
 */
export type SubscriptionType = 'NEW' | 'AMENDMENT' | 'RENEWAL';

export const SUBSCRIPTION_TYPE_LABELS: Record<SubscriptionType, string> = {
  NEW: 'New',
  AMENDMENT: 'Amendment',
  RENEWAL: 'Renewal',
};

/** Mirrors: com.opencrm.pricing.waterfall.WaterfallStepType */
export type WaterfallStepType = PricingWaterfallStep['stepType'];

/**
 * Pricing UI approval severity (PRICING_IA_BACKLOG).
 * Wire `PricingResult.approvalState` is currently a free string from pricing-service.
 */
export type PricingApprovalState =
  'COMPLIANT' | 'DEAL_DESK_REQUIRED' | 'CFO_REQUIRED' | 'HARD_BLOCK';

export const PRICING_APPROVAL_STATE_LABELS: Record<
  PricingApprovalState,
  string
> = {
  COMPLIANT: 'Compliant',
  DEAL_DESK_REQUIRED: 'Deal Desk Required',
  CFO_REQUIRED: 'CFO Required',
  HARD_BLOCK: 'Hard Block',
};

export const PRICING_APPROVAL_STATE_COLORS: Record<
  PricingApprovalState,
  string
> = {
  COMPLIANT: '#4caf50',
  DEAL_DESK_REQUIRED: '#ff9800',
  CFO_REQUIRED: '#f44336',
  HARD_BLOCK: '#b71c1c',
};

/** Rules engine type (RuleSetDto.engineType; default DROOLS). */
export type RulesEngineType = 'DROOLS' | 'OPENL';

/**
 * Mirrors: com.opencrm.pricing.product.PricingProduct (lightweight ref DTO)
 */
export interface PricingProductDto {
  id: number;
  uuid: string;
  externalId: string;
  name: string;
  productType: PricingProductType;
  category?: PricingProductCategory;
  listPrice?: number;
  currency?: string;
  metadata?: string;
  createdAt?: string;
  updatedAt?: string;
  version?: number;
}

/**
 * Mirrors: com.opencrm.pricing.customer.CustomerDto
 * Returned by GET /api/v1/pricing-customers
 */
export type PricingCustomerDto = Present<
  PricingWire['CustomerDto'],
  'id' | 'uuid' | 'externalId' | 'name' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.pricing.customer.CustomerCreateRequest
 * Sent to POST /api/v1/pricing-customers
 */
export type PricingCustomerCreateRequest = PricingWire['CustomerCreateRequest'];

/**
 * Mirrors: com.opencrm.pricing.customer.CustomerUpdateRequest
 * Sent to PUT /api/v1/pricing-customers/:id
 */
export type PricingCustomerUpdateRequest = PricingWire['CustomerUpdateRequest'];

/**
 * Mirrors: com.opencrm.pricebook.PriceBookDto
 * Returned by GET /api/v1/price-books
 */
export type PriceBookDto = Present<
  BookWire['PriceBookDto'],
  'id' | 'uuid' | 'name' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.pricebook.PriceBookCreateRequest
 * Sent to POST /api/v1/price-books
 */
export type PriceBookCreateRequest = BookWire['PriceBookCreateRequest'];

/**
 * Mirrors: com.opencrm.pricebook.PriceBookUpdateRequest
 * Sent to PUT /api/v1/price-books/:id
 */
export type PriceBookUpdateRequest = BookWire['PriceBookUpdateRequest'];

/**
 * Mirrors: com.opencrm.pricebook.PriceBookEntryDto
 */
export type PriceBookEntryDto = Present<
  BookWire['PriceBookEntryDto'],
  | 'id'
  | 'uuid'
  | 'priceBookId'
  | 'productExternalId'
  | 'listPrice'
  | 'createdAt'
  | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.pricebook.PriceBookEntryCreateRequest
 */
export type PriceBookEntryCreateRequest =
  BookWire['PriceBookEntryCreateRequest'];

/**
 * Mirrors: com.opencrm.pricebook.PriceBookEntryUpdateRequest
 */
export type PriceBookEntryUpdateRequest =
  BookWire['PriceBookEntryUpdateRequest'];

/**
 * Mirrors: com.opencrm.pricing.ruleset.RuleSetDto
 * Returned by GET /api/v1/rule-sets
 */
export type RuleSetDto = Present<
  PricingWire['RuleSetDto'],
  'id' | 'uuid' | 'name' | 'status' | 'createdAt' | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.pricing.ruleset.RuleSetCreateRequest
 * Sent to POST /api/v1/rule-sets
 */
export type RuleSetCreateRequest = PricingWire['RuleSetCreateRequest'];

/**
 * Mirrors: com.opencrm.pricing.ruleset.RuleSetUpdateRequest
 * Sent to PUT /api/v1/rule-sets/:id
 */
export type RuleSetUpdateRequest = PricingWire['RuleSetUpdateRequest'];

/**
 * Mirrors: com.opencrm.pricing.rule.RuleDto
 * Returned by GET /api/v1/rules
 */
export type RuleDto = Present<
  PricingWire['RuleDto'],
  | 'id'
  | 'uuid'
  | 'ruleSetId'
  | 'name'
  | 'ruleType'
  | 'status'
  | 'createdAt'
  | 'updatedAt'
>;

/**
 * Mirrors: com.opencrm.pricing.rule.RuleCreateRequest
 * Sent to POST /api/v1/rules
 */
export type RuleCreateRequest = PricingWire['RuleCreateRequest'];

/**
 * Mirrors: com.opencrm.pricing.rule.RuleUpdateRequest
 * Sent to PUT /api/v1/rules/:id
 */
export type RuleUpdateRequest = PricingWire['RuleUpdateRequest'];

/**
 * Mirrors: com.opencrm.pricing.rule.RuleImpactDto
 */
export type RuleImpactDto = Present<PricingWire['RuleImpactDto'], 'ruleId'>;

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingLineRequest
 */
export type PricingLineRequest = Present<
  PricingWire['PricingLineRequest'],
  'productExternalId'
>;

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingContext
 * Sent to POST /api/v1/pricing/execute and /api/v1/pricing/simulate
 */
export type PricingContext = Omit<
  Present<PricingWire['PricingContext'], 'customerExternalId'>,
  'lineItems'
> & {
  lineItems: PricingLineRequest[];
};

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingLineResult
 */
export type PricingLineResult = Present<
  PricingWire['PricingLineResult'],
  'productExternalId'
>;

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingWaterfallStep
 */
export type PricingWaterfallStep =
  components['schemas']['PricingWaterfallStep'];

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingWaterfall
 */
export type PricingWaterfall = Omit<
  PricingWire['PricingWaterfall'],
  'steps'
> & {
  steps?: PricingWaterfallStep[] | null;
};

/**
 * Mirrors: com.opencrm.pricing.waterfall.FinancialMetrics
 */
export type FinancialMetrics = PricingWire['FinancialMetrics'];

/**
 * Mirrors: com.opencrm.pricing.waterfall.PricingResult
 */
export type PricingResult = Omit<
  Present<PricingWire['PricingResult'], 'success'>,
  'waterfall' | 'lineResults'
> & {
  waterfall?: PricingWaterfall | null;
  lineResults?: PricingLineResult[] | null;
};

/**
 * Mirrors: com.opencrm.pricing.execution.BulkPricingSimulationRequest
 * Sent to POST /api/v1/pricing/simulate/bulk
 */
export type BulkPricingSimulationRequest = Omit<
  PricingWire['BulkPricingSimulationRequest'],
  'contexts'
> & {
  contexts: PricingContext[];
};

/**
 * Mirrors: com.opencrm.pricing.execution.BulkPricingSimulationResponse
 */
export type BulkPricingSimulationResponse = Omit<
  PricingWire['BulkPricingSimulationResponse'],
  'results'
> & {
  results: PricingResult[];
};

/**
 * Mirrors: com.opencrm.pricing.execution.PricingAuditLog (DTO projection)
 * Returned by GET /api/v1/pricing/audit/:quoteExternalId
 */
export type PricingAuditLogDto = Present<
  PricingWire['PricingAuditEntryDto'],
  'id' | 'uuid' | 'inputSnapshot' | 'outputSnapshot' | 'executedAt'
>;

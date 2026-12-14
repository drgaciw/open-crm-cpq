import { CRM_STATUS_TONES } from './status-tokens';

/**
 * Quote domain models.
 * Aligned to quote-service (`com.opencrm.quote.*`).
 *
 * QuoteDealType is distinct from CRM DealType (`deal.model.ts`).
 * QuoteApprovalState is distinct from pricing approval strings on PricingResult.
 */

/** Mirrors: com.opencrm.quote.quote.QuoteStatus */
export type QuoteStatus =
  | 'DRAFT'
  | 'IN_REVIEW'
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'SENT'
  | 'ACCEPTED'
  | 'EXPIRED'
  | 'CANCELLED'
  | 'REJECTED';

export const QUOTE_STATUS_LABELS: Record<QuoteStatus, string> = {
  DRAFT: 'Draft',
  IN_REVIEW: 'In Review',
  PENDING_APPROVAL: 'Pending Approval',
  APPROVED: 'Approved',
  SENT: 'Sent',
  ACCEPTED: 'Accepted',
  EXPIRED: 'Expired',
  CANCELLED: 'Cancelled',
  REJECTED: 'Rejected',
};

export const QUOTE_STATUS_COLORS: Record<QuoteStatus, string> = {
  DRAFT: CRM_STATUS_TONES.muted.ink,
  IN_REVIEW: CRM_STATUS_TONES.info.ink,
  PENDING_APPROVAL: CRM_STATUS_TONES.warning.ink,
  APPROVED: CRM_STATUS_TONES.success.ink,
  SENT: CRM_STATUS_TONES.teal.ink,
  ACCEPTED: CRM_STATUS_TONES.successStrong.ink,
  EXPIRED: CRM_STATUS_TONES.neutral.ink,
  CANCELLED: CRM_STATUS_TONES.muted.ink,
  REJECTED: CRM_STATUS_TONES.danger.ink,
};

export const QUOTE_STATUSES: readonly QuoteStatus[] = [
  'DRAFT',
  'IN_REVIEW',
  'PENDING_APPROVAL',
  'APPROVED',
  'SENT',
  'ACCEPTED',
  'EXPIRED',
  'CANCELLED',
  'REJECTED',
];

export function isQuoteStatus(value: unknown): value is QuoteStatus {
  return typeof value === 'string' && (QUOTE_STATUSES as readonly string[]).includes(value);
}

/**
 * Mirrors: com.opencrm.quote.quote.DealType
 * NOT the same as CRM DealType (NEW_BUSINESS, RENEWAL, …).
 */
export type QuoteDealType = 'NEW' | 'AMENDMENT' | 'RENEWAL' | 'EXPANSION';

/**
 * Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest.Operation
 * Distinct from QuoteDealType — EXTENSION stays dealType RENEWAL on the quote.
 */
export type QuoteContinuationOperation = 'AMENDMENT' | 'EXPANSION' | 'RENEWAL' | 'EXTENSION';

export const QUOTE_CONTINUATION_OPERATIONS: readonly QuoteContinuationOperation[] = [
  'AMENDMENT',
  'EXPANSION',
  'RENEWAL',
  'EXTENSION',
] as const;

/** Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest.RenewalSourceMode */
export type RenewalSourceMode = 'FROM_ACTIVE_ASSETS';

/** Mirrors: com.opencrm.quote.quote.RenewalCreationMode */
export type RenewalCreationMode = 'AUTO_GENERATE' | 'START_FROM_SCRATCH';

/** Mirrors: com.opencrm.quote.quote.PriorTermUsageContext */
export interface PriorTermUsageContext {
  optIn?: boolean;
  metricCode?: string;
  measuredQuantity?: number;
  periodStart?: string;
  periodEnd?: string;
  declaredInPricingPolicy?: boolean;
}

/** Mirrors: com.opencrm.quote.quote.ContinuationLineItemRequest */
export interface ContinuationLineItemRequest {
  sourceSubscriptionLineUuid?: string;
  action?: 'UPDATE' | 'REMOVE' | 'ADD';
  productExternalId?: string;
  productName?: string;
  lineItemType?: string;
  productType?: string;
  billingFrequency?: string;
  quantity?: number;
  unitPrice?: number;
}

/**
 * Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest
 * Sent to POST /api/v1/quotes/continuations (renewal-from-assets uses renewalSourceMode).
 */
export interface QuoteContinuationRequest {
  operation: QuoteContinuationOperation;
  targetSubscriptionNumber: string;
  sourceSubscriptionLineUuid?: string;
  observedRevision: number;
  customerExternalId: string;
  currency: string;
  quantity?: number;
  effectiveDate?: string;
  termMonths?: number;
  upliftPercent?: number;
  name?: string;
  renewalSourceMode?: RenewalSourceMode;
  contractLineId?: string;
  renewalPolicyAccountId?: string;
  renewalPolicyAgreementId?: string;
  renewalAssetIds?: string[];
  lines?: ContinuationLineItemRequest[];
  renewalCreationMode?: RenewalCreationMode;
  priorTermUsageContext?: PriorTermUsageContext;
  systemInitiated?: boolean;
}

export const QUOTE_DEAL_TYPE_LABELS: Record<QuoteDealType, string> = {
  NEW: 'New',
  AMENDMENT: 'Amendment',
  RENEWAL: 'Renewal',
  EXPANSION: 'Expansion',
};

/** Mirrors: com.opencrm.quote.quote.ApprovalState */
export type QuoteApprovalState = 'NONE' | 'PENDING' | 'APPROVED' | 'REJECTED';

export const QUOTE_APPROVAL_STATE_LABELS: Record<QuoteApprovalState, string> = {
  NONE: 'None',
  PENDING: 'Pending',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};

/** Mirrors: com.opencrm.quote.lineitem.LineItemType */
export type LineItemType =
  | 'PRODUCT'
  | 'SERVICE'
  | 'SUBSCRIPTION'
  | 'DISCOUNT'
  | 'FEE'
  | 'TAX';

export const LINE_ITEM_TYPE_LABELS: Record<LineItemType, string> = {
  PRODUCT: 'Product',
  SERVICE: 'Service',
  SUBSCRIPTION: 'Subscription',
  DISCOUNT: 'Discount',
  FEE: 'Fee',
  TAX: 'Tax',
};

/**
 * Mirrors RampPriceBasis. Exactly one of unitPrice / discountFraction is set on a step.
 * The type does not enforce that (ADR-011: validation stays in the service and the editor).
 */
export const RAMP_PRICE_BASES = ['ABSOLUTE', 'DISCOUNT_FRACTION'] as const;
export type RampPriceBasis = (typeof RAMP_PRICE_BASES)[number];

export const RAMP_PRICE_BASIS_LABELS: Record<RampPriceBasis, string> = {
  ABSOLUTE: 'Absolute unit price',
  DISCOUNT_FRACTION: 'Discount fraction off list',
};

/** Mirrors RampEscalator.mode. PERCENT amount is percent points (5 means 5%). */
export const RAMP_ESCALATOR_MODES = ['PERCENT', 'AMOUNT'] as const;
export type RampEscalatorMode = (typeof RAMP_ESCALATOR_MODES)[number];

export const RAMP_ESCALATOR_MODE_LABELS: Record<RampEscalatorMode, string> = {
  PERCENT: 'Percent points',
  AMOUNT: 'Amount',
};

/**
 * One explicit ramp period. Field names match quote-service RampStep / libs/common RampStep.
 * quantity is a whole number. priceBasis selects which price field is meaningful.
 * discountFraction is a fraction of list (0.05 means 5% off), not escalator percent points.
 */
export interface RampStep {
  sequence: number;
  startMonth: number;
  months: number;
  quantity: number;
  priceBasis: RampPriceBasis;
  unitPrice?: number;
  discountFraction?: number;
}

/**
 * Authoring generator only. Expansion is POST .../ramp-schedule/expand.
 * The server stores the expanded steps; these inputs are display-only.
 * PERCENT amount is percent points (5 means 5%). AMOUNT is a currency delta.
 */
export interface RampEscalator {
  startPrice: number;
  mode: RampEscalatorMode;
  amount: number;
  everyMonths: number;
  /** Omitted retains compound growth; false uses startPrice as the increment base. */
  compounding?: boolean;
}

/** Line write body: steps, plus the escalator when the user generated or kept one. */
export interface RampSchedule {
  steps: RampStep[];
  escalator?: RampEscalator;
}

/**
 * POST /api/v1/quotes/{quoteId}/ramp-schedule/expand
 * Does not persist. durationInMonths is the quote term.
 */
export interface RampScheduleExpandRequest {
  durationInMonths: number;
  escalator: RampEscalator;
}

/**
 * POST /api/v1/quotes/{quoteId}/ramp-schedule/extend
 * Without lineItemId and expectedQuoteVersion this previews only. Supplying both
 * commits the selected schedule and quote term together.
 * durationInMonths is the term after extension, not the months to add.
 */
export interface RampScheduleExtendRequest {
  steps: RampStep[];
  durationInMonths: number;
  escalator: RampEscalator;
  lineItemId?: number;
  expectedQuoteVersion?: number;
}

export interface RampScheduleExtendResult extends RampSchedule {
  durationInMonths?: number;
  quoteVersion?: number;
  quoteStatus?: QuoteStatus;
  endDate?: string | null;
}

/**
 * Per-period price result. Present on the line only when the quote payload includes it.
 * netUnitPrice / netMonthly / periodAmount are the preview columns.
 */
export interface RampPricedPeriod {
  sequence: number;
  startMonth?: number;
  months: number;
  quantity: number;
  netUnitPrice?: number;
  netMonthly?: number;
  periodAmount?: number;
}

/**
 * Mirrors: com.opencrm.quote.lineitem.QuoteLineItemDto
 * Nested under QuoteDto.lineItems; also returned by line-item endpoints.
 *
 * productType is a free string on the wire (may hold catalog or pricing codes).
 */
export interface QuoteLineItemDto {
  id: number;
  uuid: string;
  productExternalId: string;
  productName?: string;
  productType?: string;
  lineItemType?: string;
  quantity: number;
  unitOfMeasure?: string;
  listPrice?: number;
  unitPrice?: number;
  discountRate?: number;
  discountAmount?: number;
  netPrice?: number;
  extendedAmount?: number;
  billingFrequency?: string;
  sortOrder: number;
  /** DRG-448. Stable line number on the quote; never reused or renumbered. */
  lineNumber?: number;
  /** DRG-448. Lowercase-hex SHA-256 of the frozen configuration the line references. */
  configurationHash?: string;
  /** DRG-448. GroupLines label. */
  groupName?: string;
  pricingExplanationCode?: string;
  /** Server policy version from the last calculate. Absent when no managed policy applied. */
  pricingRevision?: string;
  /** Server explanation, rule, or skip reason. Absent when pricing recorded none. */
  pricingReason?: string;
  /** DRG-449. Cost-basis margin from the last calculate, as a fraction (0.35 = 35%). Absent when pricing derived none. */
  marginFraction?: number;
  notes?: string;
  /** Absent means the line has no schedule and prices as one implicit period. */
  schedule?: RampSchedule;
  /** Filled when calculate returns period results. Preview-only. */
  pricedPeriods?: RampPricedPeriod[];
  createdAt: string;
  updatedAt: string;
  version?: number;
}

/**
 * Mirrors: com.opencrm.quote.lineitem.LineItemCreateRequest
 * Sent to POST /api/v1/quotes/:id/line-items
 */
export interface LineItemCreateRequest {
  productExternalId: string; // @NotBlank
  productName?: string;
  productType?: string;
  lineItemType?: string;
  quantity?: number; // min 1, default 1
  unitOfMeasure?: string;
  listPrice: number; // @NotNull
  billingFrequency?: string;
  sortOrder?: number;
  notes?: string;
  /** DRG-448. Optional frozen ConfigurationHash; set only when the line is added. */
  configurationHash?: string;
  /** Optional. Absent leaves the line without a schedule. */
  schedule?: RampSchedule;
}

/**
 * Mirrors: com.opencrm.quote.quote.QuoteDto
 * Returned by GET /api/v1/quotes, GET /api/v1/quotes/:id
 */
/** Server-authoritative ramp policy result. discountPercent uses percent points (32 means 32%). */
export interface RampGovernance {
  governingLineItemId?: number;
  governingPeriod?: number;
  discountPercent?: number;
  stepDown?: boolean;
  reasons?: string[];
}

export interface QuoteDto {
  id: number;
  uuid: string;
  quoteNumber?: string;
  name: string;
  description?: string;
  customerExternalId: string;
  dealExternalId?: string;
  primary?: boolean;
  status: QuoteStatus;
  dealType?: QuoteDealType;
  subscriptionType?: string;
  currency?: string;
  region?: string;
  durationInMonths: number;
  startDate?: string;
  endDate?: string;
  /** ValidityPeriod: the date through which this quote is valid (ISO date string). */
  validUntil?: string;
  /** DRG-996 (A7): inclusive date through which a SENT offer's pricing stays guaranteed. Distinct from validUntil. */
  priceGuaranteeEndDate?: string | null;
  /** Continuation target subscription number when this quote is a typed continuation. */
  targetSubscriptionNumber?: string;
  observedRevision?: number;
  subscriptionEffectiveDate?: string;
  /** Null on quotes that are not typed continuations. */
  continuationOperation?: QuoteContinuationOperation;
  subtotal?: number;
  totalDiscount?: number;
  totalTax?: number;
  totalAmount?: number;
  arr?: number;
  tcv?: number;
  acv?: number;
  /** Final-period run rate × 12. Present only when the quote payload includes it. */
  exitArr?: number;
  /** Authoring changed since pricing. Submit/send/accept require successful recalculation. */
  rampScheduleStale?: boolean;
  /** DRG-996: General stale-pricing flag covering both flat and ramp quotes. */
  priceStale?: boolean;
  /** DRG-996 (A3) / DRG-1025: server-computed SHA-256 commercial dependency digest. */
  commercialDependencyDigest?: string | null;
  /** Worst-period policy explanation; absent on flat quotes and older payloads. */
  rampGovernance?: RampGovernance;
  approvalState?: QuoteApprovalState;
  approvalTier?: string;
  notes?: string;
  lineItems?: QuoteLineItemDto[];
  createdAt: string;
  updatedAt: string;
  createdBy?: string;
  updatedBy?: string;
  version?: number;
}

/**
 * Mirrors: com.opencrm.quote.quote.QuoteCreateRequest
 * Sent to POST /api/v1/quotes
 */
export interface QuoteCreateRequest {
  name: string; // @NotBlank
  description?: string;
  customerExternalId: string; // @NotBlank
  dealExternalId?: string;
  dealType?: QuoteDealType;
  subscriptionType?: string;
  currency?: string; // max 3
  region?: string; // max 20
  durationInMonths?: number;
  startDate?: string;
  endDate?: string;
  /** ValidityPeriod: the date through which this quote is valid. Defaults server-side when omitted. */
  validUntil?: string;
  /** DRG-996 (A7): inclusive date through which a SENT offer's pricing stays guaranteed. Distinct from validUntil. */
  priceGuaranteeEndDate?: string | null;
  notes?: string;
}

/**
 * Mirrors: com.opencrm.quote.quote.QuoteUpdateRequest
 * Sent to PUT /api/v1/quotes/:id
 */
export interface QuoteUpdateRequest {
  name?: string;
  description?: string;
  dealExternalId?: string;
  subscriptionType?: string;
  currency?: string;
  region?: string;
  durationInMonths?: number;
  startDate?: string;
  endDate?: string;
  /** Remove the corresponding existing date from an eligible quote. */
  clearStartDate?: boolean;
  clearEndDate?: boolean;
  validUntil?: string;
  /** DRG-996 (A7): inclusive date through which a SENT offer's pricing stays guaranteed. Distinct from validUntil. */
  priceGuaranteeEndDate?: string | null;
  notes?: string;
}

/**
 * Mirrors: com.opencrm.quote.document.DocumentType
 * Quote PDF generation types (quote-service documents API).
 * Distinct from document-generation microservice DocumentType.
 */
export type DocumentType = 'PROPOSAL' | 'ORDER_FORM' | 'SOW';

export const DOCUMENT_TYPES: readonly DocumentType[] = [
  'PROPOSAL',
  'ORDER_FORM',
  'SOW',
];

export const DOCUMENT_TYPE_LABELS: Record<DocumentType, string> = {
  PROPOSAL: 'Proposal',
  ORDER_FORM: 'Order form',
  SOW: 'Statement of work',
};

export function isDocumentType(value: unknown): value is DocumentType {
  return (
    typeof value === 'string' &&
    (DOCUMENT_TYPES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.quote.document.QuoteDocumentDto
 * Returned by POST/GET /api/v1/quotes/:id/documents (metadata only; PDF via download).
 */
export interface QuoteDocumentDto {
  id: number;
  uuid: string;
  quoteId: number;
  documentType: DocumentType;
  fileName?: string;
  contentType?: string;
  fileSize?: number;
  generatedBy?: string;
  createdAt: string;
}

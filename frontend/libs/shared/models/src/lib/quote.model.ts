import type { Present } from './wire';
import {
  quoteDtoStatusValues,
  quoteDtoContinuationOperationValues,
  quoteDocumentDtoDocumentTypeValues,
  rampStepDtoPriceBasisValues,
  rampEscalatorDtoModeValues,
  type components as QuoteWireComponents,
} from './generated/quote-service';
import { CRM_STATUS_TONES } from './status-tokens';

type QuoteWire = QuoteWireComponents['schemas'];

/**
 * Quote domain models.
 * Aligned to quote-service (`com.opencrm.quote.*`).
 *
 * QuoteDealType is distinct from CRM DealType (`deal.model.ts`).
 * QuoteApprovalState is distinct from pricing approval strings on PricingResult.
 */

/** Mirrors: com.opencrm.quote.quote.QuoteStatus */
export type QuoteStatus = NonNullable<QuoteWire['QuoteDto']['status']>;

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

export const QUOTE_STATUSES = quoteDtoStatusValues;

export function isQuoteStatus(value: unknown): value is QuoteStatus {
  return (
    typeof value === 'string' &&
    (QUOTE_STATUSES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.quote.quote.DealType
 * NOT the same as CRM DealType (NEW_BUSINESS, RENEWAL, …).
 */
export type QuoteDealType = NonNullable<QuoteWire['QuoteDto']['dealType']>;

/**
 * Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest.Operation
 * Distinct from QuoteDealType — EXTENSION stays dealType RENEWAL on the quote.
 */
export type QuoteContinuationOperation = NonNullable<
  QuoteWire['QuoteDto']['continuationOperation']
>;

export const QUOTE_CONTINUATION_OPERATIONS =
  quoteDtoContinuationOperationValues;

/** Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest.RenewalSourceMode */
export type RenewalSourceMode = NonNullable<
  QuoteWire['QuoteContinuationRequest']['renewalSourceMode']
>;

/** Mirrors: com.opencrm.quote.quote.RenewalCreationMode */
export type RenewalCreationMode = NonNullable<
  QuoteWire['QuoteContinuationRequest']['renewalCreationMode']
>;

/** Mirrors: com.opencrm.quote.quote.PriorTermUsageContext */
export type PriorTermUsageContext = QuoteWire['PriorTermUsageContext'];

/** Mirrors: com.opencrm.quote.quote.ContinuationLineItemRequest */
export type ContinuationLineItemRequest =
  QuoteWire['ContinuationLineItemRequest'];

/**
 * Mirrors: com.opencrm.quote.quote.QuoteContinuationRequest
 * Sent to POST /api/v1/quotes/continuations (renewal-from-assets uses renewalSourceMode).
 */
export type QuoteContinuationRequest = QuoteWire['QuoteContinuationRequest'];

export const QUOTE_DEAL_TYPE_LABELS: Record<QuoteDealType, string> = {
  NEW: 'New',
  AMENDMENT: 'Amendment',
  RENEWAL: 'Renewal',
  EXPANSION: 'Expansion',
};

/** Mirrors: com.opencrm.quote.quote.ApprovalState */
export type QuoteApprovalState = NonNullable<
  QuoteWire['QuoteDto']['approvalState']
>;

export const QUOTE_APPROVAL_STATE_LABELS: Record<QuoteApprovalState, string> = {
  NONE: 'None',
  PENDING: 'Pending',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};

/** Mirrors: com.opencrm.quote.lineitem.LineItemType */
export type LineItemType =
  'PRODUCT' | 'SERVICE' | 'SUBSCRIPTION' | 'DISCOUNT' | 'FEE' | 'TAX';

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
export const RAMP_PRICE_BASES = rampStepDtoPriceBasisValues;
export type RampPriceBasis = (typeof RAMP_PRICE_BASES)[number];

export const RAMP_PRICE_BASIS_LABELS: Record<RampPriceBasis, string> = {
  ABSOLUTE: 'Absolute unit price',
  DISCOUNT_FRACTION: 'Discount fraction off list',
};

/** Mirrors RampEscalator.mode. PERCENT amount is percent points (5 means 5%). */
export const RAMP_ESCALATOR_MODES = rampEscalatorDtoModeValues;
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
export type RampStep = Present<
  QuoteWire['RampStepDto'],
  'sequence' | 'startMonth' | 'months' | 'quantity' | 'priceBasis'
>;

/**
 * Authoring generator only. Expansion is POST .../ramp-schedule/expand.
 * The server stores the expanded steps; these inputs are display-only.
 * PERCENT amount is percent points (5 means 5%). AMOUNT is a currency delta.
 */
export type RampEscalator = Present<
  QuoteWire['RampEscalatorDto'],
  'startPrice' | 'mode' | 'amount' | 'everyMonths'
>;

/** Line write body: steps, plus the escalator when the user generated or kept one. */
export type RampSchedule = Omit<
  QuoteWire['RampScheduleDto'],
  'steps' | 'escalator'
> & {
  steps: RampStep[];
  escalator?: RampEscalator;
};

/**
 * POST /api/v1/quotes/{quoteId}/ramp-schedule/expand
 * Does not persist. durationInMonths is the quote term.
 */
export type RampScheduleExpandRequest = Omit<
  Present<QuoteWire['RampExpandRequest'], 'durationInMonths'>,
  'escalator'
> & {
  escalator: RampEscalator;
};

/**
 * POST /api/v1/quotes/{quoteId}/ramp-schedule/extend
 * Without lineItemId and expectedQuoteVersion this previews only. Supplying both
 * commits the selected schedule and quote term together.
 * durationInMonths is the term after extension, not the months to add.
 */
export type RampScheduleExtendRequest = Omit<
  Present<QuoteWire['RampExtendRequest'], 'durationInMonths'>,
  'steps' | 'escalator'
> & {
  steps: RampStep[];
  escalator: RampEscalator;
};

export type RampScheduleExtendResult = Omit<RampSchedule, 'endDate'> & {
  endDate?: string | null;
};

/**
 * Per-period price result. Present on the line only when the quote payload includes it.
 * netUnitPrice / netMonthly / periodAmount are the preview columns.
 */
export type RampPricedPeriod = Present<
  QuoteWire['PricedPeriodView'],
  'sequence' | 'months' | 'quantity'
>;

/**
 * Mirrors: com.opencrm.quote.lineitem.QuoteLineItemDto
 * Nested under QuoteDto.lineItems; also returned by line-item endpoints.
 *
 * productType is a free string on the wire (may hold catalog or pricing codes).
 */
export type QuoteLineItemDto = Omit<
  Present<
    QuoteWire['QuoteLineItemDto'],
    | 'id'
    | 'uuid'
    | 'productExternalId'
    | 'quantity'
    | 'sortOrder'
    | 'createdAt'
    | 'updatedAt'
  >,
  'schedule' | 'pricedPeriods'
> & {
  schedule?: RampSchedule;
  pricedPeriods?: RampPricedPeriod[];
};

/**
 * Mirrors: com.opencrm.quote.lineitem.LineItemCreateRequest
 * Sent to POST /api/v1/quotes/:id/line-items
 */
export type LineItemCreateRequest = Omit<
  QuoteWire['LineItemCreateRequest'],
  'schedule'
> & {
  schedule?: RampSchedule | null;
};

/**
 * Mirrors: com.opencrm.quote.quote.QuoteDto
 * Returned by GET /api/v1/quotes, GET /api/v1/quotes/:id
 */
/** Server-authoritative ramp policy result. discountPercent uses percent points (32 means 32%). */
export type RampGovernance = QuoteWire['RampGovernanceDto'];

export type QuoteDto = Omit<
  Present<
    QuoteWire['QuoteDto'],
    | 'id'
    | 'uuid'
    | 'name'
    | 'customerExternalId'
    | 'status'
    | 'durationInMonths'
    | 'createdAt'
    | 'updatedAt'
  >,
  'lineItems' | 'priceGuaranteeEndDate' | 'commercialDependencyDigest'
> & {
  lineItems?: QuoteLineItemDto[];
  priceGuaranteeEndDate?: string | null;
  commercialDependencyDigest?: string | null;
};

/**
 * Mirrors: com.opencrm.quote.quote.QuoteCreateRequest
 * Sent to POST /api/v1/quotes
 */
export type QuoteCreateRequest = QuoteWire['QuoteCreateRequest'];

/**
 * Mirrors: com.opencrm.quote.quote.QuoteUpdateRequest
 * Sent to PUT /api/v1/quotes/:id
 */
export type QuoteUpdateRequest = QuoteWire['QuoteUpdateRequest'];

/**
 * Mirrors: com.opencrm.quote.document.DocumentType
 * Quote PDF generation types (quote-service documents API).
 * Distinct from document-generation microservice DocumentType.
 */
export type DocumentType = NonNullable<
  QuoteWire['QuoteDocumentDto']['documentType']
>;

export const DOCUMENT_TYPES = quoteDocumentDtoDocumentTypeValues;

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
export type QuoteDocumentDto = Present<
  QuoteWire['QuoteDocumentDto'],
  'id' | 'uuid' | 'quoteId' | 'documentType' | 'createdAt'
>;

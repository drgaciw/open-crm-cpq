import type { Present } from './wire';
import {
  approvalRequestDtoTierValues,
  approvalRequestDtoStatusValues,
  type components as QuoteWireComponents,
} from './generated/quote-service';

type QuoteWire = QuoteWireComponents['schemas'];
/**
 * Quote approval BFF models.
 * Aligned to quote-service (`com.opencrm.quote.approval.*`).
 * FE must call `/api/v1/quotes/approvals/**` — not approval-routing `/api/v1/approvals/**`.
 */

/** Mirrors: com.opencrm.quote.approval.ApprovalTier */
export type ApprovalTier = NonNullable<QuoteWire['ApprovalRequestDto']['tier']>;

export const APPROVAL_TIERS = approvalRequestDtoTierValues;

export const APPROVAL_TIER_LABELS: Record<ApprovalTier, string> = {
  DEAL_DESK: 'Deal Desk',
  SALES_VP: 'Sales VP',
  CFO: 'CFO',
};

export function isApprovalTier(value: unknown): value is ApprovalTier {
  return (
    typeof value === 'string' &&
    (APPROVAL_TIERS as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalStatus
 * Named ApprovalRequestStatus to avoid clashing with quote ApprovalState.
 */
export type ApprovalRequestStatus = NonNullable<
  QuoteWire['ApprovalRequestDto']['status']
>;

export const APPROVAL_REQUEST_STATUSES = approvalRequestDtoStatusValues;

export const APPROVAL_REQUEST_STATUS_LABELS: Record<
  ApprovalRequestStatus,
  string
> = {
  PENDING: 'Pending',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  SUPERSEDED: 'Superseded',
};

export function isApprovalRequestStatus(
  value: unknown,
): value is ApprovalRequestStatus {
  return (
    typeof value === 'string' &&
    (APPROVAL_REQUEST_STATUSES as readonly string[]).includes(value)
  );
}

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalRequestDto & RoutingApprovalDto (DRG-1005).
 * Returned by GET /api/v1/quotes/approvals/inbox and approve/reject POSTs.
 */
export type ApprovalRequestDto = Omit<
  Present<
    QuoteWire['ApprovalRequestDto'],
    'id' | 'quoteId' | 'tier' | 'status'
  >,
  'slaDeadline' | 'escalatedAt' | 'escalatedFromTier' | 'escalationPath'
> & {
  slaDeadline?: string | null;
  escalatedAt?: string | null;
  escalatedFromTier?: string | null;
  escalationPath?: string | null;
};

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalHistoryEntryDto.
 * Returned by GET /api/v1/quotes/{quoteId}/approvals/history and
 * POST /api/v1/quotes/{quoteId}/approvals/{approvalId}/comments.
 */
export type ApprovalHistoryEntryDto = Omit<
  Present<QuoteWire['ApprovalHistoryEntryDto'], 'id' | 'kind' | 'occurredAt'>,
  'quoteId'
> & {
  quoteId?: string | number | null;
};

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalCommentRequest.
 * Body for POST /api/v1/quotes/{quoteId}/approvals/{approvalId}/comments.
 */
export type ApprovalCommentRequest = QuoteWire['ApprovalCommentRequest'];

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalResponseRequest
 * Body for POST .../approvals/{id}/approve|reject. There is no approver field: the
 * gateway session's user is the approver (ADR-016 decision 6).
 */
export type ApprovalResponseRequest = QuoteWire['ApprovalResponseRequest'];

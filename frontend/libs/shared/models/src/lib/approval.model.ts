/**
 * Quote approval BFF models.
 * Aligned to quote-service (`com.opencrm.quote.approval.*`).
 * FE must call `/api/v1/quotes/approvals/**` — not approval-routing `/api/v1/approvals/**`.
 */

/** Mirrors: com.opencrm.quote.approval.ApprovalTier */
export type ApprovalTier = 'DEAL_DESK' | 'SALES_VP' | 'CFO';

export const APPROVAL_TIERS: readonly ApprovalTier[] = [
  'DEAL_DESK',
  'SALES_VP',
  'CFO',
];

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
export type ApprovalRequestStatus =
  | 'PENDING'
  | 'APPROVED'
  | 'REJECTED'
  | 'SUPERSEDED';

export const APPROVAL_REQUEST_STATUSES: readonly ApprovalRequestStatus[] = [
  'PENDING',
  'APPROVED',
  'REJECTED',
  'SUPERSEDED',
];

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
export interface ApprovalRequestDto {
  id: number;
  uuid?: string;
  quoteId: number;
  tier: ApprovalTier;
  status: ApprovalRequestStatus;
  requestedBy?: string;
  approver?: string;
  comments?: string;
  requestedAt?: string;
  respondedAt?: string;
  /** Server-computed SLA deadline (ISO-8601 instant, DRG-1005). Never client-supplied. */
  slaDeadline?: string | null;
  /** Prior tier before SLA escalation (e.g. DEAL_DESK, DRG-1005). */
  escalatedFromTier?: string | null;
  /** Timestamp when SLA escalation occurred (ISO-8601 instant, DRG-1005). */
  escalatedAt?: string | null;
  /** Escalation trail recorded by approval-routing (e.g. DEAL_DESK->SALES_VP, DRG-1005). */
  escalationPath?: string | null;
  /**
   * Set when `status` is SUPERSEDED: the approval that replaced this one. A superseded approval is history; deciding
   * it answers 409 APPROVAL_SUPERSEDED (owner decision 9).
   */
  supersededBy?: number;
  createdAt?: string;
}

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalHistoryEntryDto.
 * Returned by GET /api/v1/quotes/{quoteId}/approvals/history and
 * POST /api/v1/quotes/{quoteId}/approvals/{approvalId}/comments.
 */
export interface ApprovalHistoryEntryDto {
  id: number;
  approvalId?: number | null;
  quoteId?: string | number | null;
  quoteVersion?: number | null;
  commentId?: number | null;
  parentCommentId?: number | null;
  kind: string;
  eventName?: string | null;
  occurredAt: string;
  actorId?: string | null;
  body?: string | null;
  fromTier?: string | null;
  toTier?: string | null;
}

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalCommentRequest.
 * Body for POST /api/v1/quotes/{quoteId}/approvals/{approvalId}/comments.
 */
export interface ApprovalCommentRequest {
  body: string;
  parentCommentId?: number | null;
}

/**
 * Mirrors: com.opencrm.quote.approval.ApprovalResponseRequest
 * Body for POST .../approvals/{id}/approve|reject. There is no approver field: the
 * gateway session's user is the approver (ADR-016 decision 6).
 */
export interface ApprovalResponseRequest {
  comments?: string;
}

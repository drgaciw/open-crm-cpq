import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SHOW_ERROR_INLINE } from '@frontend/shared-data-access';
import { Observable, finalize, map, tap } from 'rxjs';
import {
  ApprovalCommentRequest,
  ApprovalHistoryEntryDto,
  ApprovalRequestDto,
  ApprovalRequestStatus,
  ApprovalResponseRequest,
  ApprovalTier,
  isApprovalRequestStatus,
  isApprovalTier,
} from '@frontend/shared-models';

interface RawApiEnvelope<T> {
  success?: boolean;
  data?: T;
}

/** Raw row returned by either RoutingApprovalDto (/inbox) or ApprovalRequestDto. */
interface RawApprovalWireRow {
  id: number;
  uuid?: string;
  quoteId: number | string;
  tier?: string;
  approvalTier?: string;
  status?: string;
  requestedBy?: string;
  requesterId?: string;
  approver?: string;
  approverId?: string;
  comments?: string;
  decisionComment?: string;
  reason?: string;
  rejectionReason?: string;
  requestedAt?: string;
  submittedAt?: string;
  respondedAt?: string;
  approvedAt?: string;
  rejectedAt?: string;
  slaDeadline?: string | null;
  escalatedFromTier?: string | null;
  escalatedAt?: string | null;
  escalationPath?: string | null;
  supersededBy?: number;
  createdAt?: string;
}

function unwrapEnvelope<T>(payload: RawApiEnvelope<T> | T): T {
  if (
    payload !== null &&
    typeof payload === 'object' &&
    'success' in payload &&
    'data' in payload
  ) {
    return (payload as RawApiEnvelope<T>).data as T;
  }
  return payload as T;
}

function normalizeApprovalRow(raw: RawApprovalWireRow): ApprovalRequestDto {
  const rawTier = raw.tier ?? raw.approvalTier;
  const tier: ApprovalTier = isApprovalTier(rawTier) ? rawTier : 'DEAL_DESK';
  const rawStatus = raw.status;
  const status: ApprovalRequestStatus = isApprovalRequestStatus(rawStatus)
    ? rawStatus
    : 'PENDING';
  const numericQuoteId =
    typeof raw.quoteId === 'number' ? raw.quoteId : Number(raw.quoteId);

  const normalized: ApprovalRequestDto = {
    id: raw.id,
    quoteId: Number.isFinite(numericQuoteId) ? numericQuoteId : 0,
    tier,
    status,
  };

  if (raw.uuid !== undefined) {
    normalized.uuid = raw.uuid;
  }
  const requestedBy = raw.requestedBy ?? raw.requesterId;
  if (requestedBy !== undefined) {
    normalized.requestedBy = requestedBy;
  }
  const approver = raw.approver ?? raw.approverId;
  if (approver !== undefined) {
    normalized.approver = approver;
  }
  const comments =
    raw.comments ?? raw.decisionComment ?? raw.rejectionReason ?? raw.reason;
  if (comments !== undefined) {
    normalized.comments = comments;
  }
  const requestedAt = raw.requestedAt ?? raw.submittedAt;
  if (requestedAt !== undefined) {
    normalized.requestedAt = requestedAt;
  }
  const respondedAt = raw.respondedAt ?? raw.approvedAt ?? raw.rejectedAt;
  if (respondedAt !== undefined) {
    normalized.respondedAt = respondedAt;
  }
  if (raw.slaDeadline !== undefined) {
    normalized.slaDeadline = raw.slaDeadline;
  }
  if (raw.escalatedFromTier !== undefined) {
    normalized.escalatedFromTier = raw.escalatedFromTier;
  }
  if (raw.escalatedAt !== undefined) {
    normalized.escalatedAt = raw.escalatedAt;
  }
  if (raw.escalationPath !== undefined) {
    normalized.escalationPath = raw.escalationPath;
  }
  if (raw.supersededBy !== undefined) {
    normalized.supersededBy = raw.supersededBy;
  }
  if (raw.createdAt !== undefined) {
    normalized.createdAt = raw.createdAt;
  }

  return normalized;
}

/**
 * Approval inbox HTTP service against quote-service BFF (ADR-013, DRG-1005).
 * Paths: `/api/v1/quotes/**` ONLY — never approval-routing `/api/v1/approvals/**`.
 * Signal-state pattern matches {@link QuoteService}.
 */
@Injectable({ providedIn: 'root' })
export class ApprovalService {
  private readonly http = inject(HttpClient);
  /** Quote BFF bases — do not point at approval-routing. */
  private readonly quotesBasePath = '/api/v1/quotes';
  private readonly basePath = '/api/v1/quotes/approvals';
  private readonly listReadConfirmed = signal(false);

  readonly pending = signal<ApprovalRequestDto[]>([]);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);

  readonly isEmpty = computed(
    () => this.listReadConfirmed() && this.pending().length === 0 && !this.loading(),
  );

  /** Loads the caller's role-scoped approval inbox via GET /api/v1/quotes/approvals/inbox (DRG-1005). */
  listInbox(): void {
    this.listReadConfirmed.set(false);
    this.error.set(null);
    this.loading.set(true);
    this.http
      .get<RawApiEnvelope<RawApprovalWireRow[]> | RawApprovalWireRow[]>(
        `${this.basePath}/inbox`,
        { context: new HttpContext().set(SHOW_ERROR_INLINE, true) },
      )
      .pipe(
        map((payload) => {
          const rows = unwrapEnvelope(payload);
          return Array.isArray(rows) ? rows.map(normalizeApprovalRow) : [];
        }),
        finalize(() => this.loading.set(false)),
      )
      .subscribe({
        next: (rows) => {
          this.pending.set(rows);
          this.listReadConfirmed.set(true);
        },
        error: (err) => {
          const unavailable = err?.status === 0 || err?.status >= 500 ||
            err?.error?.errorCode === 'APPROVAL_ROUTING_UNAVAILABLE';
          const message = unavailable
            ? 'Approvals are temporarily unavailable. Please try again shortly.'
            : err?.error?.message || err?.message || 'Could not load approvals.';
          const traceId = err?.error?.traceId;
          this.error.set(traceId ? `${message} (Trace ID: ${traceId})` : message);
        },
      });
  }

  /** Backward-compatible alias delegating to the role-scoped /inbox endpoint (DRG-1005). */
  listPending(): void {
    this.listInbox();
  }

  approve(
    id: number,
    request: ApprovalResponseRequest = {},
  ): Observable<ApprovalRequestDto> {
    return this.http
      .post<RawApiEnvelope<RawApprovalWireRow> | RawApprovalWireRow>(
        `${this.basePath}/${id}/approve`,
        request,
      )
      .pipe(
        map((payload) => normalizeApprovalRow(unwrapEnvelope(payload))),
        tap(() => this.removeFromPending(id)),
      );
  }

  reject(
    id: number,
    request: ApprovalResponseRequest = {},
  ): Observable<ApprovalRequestDto> {
    return this.http
      .post<RawApiEnvelope<RawApprovalWireRow> | RawApprovalWireRow>(
        `${this.basePath}/${id}/reject`,
        request,
      )
      .pipe(
        map((payload) => normalizeApprovalRow(unwrapEnvelope(payload))),
        tap(() => this.removeFromPending(id)),
      );
  }

  /** Fetches approval decisions, escalations, and comments for a quote via the quote BFF. */
  getHistory(quoteId: number): Observable<ApprovalHistoryEntryDto[]> {
    return this.http
      .get<RawApiEnvelope<ApprovalHistoryEntryDto[]> | ApprovalHistoryEntryDto[]>(
        `${this.quotesBasePath}/${quoteId}/approvals/history`,
      )
      .pipe(
        map((payload) => {
          const entries = unwrapEnvelope(payload);
          return Array.isArray(entries) ? entries : [];
        }),
      );
  }

  /** Posts an approver collaboration comment through the quote BFF (never /api/v1/approvals/**). */
  addComment(
    quoteId: number,
    approvalId: number,
    body: string,
    parentCommentId?: number | null,
  ): Observable<ApprovalHistoryEntryDto> {
    const request: ApprovalCommentRequest =
      parentCommentId !== undefined && parentCommentId !== null
        ? { body, parentCommentId }
        : { body };
    return this.http
      .post<RawApiEnvelope<ApprovalHistoryEntryDto> | ApprovalHistoryEntryDto>(
        `${this.quotesBasePath}/${quoteId}/approvals/${approvalId}/comments`,
        request,
      )
      .pipe(map((payload) => unwrapEnvelope(payload)));
  }

  private removeFromPending(id: number): void {
    this.pending.update((rows) => rows.filter((r) => r.id !== id));
  }
}

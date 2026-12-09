import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, of } from 'rxjs';
import type { JevSuggestionEnvelope, QuoteDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { type WizardRefusal, refusalForConflict } from '../../wizard-state';

export type WizardApprovalAction = 'submit' | 'approve' | 'reject' | 'send' | 'accept';

interface ErrorEnvelopeShape {
  status?: unknown;
  errorCode?: unknown;
  message?: unknown;
  error?: unknown;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function readHttpStatus(err: unknown): number | null {
  if (err instanceof HttpErrorResponse) {
    return err.status;
  }
  if (isRecord(err) && typeof err['status'] === 'number' && Number.isFinite(err['status'])) {
    return err['status'];
  }
  return null;
}

function readNonEmptyString(value: unknown): string | null {
  if (typeof value === 'string') {
    const trimmed = value.trim();
    return trimmed.length > 0 ? trimmed : null;
  }
  return null;
}

/**
 * Returns true when the error represents an HTTP 409 Conflict
 * (either an Angular HttpErrorResponse or a plain error shape with status 409).
 */
export function isConflictError(err: unknown): boolean {
  if (err instanceof HttpErrorResponse && err.status === 409) {
    return true;
  }
  const candidate = err as ErrorEnvelopeShape | null | undefined;
  return typeof candidate?.status === 'number' && candidate.status === 409;
}

/**
 * Classifies an HTTP 409 conflict into a wizard refusal code (`STALE_PRICE` vs `VERSION_CHANGED`).
 */
export function classifyConflict(err: unknown): WizardRefusal {
  return refusalForConflict(err);
}

/**
 * Formats stage mutation errors into H1-shaped banner text (`message [CODE]` when errorCode is present),
 * adding clear guidance for HTTP 403 (permission denied) and HTTP 503/0 (service unavailable).
 */
export function formatStageError(err: unknown): string {
  const outer = isRecord(err) ? err : {};
  const body = isRecord(outer['error']) ? outer['error'] : {};
  const code =
    readNonEmptyString(outer['errorCode']) ?? readNonEmptyString(body['errorCode']);
  const bodyMessage = readNonEmptyString(body['message']);
  const status = readHttpStatus(err);

  let message: string;
  if (bodyMessage) {
    message = bodyMessage;
  } else if (status === 403) {
    message =
      'Permission denied. You do not have authority to perform this approval or acceptance action.';
  } else if (status === 503 || status === 0) {
    message = 'Quote service is temporarily unavailable. Retry shortly or verify status in Quotes.';
  } else {
    const fallbackMessage =
      err instanceof Error
        ? readNonEmptyString(err.message)
        : readNonEmptyString(outer['message']);
    message = fallbackMessage ?? 'Unable to complete the quote action.';
  }

  return code ? `${message} [${code}]` : message;
}

/**
 * BFF adapter for the quote wizard Approval & Acceptance stage (DRG-709).
 * Delegates exclusively to {@link QuoteService} (`/api/v1/quotes/:id/...`) and never calls
 * `/api/v1/approvals/**` write endpoints directly.
 */
@Injectable({ providedIn: 'root' })
export class WizardApprovalAdapter {
  private readonly quoteService = inject(QuoteService);

  /**
   * Submits a quote for server-derived approval through QuoteService BFF
   * (`POST /api/v1/quotes/{id}/approvals` with `{ expectedVersion }` only — no client tier).
   */
  submit(quoteId: number, expectedVersion: number): Observable<QuoteDto> {
    return this.quoteService.submit(quoteId, expectedVersion);
  }

  approve(quoteId: number): Observable<QuoteDto> {
    return this.quoteService.approve(quoteId);
  }

  reject(quoteId: number, reason?: string): Observable<QuoteDto> {
    const trimmed = reason?.trim();
    return this.quoteService.reject(quoteId, trimmed ? trimmed : undefined);
  }

  send(quoteId: number): Observable<QuoteDto> {
    return this.quoteService.send(quoteId);
  }

  accept(quoteId: number): Observable<QuoteDto> {
    return this.quoteService.accept(quoteId);
  }

  /**
   * Optional fail-open advisory approval-tier suggestion (ADR-015).
   * Always resolves to `null` on any HTTP/network error so approval and acceptance actions are never blocked.
   */
  getTierSuggestion(quoteId: number): Observable<JevSuggestionEnvelope | null> {
    return this.quoteService.getTierSuggestion(quoteId).pipe(catchError(() => of(null)));
  }
}

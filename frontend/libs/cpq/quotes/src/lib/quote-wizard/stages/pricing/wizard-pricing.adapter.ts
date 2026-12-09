import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, map, of } from 'rxjs';
import { PriceBookService } from '@frontend/cpq-pricing-data-access';
import type { QuoteDto, QuoteUpdateRequest } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { WizardRefusal, WizardState, refusalForConflict } from '../../wizard-state';

/**
 * DRG-708 ([UI-CPQ-01.4]) Pricing & Quote stage adapter.
 * Wraps existing QuoteService BFF mutations (calculate, update, submit) and read-only
 * PriceBookService context lookups. Performs zero client-side price math and stores
 * zero authoritative state in browser storage.
 */

export type PricingMutationKind = 'update' | 'calculate' | 'submit';

export type StalePriceReason =
  | 'NO_LINES'
  | 'TOTAL_MISSING'
  | 'RAMP_SCHEDULE_STALE'
  | 'WIZARD_STALE_REFUSAL'
  | 'COMMERCIAL_EDITS_DIRTY'
  | 'REPRICE_REQUIRED_AFTER_UPDATE';

export interface StalePriceEvaluation {
  readonly stale: boolean;
  readonly reasons: readonly StalePriceReason[];
}

export type PricingSubmitBlockReason =
  | 'BUSY'
  | 'NON_SUBMITTABLE_STATUS'
  | 'NO_LINES'
  | 'UNPRICED'
  | 'RAMP_STALE'
  | 'WIZARD_REFUSAL'
  | 'ACTIVE_CONFLICT'
  | 'DIRTY_COMMERCIAL_EDITS'
  | 'NEEDS_REPRICE_AFTER_EDIT';

export interface PricingSubmitEligibility {
  readonly canSubmit: boolean;
  readonly reasons: readonly PricingSubmitBlockReason[];
  readonly primaryMessage: string | null;
}

export interface PricingConflictInfo {
  readonly refusal: WizardRefusal;
  readonly errorCode: string | null;
  readonly message: string;
  readonly rawError: unknown;
}

export interface PricingMutationFailure {
  readonly kind: 'conflict' | 'error';
  readonly status: number | null;
  readonly errorCode: string | null;
  readonly message: string;
  readonly conflict: PricingConflictInfo | null;
  readonly unavailable: boolean;
  readonly rawError: unknown;
}

export type PricingMutationResult =
  | { readonly ok: true; readonly quote: QuoteDto }
  | { readonly ok: false; readonly failure: PricingMutationFailure };

export interface CommercialTermsDraft {
  readonly durationInMonths: number | null;
  readonly region: string;
  readonly validUntil: string;
  readonly notes: string;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Formats ISO date strings into YYYY-MM-DD for native date inputs. */
export function toDateInputValue(value: string | undefined | null): string {
  if (!value) {
    return '';
  }
  const trimmed = value.trim();
  return trimmed.length >= 10 ? trimmed.slice(0, 10) : trimmed;
}

/** Extracts an editable commercial-terms snapshot from an authoritative server QuoteDto. */
export function extractCommercialTerms(quote: QuoteDto): CommercialTermsDraft {
  return {
    durationInMonths:
      typeof quote.durationInMonths === 'number' && Number.isFinite(quote.durationInMonths)
        ? quote.durationInMonths
        : null,
    region: (quote.region ?? '').trim(),
    validUntil: toDateInputValue(quote.validUntil),
    notes: (quote.notes ?? '').trim(),
  };
}

/** True when the user's commercial-terms form differs from the last synced server quote. */
export function isCommercialDraftDirty(
  baseline: CommercialTermsDraft,
  draft: CommercialTermsDraft,
): boolean {
  const baseDuration = baseline.durationInMonths ?? null;
  const draftDuration =
    draft.durationInMonths !== null && Number.isFinite(draft.durationInMonths)
      ? Number(draft.durationInMonths)
      : null;

  return (
    baseDuration !== draftDuration ||
    baseline.region.trim() !== draft.region.trim() ||
    baseline.validUntil.trim() !== draft.validUntil.trim() ||
    baseline.notes.trim() !== draft.notes.trim()
  );
}

/**
 * Builds a minimal partial QuoteUpdateRequest for commercial terms only.
 * Never sends server-owned pricing totals, customer identity, deal type, or status.
 */
export function buildCommercialUpdateRequest(
  quote: QuoteDto,
  draft: CommercialTermsDraft,
): QuoteUpdateRequest {
  const request: QuoteUpdateRequest = {};

  if (draft.durationInMonths !== null && Number.isFinite(draft.durationInMonths)) {
    request.durationInMonths = Math.trunc(Number(draft.durationInMonths));
  }

  const region = draft.region.trim();
  if (region) {
    request.region = region;
  }

  const validUntil = draft.validUntil.trim();
  if (validUntil) {
    request.validUntil = validUntil;
  }

  const notes = draft.notes.trim();
  const previousNotes = (quote.notes ?? '').trim();
  if (notes || (previousNotes !== '' && notes !== previousNotes)) {
    request.notes = notes;
  }

  return request;
}

/** Extracts numeric HTTP status (including 0 for network failures), or null if absent. */
export function extractHttpStatus(error: unknown): number | null {
  if (error instanceof HttpErrorResponse) {
    return Number.isFinite(error.status) ? error.status : null;
  }
  if (isRecord(error) && typeof error['status'] === 'number' && Number.isFinite(error['status'])) {
    return error['status'];
  }
  return null;
}

/** True when an error represents an HTTP 409 conflict. */
export function isHttpConflict(error: unknown): boolean {
  return extractHttpStatus(error) === 409;
}

/** Extracts canonical backend errorCode from either HttpErrorResponse.error or top-level error shape. */
export function extractErrorCode(error: unknown): string | null {
  if (!isRecord(error)) {
    return null;
  }
  const nested = isRecord(error['error']) ? error['error'] : null;
  const rawCode = nested?.['errorCode'] ?? error['errorCode'];
  if (typeof rawCode === 'string' && rawCode.trim().length > 0) {
    return rawCode.trim();
  }
  return null;
}

/** Formats an error into H1 banner text: `message [CODE]` when errorCode is present. */
export function formatPricingHttpError(
  error: unknown,
  fallback = 'Pricing request failed. Retry or open the quote workspace.',
): string {
  const status = extractHttpStatus(error);
  const code = extractErrorCode(error);

  if (code === 'RAMP_SCHEDULE_STALE') {
    return 'Ramp schedule pricing is stale. Reload the quote and recalculate pricing before continuing. [RAMP_SCHEDULE_STALE]';
  }
  if (code === 'QUOTE_VERSION_CONFLICT') {
    return 'This quote was modified concurrently on the server. Reload the quote before saving or submitting. [QUOTE_VERSION_CONFLICT]';
  }
  if (code === 'STALE_APPROVAL_SUBMISSION') {
    return 'Approval submission is stale because the quote changed on the server. Reload the quote and recalculate before submitting. [STALE_APPROVAL_SUBMISSION]';
  }

  const outer = isRecord(error) ? error : null;
  const nested = outer && isRecord(outer['error']) ? outer['error'] : null;
  const nestedMessage =
    typeof nested?.['message'] === 'string' && nested['message'].trim().length > 0
      ? nested['message'].trim()
      : null;
  const outerMessage =
    typeof outer?.['message'] === 'string' && outer['message'].trim().length > 0
      ? outer['message'].trim()
      : null;

  let message: string;
  if (nestedMessage) {
    message = nestedMessage;
  } else if (status === 0 || status === 503) {
    message = 'Pricing or quote service is temporarily unavailable. No changes were applied.';
  } else if (outerMessage) {
    message = outerMessage;
  } else {
    message = fallback;
  }

  if (code && !message.includes(`[${code}]`)) {
    return `${message} [${code}]`;
  }
  return message;
}

function defaultActionFallback(action: PricingMutationKind): string {
  switch (action) {
    case 'calculate':
      return 'Unable to calculate quote pricing on the server.';
    case 'update':
      return 'Unable to save commercial terms on the server.';
    case 'submit':
      return 'Unable to submit quote for approval.';
  }
}

/** Classifies a quote mutation error into either a 409 conflict (via refusalForConflict) or H1 error. */
export function classifyPricingError(
  error: unknown,
  action: PricingMutationKind,
): PricingMutationFailure {
  const status = extractHttpStatus(error);
  const errorCode = extractErrorCode(error);
  const message = formatPricingHttpError(error, defaultActionFallback(action));

  if (status === 409) {
    const refusal = refusalForConflict(error);
    return {
      kind: 'conflict',
      status: 409,
      errorCode,
      message,
      conflict: {
        refusal,
        errorCode,
        message,
        rawError: error,
      },
      unavailable: false,
      rawError: error,
    };
  }

  return {
    kind: 'error',
    status,
    errorCode,
    message,
    conflict: null,
    unavailable: status === 0 || status === 503,
    rawError: error,
  };
}

/**
 * Evaluates stale-price conditions strictly from authoritative server fields plus local
 * commercial edit guards (DRG-705 Q1 / DRG-708 AC-2). Zero client-side price math.
 */
export function evaluateStalePrice(
  quote: QuoteDto,
  wizardState: WizardState,
  options: { readonly dirtyEdits: boolean; readonly needsRepriceAfterEdit: boolean },
): StalePriceEvaluation {
  const reasons: StalePriceReason[] = [];
  const lineCount = Array.isArray(quote.lineItems) ? quote.lineItems.length : 0;

  if (lineCount === 0) {
    reasons.push('NO_LINES');
  }
  if (
    quote.totalAmount === null ||
    quote.totalAmount === undefined ||
    !Number.isFinite(quote.totalAmount)
  ) {
    reasons.push('TOTAL_MISSING');
  }
  if (quote.rampScheduleStale === true) {
    reasons.push('RAMP_SCHEDULE_STALE');
  }
  if (wizardState.refusal === 'STALE_PRICE') {
    reasons.push('WIZARD_STALE_REFUSAL');
  }
  if (options.dirtyEdits) {
    reasons.push('COMMERCIAL_EDITS_DIRTY');
  }
  if (options.needsRepriceAfterEdit) {
    reasons.push('REPRICE_REQUIRED_AFTER_UPDATE');
  }

  return {
    stale: reasons.length > 0,
    reasons,
  };
}

/** True when commercial terms may be edited on this quote in the Pricing & Review stage. */
export function canAuthorCommercialTerms(quote: QuoteDto, wizardState: WizardState): boolean {
  if (quote.status !== 'DRAFT' && quote.status !== 'IN_REVIEW') {
    return false;
  }
  if (wizardState.stage === 'TERMINAL') {
    return false;
  }
  return (
    wizardState.refusal === null ||
    wizardState.refusal === 'STALE_PRICE'
  );
}

/** True when server-side recalculation can be triggered for this quote. */
export function canRecalculateQuote(
  quote: QuoteDto,
  wizardState: WizardState,
  busy: boolean,
): boolean {
  if (busy) {
    return false;
  }
  const lineCount = Array.isArray(quote.lineItems) ? quote.lineItems.length : 0;
  if (lineCount === 0) {
    return false;
  }
  return canAuthorCommercialTerms(quote, wizardState);
}

/**
 * Fail-closed submit guard (DRG-705 Q1 / DRG-708 AC-2).
 * Submit is blocked whenever lines are empty, totalAmount is absent, rampScheduleStale is true,
 * wizardState.refusal is non-null, a 409 conflict is active, commercial edits are dirty or
 * saved without a subsequent successful calculate, quote status is not DRAFT/IN_REVIEW, or busy.
 */
export function evaluateSubmitEligibility(
  quote: QuoteDto,
  wizardState: WizardState,
  options: {
    readonly dirtyEdits: boolean;
    readonly needsRepriceAfterEdit: boolean;
    readonly busy: boolean;
    readonly activeConflict?: boolean;
  },
): PricingSubmitEligibility {
  const reasons: PricingSubmitBlockReason[] = [];
  const lineCount = Array.isArray(quote.lineItems) ? quote.lineItems.length : 0;

  if (options.busy) {
    reasons.push('BUSY');
  }
  if (quote.status !== 'DRAFT' && quote.status !== 'IN_REVIEW') {
    reasons.push('NON_SUBMITTABLE_STATUS');
  }
  if (lineCount === 0) {
    reasons.push('NO_LINES');
  }
  if (
    quote.totalAmount === null ||
    quote.totalAmount === undefined ||
    !Number.isFinite(quote.totalAmount)
  ) {
    reasons.push('UNPRICED');
  }
  if (quote.rampScheduleStale === true) {
    reasons.push('RAMP_STALE');
  }
  if (wizardState.refusal !== null) {
    reasons.push('WIZARD_REFUSAL');
  }
  if (options.activeConflict === true) {
    reasons.push('ACTIVE_CONFLICT');
  }
  if (options.dirtyEdits) {
    reasons.push('DIRTY_COMMERCIAL_EDITS');
  }
  if (options.needsRepriceAfterEdit) {
    reasons.push('NEEDS_REPRICE_AFTER_EDIT');
  }

  return {
    canSubmit: reasons.length === 0,
    reasons,
    primaryMessage: describePrimarySubmitBlock(reasons, wizardState.refusal, quote.status),
  };
}

function describePrimarySubmitBlock(
  reasons: readonly PricingSubmitBlockReason[],
  refusal: WizardRefusal | null,
  status: QuoteDto['status'],
): string | null {
  if (reasons.length === 0) {
    return null;
  }
  if (reasons.includes('ACTIVE_CONFLICT') || refusal === 'VERSION_CHANGED') {
    return 'Reload the quote to resolve the version conflict before submitting.';
  }
  if (reasons.includes('NON_SUBMITTABLE_STATUS')) {
    return `Quotes in ${status} status cannot be submitted from the pricing stage.`;
  }
  if (reasons.includes('NO_LINES')) {
    return 'Add at least one line item in Stage 2 (Configure) before calculating or submitting.';
  }
  if (reasons.includes('DIRTY_COMMERCIAL_EDITS')) {
    return 'Save your commercial term edits and recalculate pricing before submitting for approval.';
  }
  if (reasons.includes('NEEDS_REPRICE_AFTER_EDIT')) {
    return 'Commercial terms changed after the last calculation. Recalculate pricing before submitting.';
  }
  if (reasons.includes('RAMP_STALE') || refusal === 'STALE_PRICE' || reasons.includes('UNPRICED')) {
    return 'Pricing is missing or stale. Recalculate pricing on the server before submitting for approval.';
  }
  if (reasons.includes('WIZARD_REFUSAL') && refusal !== null) {
    return `Submit is blocked by server wizard refusal (${refusal}).`;
  }
  if (reasons.includes('BUSY')) {
    return 'Wait for the current server request to complete before submitting.';
  }
  return 'Submit is blocked until server pricing checks pass.';
}

@Injectable({ providedIn: 'root' })
export class WizardPricingAdapter {
  private readonly quoteService = inject(QuoteService);
  private readonly priceBookService = inject(PriceBookService);

  /** Read-only price book reference signals from PriceBookService. */
  readonly priceBooks = this.priceBookService.priceBooks;
  readonly priceBooksLoading = this.priceBookService.loading;
  readonly priceBooksError = this.priceBookService.error;

  /** Read-only lookup of reference price books (filtered by quote region when available). */
  loadPriceBookContext(region?: string): void {
    const trimmed = region?.trim();
    if (trimmed) {
      this.priceBookService.listByRegion(trimmed, 0, 10);
      return;
    }
    this.priceBookService.list(0, 10, 'name,asc');
  }

  /** Executes authoritative server-side quote pricing via QuoteService.calculate. */
  calculatePricing(quoteId: number): Observable<PricingMutationResult> {
    return this.quoteService.calculate(quoteId).pipe(
      map((quote): PricingMutationResult => ({ ok: true, quote })),
      catchError((error: unknown) =>
        of<PricingMutationResult>({
          ok: false,
          failure: classifyPricingError(error, 'calculate'),
        }),
      ),
    );
  }

  /** Persists commercial terms via QuoteService.update (PUT /api/v1/quotes/:id). */
  updateCommercialTerms(
    quoteId: number,
    request: QuoteUpdateRequest,
  ): Observable<PricingMutationResult> {
    return this.quoteService.update(quoteId, request).pipe(
      map((quote): PricingMutationResult => ({ ok: true, quote })),
      catchError((error: unknown) =>
        of<PricingMutationResult>({
          ok: false,
          failure: classifyPricingError(error, 'update'),
        }),
      ),
    );
  }

  /**
   * Submits a freshly calculated quote for server-derived approval via QuoteService.submit
   * (`POST /api/v1/quotes/{id}/approvals` with `{ expectedVersion }` only — no client tier).
   */
  submitForApproval(quoteId: number, expectedVersion: number): Observable<PricingMutationResult> {
    return this.quoteService.submit(quoteId, expectedVersion).pipe(
      map((quote): PricingMutationResult => ({ ok: true, quote })),
      catchError((error: unknown) =>
        of<PricingMutationResult>({
          ok: false,
          failure: classifyPricingError(error, 'submit'),
        }),
      ),
    );
  }
}

import { JevSuggestionEnvelope } from '@frontend/shared-models';
import { Service, inject, signal, computed } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Observable, finalize, map, switchMap, type Subscription } from 'rxjs';
import {
  ApprovalRequestDto,
  QuoteDto,
  QuoteCreateRequest,
  QuoteUpdateRequest,
  QuoteStatus,
  QuoteDealType,
  QuoteLineItemDto,
  LineItemCreateRequest,
  QuoteDocumentDto,
  DocumentType,
  PaginationMeta,
  SpringPageResponse,
  RampSchedule,
  RampScheduleExpandRequest,
  RampScheduleExtendRequest,
  RampScheduleExtendResult,
  RampStep,
} from '@frontend/shared-models';

export interface BulkLineItemRemovalRequest {
  lineItemIds: number[];
  expectedQuoteVersion: number;
}

/**
 * Request body for server-derived quote approval submission (`POST /api/v1/quotes/{id}/approvals`).
 * Intentionally excludes `tier`: the server derives the approval tier per DRG-1004 / ADR-013.
 */
export interface QuoteApprovalSubmitRequest {
  expectedVersion: number;
}

/** H1-shaped banner text: `message [CODE]` when errorCode is present. */
function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

/**
 * Quote HTTP service.
 * Signal-state pattern matches {@link DealService} (HttpClient + signals; not BaseCrudService).
 * Base path: `/api/v1/quotes` (quote-service via gateway).
 */
@Service()
export class QuoteService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/quotes';
  private pendingDetailRead?: Subscription;
  private viewRead = 0;
  private latestListRead = 0;

  readonly quotes = signal<QuoteDto[]>([]);
  readonly selectedQuote = signal<QuoteDto | null>(null);
  readonly lineItems = signal<QuoteLineItemDto[]>([]);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly missingQuoteId = signal<number | null>(null);
  readonly pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });

  readonly isEmpty = computed(() => this.quotes().length === 0 && !this.loading());

  list(
    page = 0,
    size = 20,
    sort = 'createdAt,desc',
    filters?: {
      status?: QuoteStatus;
      dealType?: QuoteDealType;
      customerExternalId?: string;
    },
  ): void {
    const listRead = ++this.latestListRead;
    const read = this.beginViewRead();
    let params = new HttpParams()
      .set('page', page)
      .set('size', size)
      .set('sort', sort);
    if (filters?.status) {
      params = params.set('status', filters.status);
    }
    if (filters?.dealType) {
      params = params.set('dealType', filters.dealType);
    }
    if (filters?.customerExternalId) {
      params = params.set('customerExternalId', filters.customerExternalId);
    }

    this.http
      .get<SpringPageResponse<QuoteDto>>(this.basePath, { params })
      .pipe(finalize(() => this.finishViewRead(read)))
      .subscribe({
        next: (p) => {
          // Only list queries supersede list results. Detail reads own view status separately.
          if (listRead !== this.latestListRead) {
            return;
          }
          this.quotes.set(p.content ?? (p as unknown as QuoteDto[]));
          if (p.totalElements !== undefined) {
            this.pagination.set({
              page: p.number ?? 0,
              size: p.size ?? size,
              totalElements: p.totalElements ?? 0,
              totalPages: p.totalPages ?? 0,
            });
          }
        },
        error: (err) => {
          if (read === this.viewRead) {
            this.error.set(httpErrorMessage(err));
          }
        },
      });
  }

  getById(id: number): void {
    const read = this.beginViewRead();
    this.selectedQuote.set(null);
    this.missingQuoteId.set(null);
    this.pendingDetailRead = this.http
      .get<QuoteDto>(`${this.basePath}/${id}`)
      .pipe(finalize(() => this.finishViewRead(read)))
      .subscribe({
        next: (quote) => this.selectedQuote.set(quote),
        error: (err) => {
          if (err instanceof HttpErrorResponse && err.status === 404) {
            this.missingQuoteId.set(id);
          }
          this.error.set(httpErrorMessage(err));
        },
      });
  }

  private beginViewRead(): number {
    // Claim shared view status before canceling the outgoing detail read's finalizer.
    const read = ++this.viewRead;
    this.pendingDetailRead?.unsubscribe();
    this.pendingDetailRead = undefined;
    this.error.set(null);
    this.loading.set(true);
    return read;
  }

  private finishViewRead(read: number): void {
    if (read === this.viewRead) {
      this.loading.set(false);
    }
  }

  getByQuoteNumber(quoteNumber: string): Observable<QuoteDto> {
    return this.http.get<QuoteDto>(
      `${this.basePath}/number/${encodeURIComponent(quoteNumber)}`,
    );
  }

  create(request: QuoteCreateRequest): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(this.basePath, request);
  }

  update(id: number, request: QuoteUpdateRequest): Observable<QuoteDto> {
    return this.http.put<QuoteDto>(`${this.basePath}/${id}`, request);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.basePath}/${id}`);
  }

  /**
   * Advisory approval-tier suggestion (ADR-015). Never a decision, never required: the endpoint always
   * answers 200 with a status, and callers must treat any failure as "no suggestion".
   */
  getTierSuggestion(id: number): Observable<JevSuggestionEnvelope> {
    return this.http.get<JevSuggestionEnvelope>(`${this.basePath}/${id}/approvals/tier-suggestion`);
  }

  /**
   * Opens a server-derived approval row via the quote-service BFF (`POST /api/v1/quotes/{id}/approvals`, DRG-1004).
   * Sends `{ expectedVersion }` only — never a client-supplied tier, and never calls `/api/v1/approvals/**`.
   */
  submitForApproval(id: number, expectedVersion: number): Observable<ApprovalRequestDto> {
    const body: QuoteApprovalSubmitRequest = { expectedVersion };
    return this.http.post<ApprovalRequestDto>(`${this.basePath}/${id}/approvals`, body);
  }

  /**
   * Submits a quote for server-derived approval (`POST /api/v1/quotes/{id}/approvals` with `{ expectedVersion }`)
   * and reads back the authoritative server `QuoteDto` (`GET /api/v1/quotes/{id}`).
   */
  submit(id: number, expectedVersion: number): Observable<QuoteDto> {
    return this.submitForApproval(id, expectedVersion).pipe(
      switchMap(() => this.http.get<QuoteDto>(`${this.basePath}/${id}`)),
    );
  }

  approve(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/approve`, {});
  }

  reject(id: number, reason?: string): Observable<QuoteDto> {
    let params = new HttpParams();
    if (reason) {
      params = params.set('reason', reason);
    }
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/reject`, {}, { params });
  }

  send(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/send`, {});
  }

  accept(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/accept`, {});
  }

  expire(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/expire`, {});
  }

  cancel(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/cancel`, {});
  }

  cloneQuote(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/clone`, {});
  }

  calculate(id: number): Observable<QuoteDto> {
    return this.http.post<QuoteDto>(`${this.basePath}/${id}/calculate`, {});
  }

  listLineItems(quoteId: number): void {
    this.error.set(null);
    this.loading.set(true);
    this.http
      .get<QuoteLineItemDto[]>(`${this.basePath}/${quoteId}/line-items`)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: (items) => this.lineItems.set(items ?? []),
        error: (err) => {
          this.error.set(err?.error?.message || err?.message || 'An error occurred');
        },
      });
  }

  addLineItem(quoteId: number, request: LineItemCreateRequest): Observable<QuoteLineItemDto> {
    return this.http.post<QuoteLineItemDto>(
      `${this.basePath}/${quoteId}/line-items`,
      request,
    );
  }

  updateLineItem(
    quoteId: number,
    lineItemId: number,
    request: LineItemCreateRequest,
  ): Observable<QuoteLineItemDto> {
    return this.http.put<QuoteLineItemDto>(
      `${this.basePath}/${quoteId}/line-items/${lineItemId}`,
      request,
    );
  }

  removeLineItem(quoteId: number, lineItemId: number): Observable<void> {
    return this.http.delete<void>(
      `${this.basePath}/${quoteId}/line-items/${lineItemId}`,
    );
  }

  bulkRemoveLineItems(quoteId: number, request: BulkLineItemRemovalRequest): Observable<void> {
    return this.http.post<void>(`${this.basePath}/${quoteId}/line-items/bulk-remove`, request);
  }

  /**
   * Expand an escalator into explicit steps.
   * POST /api/v1/quotes/{quoteId}/ramp-schedule/expand
   * Returns steps and writes nothing: quote signals stay as they are.
   * Does not change opencrm.pricing.ramp.enabled (that flag stays off).
   */
  expandRampSchedule(
    quoteId: number,
    request: RampScheduleExpandRequest,
  ): Observable<RampStep[]> {
    return this.http.post<RampSchedule | RampStep[]>(
      `${this.basePath}/${quoteId}/ramp-schedule/expand`,
      request,
    ).pipe(map(schedule => {
      // Current responses carry the schedule. Legacy previews returned the array directly.
      const steps = Array.isArray(schedule) ? schedule : schedule?.steps;
      if (!Array.isArray(steps)) throw new Error('Invalid ramp schedule preview');
      return steps;
    }));
  }

  /**
   * Append periods to an existing schedule.
   * POST /api/v1/quotes/{quoteId}/ramp-schedule/extend
   * The paired line/version fields commit the schedule and term atomically.
   * Without them this remains a preview. State is applied after the editor
   * accepts the response so changing the term does not invalidate that response.
   */
  extendRampSchedule(
    quoteId: number,
    request: RampScheduleExtendRequest,
  ): Observable<RampScheduleExtendResult> {
    return this.http.post<RampScheduleExtendResult>(
      `${this.basePath}/${quoteId}/ramp-schedule/extend`,
      request,
    );
  }

  applyRampExtension(quoteId: number, lineId: number, result: RampScheduleExtendResult): void {
    const current = this.selectedQuote();
    if (current?.id !== quoteId || result.durationInMonths == null || result.quoteVersion == null) return;
    if (current.version != null && current.version > result.quoteVersion) return;
    const lineItems = current.lineItems?.map(line => line.id === lineId
      ? { ...line, schedule: { steps: result.steps, escalator: result.escalator }, pricedPeriods: [] }
      : line);
    this.selectedQuote.set({ ...current, durationInMonths: result.durationInMonths,
      endDate: result.endDate === undefined ? current.endDate : result.endDate ?? undefined,
      version: result.quoteVersion, status: result.quoteStatus ?? current.status, rampScheduleStale: true, lineItems });
    this.lineItems.set(this.lineItems().map(line => line.id === lineId
      ? { ...line, schedule: { steps: result.steps, escalator: result.escalator }, pricedPeriods: [] }
      : line));
  }

  /**
   * Generate a quote PDF document.
   * POST /api/v1/quotes/:id/documents/generate?type= (default PROPOSAL).
   */
  generateDocuments(
    quoteId: number,
    type: DocumentType = 'PROPOSAL',
  ): Observable<QuoteDocumentDto> {
    const params = new HttpParams().set('type', type);
    return this.http.post<QuoteDocumentDto>(
      `${this.basePath}/${quoteId}/documents/generate`,
      {},
      { params },
    );
  }

  /** List document metadata for a quote. */
  listDocuments(quoteId: number): Observable<QuoteDocumentDto[]> {
    return this.http.get<QuoteDocumentDto[]>(
      `${this.basePath}/${quoteId}/documents`,
    );
  }

  /**
   * Download raw PDF bytes (not ApiResponse).
   * MUST use responseType blob — interceptor passes non-envelope bodies through.
   */
  downloadDocument(quoteId: number, documentId: number): Observable<Blob> {
    return this.http.get(
      `${this.basePath}/${quoteId}/documents/${documentId}/download`,
      { responseType: 'blob' },
    );
  }
}

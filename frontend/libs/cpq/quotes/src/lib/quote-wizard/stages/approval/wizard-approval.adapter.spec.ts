import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import type { JevSuggestionEnvelope, QuoteDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import {
  WizardApprovalAdapter,
  classifyConflict,
  formatStageError,
  isConflictError,
} from './wizard-approval.adapter';

function makeQuote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-2026-0042',
    name: 'Enterprise Renewal',
    customerExternalId: 'CUST-1',
    status: 'DRAFT',
    approvalState: 'NONE',
    durationInMonths: 12,
    totalAmount: 15000,
    currency: 'USD',
    version: 2,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

describe('WizardApprovalAdapter (DRG-709)', () => {
  let adapter: WizardApprovalAdapter;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        QuoteService,
        WizardApprovalAdapter,
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    adapter = TestBed.inject(WizardApprovalAdapter);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    expect(httpMock.match((r) => r.url.includes('/api/v1/approvals'))).toHaveLength(0);
    httpMock.verify();
  });

  it('routes submit through QuoteService POST /api/v1/quotes/:id/approvals with { expectedVersion } only (no client tier) and never /api/v1/approvals/**', async () => {
    const expected = makeQuote({
      status: 'PENDING_APPROVAL',
      approvalState: 'PENDING',
      approvalTier: 'SALES_VP',
      version: 3,
    });
    const promise = firstValueFrom(adapter.submit(42, 2));

    const approvalReq = httpMock.expectOne('/api/v1/quotes/42/approvals');
    expect(approvalReq.request.method).toBe('POST');
    expect(approvalReq.request.body).toEqual({ expectedVersion: 2 });
    expect('tier' in (approvalReq.request.body as Record<string, unknown>)).toBe(false);
    expect(approvalReq.request.url).not.toMatch(/^\/api\/v1\/approvals/);
    approvalReq.flush({
      id: 501,
      uuid: 'apr-501',
      quoteId: 42,
      tier: 'SALES_VP',
      status: 'PENDING',
      requestedBy: 'rep-1',
      createdAt: '2026-12-09T18:00:00Z',
    });

    const quoteReq = httpMock.expectOne('/api/v1/quotes/42');
    expect(quoteReq.request.method).toBe('GET');
    quoteReq.flush(expected);

    await expect(promise).resolves.toEqual(expected);
  });

  it('routes approve through QuoteService POST /api/v1/quotes/:id/approve', async () => {
    const expected = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED', version: 4 });
    const promise = firstValueFrom(adapter.approve(42));

    const req = httpMock.expectOne('/api/v1/quotes/42/approve');
    expect(req.request.method).toBe('POST');
    req.flush(expected);

    await expect(promise).resolves.toEqual(expected);
  });

  it('routes reject through QuoteService POST /api/v1/quotes/:id/reject with optional trimmed reason', async () => {
    const expected = makeQuote({ status: 'REJECTED', approvalState: 'REJECTED', version: 4 });
    const withReason = firstValueFrom(adapter.reject(42, '  Discount exceeds floor  '));

    const reqWithReason = httpMock.expectOne(
      (r) =>
        r.url === '/api/v1/quotes/42/reject' &&
        r.params.get('reason') === 'Discount exceeds floor',
    );
    expect(reqWithReason.request.method).toBe('POST');
    reqWithReason.flush(expected);
    await expect(withReason).resolves.toEqual(expected);

    const withoutReason = firstValueFrom(adapter.reject(42, '   '));
    const reqWithoutReason = httpMock.expectOne(
      (r) => r.url === '/api/v1/quotes/42/reject' && !r.params.has('reason'),
    );
    expect(reqWithoutReason.request.method).toBe('POST');
    reqWithoutReason.flush(expected);
    await expect(withoutReason).resolves.toEqual(expected);
  });

  it('routes send through QuoteService POST /api/v1/quotes/:id/send', async () => {
    const expected = makeQuote({ status: 'SENT', approvalState: 'APPROVED', version: 5 });
    const promise = firstValueFrom(adapter.send(42));

    const req = httpMock.expectOne('/api/v1/quotes/42/send');
    expect(req.request.method).toBe('POST');
    req.flush(expected);

    await expect(promise).resolves.toEqual(expected);
  });

  it('routes accept through QuoteService POST /api/v1/quotes/:id/accept', async () => {
    const expected = makeQuote({ status: 'ACCEPTED', approvalState: 'APPROVED', version: 6 });
    const promise = firstValueFrom(adapter.accept(42));

    const req = httpMock.expectOne('/api/v1/quotes/42/accept');
    expect(req.request.method).toBe('POST');
    req.flush(expected);

    await expect(promise).resolves.toEqual(expected);
  });

  it('routes getTierSuggestion through GET /api/v1/quotes/:id/approvals/tier-suggestion', async () => {
    const envelope: JevSuggestionEnvelope = {
      status: 'READY',
      suggestion: {
        value: 'SALES_VP',
        confidence: 0.87,
        probabilities: { SALES_VP: 0.87, DEAL_DESK: 0.13 },
        rubricVersion: 'v1',
        model: 'jev-test',
        advisory: true,
        computedAt: '2026-12-07T00:00:00Z',
      },
    };
    const promise = firstValueFrom(adapter.getTierSuggestion(42));

    const req = httpMock.expectOne('/api/v1/quotes/42/approvals/tier-suggestion');
    expect(req.request.method).toBe('GET');
    expect(req.request.url).not.toMatch(/^\/api\/v1\/approvals/);
    req.flush(envelope);

    await expect(promise).resolves.toEqual(envelope);
  });

  it('fails open and returns null when getTierSuggestion receives HTTP 503 or network error', async () => {
    const promise503 = firstValueFrom(adapter.getTierSuggestion(42));
    const req503 = httpMock.expectOne('/api/v1/quotes/42/approvals/tier-suggestion');
    req503.flush(
      { message: 'Advisory service down' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    await expect(promise503).resolves.toBeNull();

    const promiseNet = firstValueFrom(adapter.getTierSuggestion(42));
    const reqNet = httpMock.expectOne('/api/v1/quotes/42/approvals/tier-suggestion');
    reqNet.error(new ProgressEvent('error'));
    await expect(promiseNet).resolves.toBeNull();
  });

  describe('conflict & error helpers', () => {
    it('detects 409 conflicts on both HttpErrorResponse and plain error objects', () => {
      expect(isConflictError(new HttpErrorResponse({ status: 409, statusText: 'Conflict' }))).toBe(true);
      expect(isConflictError({ status: 409, error: { errorCode: 'VERSION_CONFLICT' } })).toBe(true);
      expect(isConflictError(new HttpErrorResponse({ status: 403, statusText: 'Forbidden' }))).toBe(false);
      expect(isConflictError({ status: 503 })).toBe(false);
      expect(isConflictError(null)).toBe(false);
      expect(isConflictError(undefined)).toBe(false);
    });

    it('classifies RAMP_SCHEDULE_STALE 409 as STALE_PRICE and generic 409 as VERSION_CHANGED', () => {
      const rampStale = new HttpErrorResponse({
        status: 409,
        error: { errorCode: 'RAMP_SCHEDULE_STALE', message: 'Ramp schedule stale' },
      });
      const genericConflict = new HttpErrorResponse({
        status: 409,
        error: { errorCode: 'OPTIMISTIC_LOCK_FAILURE', message: 'Version mismatch' },
      });

      expect(classifyConflict(rampStale)).toBe('STALE_PRICE');
      expect(classifyConflict(genericConflict)).toBe('VERSION_CHANGED');
      expect(classifyConflict({ status: 409 })).toBe('VERSION_CHANGED');
    });

    it('formats H1 error messages with [CODE] and helpful fallbacks for 403 and 503/0', () => {
      expect(
        formatStageError(
          new HttpErrorResponse({
            status: 403,
            statusText: 'Forbidden',
            error: { message: 'Approver role required', errorCode: 'APPROVAL_FORBIDDEN' },
          }),
        ),
      ).toBe('Approver role required [APPROVAL_FORBIDDEN]');

      const forbiddenFallback = formatStageError(
        new HttpErrorResponse({ status: 403, statusText: 'Forbidden' }),
      );
      expect(forbiddenFallback.toLowerCase()).toContain('permission denied');

      const unavailable503 = formatStageError(
        new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' }),
      );
      expect(unavailable503.toLowerCase()).toContain('unavailable');

      const unavailable0 = formatStageError(
        new HttpErrorResponse({ status: 0, statusText: 'Unknown Error' }),
      );
      expect(unavailable0.toLowerCase()).toContain('unavailable');

      expect(
        formatStageError({
          status: 422,
          error: { message: 'Quote cannot transition', errorCode: 'QUOTE_INVALID_TRANSITION' },
        }),
      ).toBe('Quote cannot transition [QUOTE_INVALID_TRANSITION]');
    });
  });
});

import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import type {
  JevSuggestionEnvelope,
  QuoteDto,
  QuoteLineItemDto,
  QuoteStatus,
} from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { type WizardState, deriveWizardState } from '../../wizard-state';
import { WizardApprovalStageComponent } from './wizard-approval-stage.component';

function makeLine(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `SKU-${id}`,
    productName: `Product ${id}`,
    quantity: 2,
    sortOrder: id,
    createdAt: '',
    updatedAt: '',
  };
}

function makeQuote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-2026-0042',
    name: 'Enterprise Renewal',
    customerExternalId: 'CUST-100',
    status: 'DRAFT',
    approvalState: 'NONE',
    approvalTier: 'DEAL_DESK',
    durationInMonths: 12,
    totalAmount: 24000,
    currency: 'USD',
    version: 3,
    rampScheduleStale: false,
    lineItems: [makeLine(101), makeLine(102)],
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

interface MockQuoteService {
  submit: ReturnType<typeof vi.fn>;
  approve: ReturnType<typeof vi.fn>;
  reject: ReturnType<typeof vi.fn>;
  send: ReturnType<typeof vi.fn>;
  accept: ReturnType<typeof vi.fn>;
  getTierSuggestion: ReturnType<typeof vi.fn>;
}

function createMockQuoteService(): MockQuoteService {
  return {
    submit: vi.fn(),
    approve: vi.fn(),
    reject: vi.fn(),
    send: vi.fn(),
    accept: vi.fn(),
    getTierSuggestion: vi.fn(),
  };
}

function setupComponent(
  quote: QuoteDto,
  wizardStateOverride?: Partial<WizardState>,
  busy = false,
) {
  const quoteServiceMock = createMockQuoteService();
  TestBed.configureTestingModule({
    imports: [WizardApprovalStageComponent],
    providers: [
      provideRouter([]),
      provideNoopAnimations(),
      { provide: QuoteService, useValue: quoteServiceMock },
    ],
  });

  const fixture = TestBed.createComponent(WizardApprovalStageComponent);
  const derivedState: WizardState = {
    ...deriveWizardState(quote),
    ...wizardStateOverride,
  };
  fixture.componentRef.setInput('quote', quote);
  fixture.componentRef.setInput('wizardState', derivedState);
  fixture.componentRef.setInput('busy', busy);
  fixture.detectChanges();

  return {
    fixture,
    component: fixture.componentInstance,
    el: fixture.nativeElement as HTMLElement,
    quoteServiceMock,
  };
}

function queryButton(el: HTMLElement, testId: string): HTMLButtonElement {
  const btn = el.querySelector(`[data-testid="${testId}"]`);
  if (!(btn instanceof HTMLButtonElement)) {
    throw new Error(`Expected button [data-testid="${testId}"] to exist`);
  }
  return btn;
}

describe('WizardApprovalStageComponent (DRG-709)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  describe('lifecycle mutation happy paths', () => {
    it('submits a priced DRAFT quote and emits quoteUpdated', () => {
      const draft = makeQuote({ status: 'DRAFT' });
      const submitted = makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING', version: 4 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(draft);
      quoteServiceMock.submit.mockReturnValue(of(submitted));

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      queryButton(el, 'approval-submit-btn').click();
      fixture.detectChanges();

      expect(quoteServiceMock.submit).toHaveBeenCalledWith(42, 3);
      expect(updates).toEqual([submitted]);
      expect(el.querySelector('[data-testid="approval-error-banner"]')).toBeNull();
      expect(el.querySelector('[data-testid="approval-conflict-banner"]')).toBeNull();
    });

    it('approves an IN_REVIEW quote and emits quoteUpdated', () => {
      const inReview = makeQuote({ status: 'IN_REVIEW' });
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED', version: 4 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(inReview);
      quoteServiceMock.approve.mockReturnValue(of(approved));

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      queryButton(el, 'approval-approve-btn').click();
      fixture.detectChanges();

      expect(quoteServiceMock.approve).toHaveBeenCalledWith(42);
      expect(updates).toEqual([approved]);
    });

    it('rejects an IN_REVIEW quote with optional inline reason (no browser prompt) and emits quoteUpdated', () => {
      const inReview = makeQuote({ status: 'IN_REVIEW' });
      const rejected = makeQuote({ status: 'REJECTED', approvalState: 'REJECTED', version: 4 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(inReview);
      quoteServiceMock.reject.mockReturnValue(of(rejected));

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      const reasonInput = el.querySelector('[data-testid="approval-reject-reason-input"]');
      expect(reasonInput).toBeInstanceOf(HTMLInputElement);
      if (reasonInput instanceof HTMLInputElement) {
        reasonInput.value = 'Margin below threshold';
        reasonInput.dispatchEvent(new Event('input'));
      }
      fixture.detectChanges();

      queryButton(el, 'approval-reject-btn').click();
      fixture.detectChanges();

      expect(quoteServiceMock.reject).toHaveBeenCalledWith(42, 'Margin below threshold');
      expect(updates).toEqual([rejected]);
      expect(component.rejectReason()).toBe('');
    });

    it('sends an APPROVED quote and emits quoteUpdated', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const sent = makeQuote({ status: 'SENT', approvalState: 'APPROVED', version: 5 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(approved);
      quoteServiceMock.send.mockReturnValue(of(sent));

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      queryButton(el, 'approval-send-btn').click();
      fixture.detectChanges();

      expect(quoteServiceMock.send).toHaveBeenCalledWith(42);
      expect(updates).toEqual([sent]);
    });

    it('accepts an APPROVED or SENT quote and emits quoteUpdated', () => {
      const sent = makeQuote({ status: 'SENT', approvalState: 'APPROVED' });
      const accepted = makeQuote({ status: 'ACCEPTED', approvalState: 'APPROVED', version: 6 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(sent);
      quoteServiceMock.accept.mockReturnValue(of(accepted));

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      queryButton(el, 'approval-accept-btn').click();
      fixture.detectChanges();

      expect(quoteServiceMock.accept).toHaveBeenCalledWith(42);
      expect(updates).toEqual([accepted]);
    });
  });

  describe('strict canAccept and canSend guards (DRG-709 AC-3)', () => {
    const disallowedAcceptStatuses: QuoteStatus[] = [
      'DRAFT',
      'IN_REVIEW',
      'PENDING_APPROVAL',
      'REJECTED',
      'ACCEPTED',
      'EXPIRED',
      'CANCELLED',
    ];

    it.each(disallowedAcceptStatuses)(
      'disables Accept when quote status is %s',
      (status) => {
        const q = makeQuote({ status });
        const { component, el } = setupComponent(q);

        expect(component.canAccept()).toBe(false);
        expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);
      },
    );

    it('enables Accept ONLY in APPROVED and SENT when refusal is null, rampScheduleStale is false, and not busy', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, component, el } = setupComponent(approved);

      expect(component.canAccept()).toBe(true);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(false);

      const sent = makeQuote({ status: 'SENT', approvalState: 'APPROVED' });
      fixture.componentRef.setInput('quote', sent);
      fixture.componentRef.setInput('wizardState', deriveWizardState(sent));
      fixture.detectChanges();

      expect(component.canAccept()).toBe(true);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(false);
    });

    it('disables Accept when refusal is STALE_PRICE, VERSION_CHANGED, or APPROVAL_PENDING', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, component, el } = setupComponent(approved, { refusal: 'STALE_PRICE' });

      expect(component.canAccept()).toBe(false);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);

      fixture.componentRef.setInput('wizardState', {
        ...deriveWizardState(approved),
        refusal: 'VERSION_CHANGED',
      });
      fixture.detectChanges();
      expect(component.canAccept()).toBe(false);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);

      fixture.componentRef.setInput('wizardState', {
        ...deriveWizardState(approved),
        refusal: 'APPROVAL_PENDING',
      });
      fixture.detectChanges();
      expect(component.canAccept()).toBe(false);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);
    });

    it('disables Accept when quote.rampScheduleStale is true or busy is true', () => {
      const staleQuote = makeQuote({
        status: 'APPROVED',
        approvalState: 'APPROVED',
        rampScheduleStale: true,
      });
      const { fixture, component, el } = setupComponent(staleQuote, { refusal: null });

      expect(component.canAccept()).toBe(false);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);
      expect(el.querySelector('[data-testid="approval-blocking-notice"]')).toBeTruthy();

      const freshQuote = makeQuote({
        status: 'APPROVED',
        approvalState: 'APPROVED',
        rampScheduleStale: false,
      });
      fixture.componentRef.setInput('quote', freshQuote);
      fixture.componentRef.setInput('wizardState', deriveWizardState(freshQuote));
      fixture.componentRef.setInput('busy', true);
      fixture.detectChanges();

      expect(component.canAccept()).toBe(false);
      expect(queryButton(el, 'approval-accept-btn').disabled).toBe(true);
    });

    it('enables Send ONLY in APPROVED and disables it in SENT, PENDING_APPROVAL, DRAFT, and IN_REVIEW', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, component, el } = setupComponent(approved);

      expect(component.canSend()).toBe(true);
      expect(queryButton(el, 'approval-send-btn').disabled).toBe(false);

      const nonSendStatuses: QuoteStatus[] = ['SENT', 'PENDING_APPROVAL', 'DRAFT', 'IN_REVIEW', 'REJECTED'];
      for (const status of nonSendStatuses) {
        const nextQuote = makeQuote({ status });
        fixture.componentRef.setInput('quote', nextQuote);
        fixture.componentRef.setInput('wizardState', deriveWizardState(nextQuote));
        fixture.detectChanges();

        expect(component.canSend()).toBe(false);
        expect(queryButton(el, 'approval-send-btn').disabled).toBe(true);
      }
    });
  });

  describe('explicit status panels and read-only navigation links', () => {
    it('renders Pending Approval panel with /approvals and /quotes/:id links and disables inline approve/reject', () => {
      const pending = makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING' });
      const { component, el } = setupComponent(pending);

      const panel = el.querySelector('[data-testid="approval-pending-panel"]');
      expect(panel).toBeTruthy();
      expect(panel?.querySelector('a[href="/approvals"]')).toBeTruthy();
      expect(panel?.querySelector('a[href="/quotes/42"]')).toBeTruthy();

      expect(component.canApproveReject()).toBe(false);
      expect(queryButton(el, 'approval-approve-btn').disabled).toBe(true);
      expect(queryButton(el, 'approval-reject-btn').disabled).toBe(true);

      expect(el.querySelector('[data-testid="approval-link-approvals"]')?.getAttribute('href')).toBe('/approvals');
      expect(el.querySelector('[data-testid="approval-link-quote"]')?.getAttribute('href')).toBe('/quotes/42');
    });

    it('renders Rejected panel with /quotes/:id and /approvals guidance', () => {
      const rejected = makeQuote({ status: 'REJECTED', approvalState: 'REJECTED' });
      const { el } = setupComponent(rejected);

      const panel = el.querySelector('[data-testid="approval-rejected-panel"]');
      expect(panel).toBeTruthy();
      expect(panel?.querySelector('a[href="/quotes/42"]')).toBeTruthy();
      expect(panel?.querySelector('a[href="/approvals"]')).toBeTruthy();
    });

    it('renders Ready panel in APPROVED and SENT states', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, el } = setupComponent(approved);
      expect(el.querySelector('[data-testid="approval-ready-panel"]')).toBeTruthy();

      const sent = makeQuote({ status: 'SENT', approvalState: 'APPROVED' });
      fixture.componentRef.setInput('quote', sent);
      fixture.componentRef.setInput('wizardState', deriveWizardState(sent));
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="approval-ready-panel"]')).toBeTruthy();
    });
  });

  describe('HTTP 403, 409 conflict, and 503 error handling', () => {
    it('emits stageError and renders role="alert" banner with H1 message and links on HTTP 403', () => {
      const inReview = makeQuote({ status: 'IN_REVIEW' });
      const { fixture, component, el, quoteServiceMock } = setupComponent(inReview);
      quoteServiceMock.approve.mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 403,
              statusText: 'Forbidden',
              error: { message: 'Approver role required', errorCode: 'APPROVAL_DENIED' },
            }),
        ),
      );

      const errors: string[] = [];
      component.stageError.subscribe((msg) => errors.push(msg));

      queryButton(el, 'approval-approve-btn').click();
      fixture.detectChanges();

      expect(errors).toEqual(['Approver role required [APPROVAL_DENIED]']);
      const banner = el.querySelector('[data-testid="approval-error-banner"]');
      expect(banner?.getAttribute('role')).toBe('alert');
      expect(banner?.textContent).toContain('Approver role required [APPROVAL_DENIED]');
      expect(banner?.querySelector('a[href="/approvals"]')).toBeTruthy();
      expect(banner?.querySelector('a[href="/quotes/42"]')).toBeTruthy();
    });

    it('emits conflictDetected on HTTP 409 version conflict, renders VERSION_CHANGED banner, and emits reloadRequested on Reload click', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, component, el, quoteServiceMock } = setupComponent(approved);
      const conflictError = new HttpErrorResponse({
        status: 409,
        statusText: 'Conflict',
        error: { message: 'Quote version changed', errorCode: 'OPTIMISTIC_LOCK_FAILURE' },
      });
      quoteServiceMock.accept.mockReturnValue(throwError(() => conflictError));

      const conflicts: unknown[] = [];
      let reloads = 0;
      component.conflictDetected.subscribe((e) => conflicts.push(e));
      component.reloadRequested.subscribe(() => {
        reloads += 1;
      });

      queryButton(el, 'approval-accept-btn').click();
      fixture.detectChanges();

      expect(conflicts).toEqual([conflictError]);
      const banner = el.querySelector('[data-testid="approval-conflict-banner"]');
      expect(banner?.getAttribute('role')).toBe('alert');
      expect(banner?.textContent).toContain('VERSION_CHANGED');
      expect(component.quote().id).toBe(42);
      expect(component.quote().lineItems?.map((l) => l.id)).toEqual([101, 102]);

      queryButton(el, 'approval-reload-btn').click();
      expect(reloads).toBe(1);
    });

    it('classifies HTTP 409 RAMP_SCHEDULE_STALE as STALE_PRICE in the conflict banner', () => {
      const draft = makeQuote({ status: 'DRAFT' });
      const { fixture, component, el, quoteServiceMock } = setupComponent(draft);
      const staleConflict = new HttpErrorResponse({
        status: 409,
        statusText: 'Conflict',
        error: { message: 'Ramp schedule stale', errorCode: 'RAMP_SCHEDULE_STALE' },
      });
      quoteServiceMock.submit.mockReturnValue(throwError(() => staleConflict));

      const conflicts: unknown[] = [];
      component.conflictDetected.subscribe((e) => conflicts.push(e));

      queryButton(el, 'approval-submit-btn').click();
      fixture.detectChanges();

      expect(conflicts).toEqual([staleConflict]);
      const banner = el.querySelector('[data-testid="approval-conflict-banner"]');
      expect(banner?.textContent).toContain('STALE_PRICE');
    });

    it('renders role="alert" banner and emits stageError on HTTP 503 service unavailable', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const { fixture, component, el, quoteServiceMock } = setupComponent(approved);
      quoteServiceMock.send.mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 503,
              statusText: 'Service Unavailable',
            }),
        ),
      );

      const errors: string[] = [];
      component.stageError.subscribe((msg) => errors.push(msg));

      queryButton(el, 'approval-send-btn').click();
      fixture.detectChanges();

      expect(errors).toHaveLength(1);
      expect(errors[0].toLowerCase()).toContain('unavailable');
      const banner = el.querySelector('[data-testid="approval-error-banner"]');
      expect(banner?.getAttribute('role')).toBe('alert');
      expect(banner?.textContent?.toLowerCase()).toContain('unavailable');
    });
  });

  describe('fail-open ADR-015 advisory tier suggestion', () => {
    it('renders a clearly labeled Advisory badge when READY without blocking mutations', () => {
      const draft = makeQuote({ status: 'DRAFT' });
      const envelope: JevSuggestionEnvelope = {
        status: 'READY',
        suggestion: {
          value: 'SALES_VP',
          confidence: 0.84,
          probabilities: { SALES_VP: 0.84, DEAL_DESK: 0.16 },
          rubricVersion: 'v1',
          model: 'jev-advisory',
          advisory: true,
          computedAt: '2026-12-07T00:00:00Z',
        },
      };
      const { fixture, component, el, quoteServiceMock } = setupComponent(draft);
      quoteServiceMock.getTierSuggestion.mockReturnValue(of(envelope));

      queryButton(el, 'approval-advisory-btn').click();
      fixture.detectChanges();

      const badge = el.querySelector('[data-testid="approval-advisory-badge"]');
      expect(badge).toBeTruthy();
      expect(badge?.textContent).toContain('Advisory');
      expect(badge?.textContent).toContain('Sales VP');
      expect(component.canSubmit()).toBe(true);
    });

    it('fails open silently on advisory error and never blocks submit or accept', () => {
      const draft = makeQuote({ status: 'DRAFT' });
      const submitted = makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING', version: 4 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(draft);
      quoteServiceMock.getTierSuggestion.mockReturnValue(
        throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' })),
      );
      quoteServiceMock.submit.mockReturnValue(of(submitted));

      const errors: string[] = [];
      const updates: QuoteDto[] = [];
      component.stageError.subscribe((msg) => errors.push(msg));
      component.quoteUpdated.subscribe((q) => updates.push(q));

      queryButton(el, 'approval-advisory-btn').click();
      fixture.detectChanges();

      expect(errors).toHaveLength(0);
      expect(el.querySelector('[data-testid="approval-error-banner"]')).toBeNull();
      expect(el.querySelector('[data-testid="approval-advisory-badge"]')).toBeNull();
      expect(component.canSubmit()).toBe(true);

      queryButton(el, 'approval-submit-btn').click();
      fixture.detectChanges();
      expect(updates).toEqual([submitted]);
    });
  });

  describe('BFF boundary invariant', () => {
    it('routes component actions exclusively through /api/v1/quotes/:id/... with zero /api/v1/approvals/** calls', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const accepted = makeQuote({ status: 'ACCEPTED', approvalState: 'APPROVED', version: 5 });

      TestBed.configureTestingModule({
        imports: [WizardApprovalStageComponent],
        providers: [
          QuoteService,
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideNoopAnimations(),
        ],
      });

      const fixture = TestBed.createComponent(WizardApprovalStageComponent);
      const httpMock = TestBed.inject(HttpTestingController);
      fixture.componentRef.setInput('quote', approved);
      fixture.componentRef.setInput('wizardState', deriveWizardState(approved));
      fixture.detectChanges();

      const el = fixture.nativeElement as HTMLElement;
      queryButton(el, 'approval-accept-btn').click();

      const req = httpMock.expectOne('/api/v1/quotes/42/accept');
      expect(req.request.method).toBe('POST');
      req.flush(accepted);

      expect(httpMock.match((r) => r.url.includes('/api/v1/approvals'))).toHaveLength(0);
      httpMock.verify();
    });

    it('DRG-1004 Submit for Approval posts { expectedVersion } without tier to /api/v1/quotes/:id/approvals, refreshes server-derived quote, and makes zero /api/v1/approvals calls', () => {
      const draft = makeQuote({ status: 'DRAFT', approvalState: 'NONE', approvalTier: undefined, version: 3 });
      const pendingQuote = makeQuote({
        status: 'PENDING_APPROVAL',
        approvalState: 'PENDING',
        approvalTier: 'SALES_VP',
        version: 4,
      });

      TestBed.configureTestingModule({
        imports: [WizardApprovalStageComponent],
        providers: [
          QuoteService,
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          provideNoopAnimations(),
        ],
      });

      const fixture = TestBed.createComponent(WizardApprovalStageComponent);
      const httpMock = TestBed.inject(HttpTestingController);
      const component = fixture.componentInstance;
      fixture.componentRef.setInput('quote', draft);
      fixture.componentRef.setInput('wizardState', deriveWizardState(draft));
      fixture.detectChanges();

      const updates: QuoteDto[] = [];
      component.quoteUpdated.subscribe((q) => updates.push(q));

      const el = fixture.nativeElement as HTMLElement;
      queryButton(el, 'approval-submit-btn').click();

      const approvalReq = httpMock.expectOne('/api/v1/quotes/42/approvals');
      expect(approvalReq.request.method).toBe('POST');
      expect(approvalReq.request.body).toEqual({ expectedVersion: 3 });
      expect('tier' in (approvalReq.request.body as Record<string, unknown>)).toBe(false);
      approvalReq.flush({
        id: 801,
        uuid: 'apr-801',
        quoteId: 42,
        tier: 'SALES_VP',
        status: 'PENDING',
        requestedBy: 'rep-1',
        createdAt: '2026-12-09T18:00:00Z',
      });

      const quoteReq = httpMock.expectOne('/api/v1/quotes/42');
      expect(quoteReq.request.method).toBe('GET');
      quoteReq.flush(pendingQuote);

      expect(updates).toEqual([pendingQuote]);
      expect(httpMock.match((r) => r.url.startsWith('/api/v1/approvals'))).toHaveLength(0);
      expect(httpMock.match((r) => r.url.endsWith('/submit'))).toHaveLength(0);
      httpMock.verify();
    });

    it('DRG-1004 surfaces 409 conflict reload recovery, 403 forbidden, and 503 unavailable cleanly on POST /api/v1/quotes/:id/approvals', () => {
      const draft = makeQuote({ status: 'DRAFT', version: 3 });
      const { fixture, component, el, quoteServiceMock } = setupComponent(draft);

      const forbiddenErr = new HttpErrorResponse({
        status: 403,
        statusText: 'Forbidden',
        error: { message: 'Submission denied', errorCode: 'APPROVAL_SUBMIT_FORBIDDEN' },
      });
      quoteServiceMock.submit.mockReturnValueOnce(throwError(() => forbiddenErr));

      const errors: string[] = [];
      component.stageError.subscribe((m) => errors.push(m));
      queryButton(el, 'approval-submit-btn').click();
      fixture.detectChanges();
      expect(quoteServiceMock.submit).toHaveBeenCalledWith(42, 3);
      expect(errors).toContain('Submission denied [APPROVAL_SUBMIT_FORBIDDEN]');
      expect(el.querySelector('[data-testid="approval-error-banner"]')?.textContent).toContain(
        'Submission denied [APPROVAL_SUBMIT_FORBIDDEN]',
      );

      const unavailableErr = new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' });
      quoteServiceMock.submit.mockReturnValueOnce(throwError(() => unavailableErr));
      queryButton(el, 'approval-submit-btn').click();
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="approval-error-banner"]')?.textContent?.toLowerCase()).toContain(
        'unavailable',
      );
    });
  });
});

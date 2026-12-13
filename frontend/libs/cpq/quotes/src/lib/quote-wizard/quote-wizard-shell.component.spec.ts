import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteWizardShellComponent } from './quote-wizard-shell.component';
import { QUOTES_ROUTES } from '../quotes.routes';
import { parseEntryContext, parseQuoteIdParam } from './wizard-entry-context';
import { WizardConfigureStageComponent } from './stages/configure/wizard-configure-stage.component';
import { WizardPricingStageComponent } from './stages/pricing/wizard-pricing-stage.component';
import { WizardApprovalStageComponent } from './stages/approval/wizard-approval-stage.component';
import { WizardHandoffStageComponent } from './stages/handoff/wizard-handoff-stage.component';

function line(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `P-${id}`,
    quantity: 1,
    sortOrder: id,
    createdAt: '',
    updatedAt: '',
  };
}

function makeQuote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    name: 'Enterprise Renewal Q-42',
    customerExternalId: 'C-1',
    status: 'DRAFT',
    approvalState: 'NONE',
    durationInMonths: 12,
    createdAt: '',
    updatedAt: '',
    version: 3,
    lineItems: [line(1), line(2)],
    totalAmount: 12000,
    currency: 'USD',
    ...partial,
  };
}

/** Flushes background read requests triggered by mounted child stage components (catalog, bundles, price books, documents). */
function flushStageBackgroundReads(http: HttpTestingController): void {
  for (const req of http.match((r) => r.method === 'GET' && r.url.startsWith('/api/v1/products'))) {
    req.flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 });
  }
  for (const req of http.match((r) => r.method === 'GET' && r.url.startsWith('/api/v1/product-bundles'))) {
    req.flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 });
  }
  for (const req of http.match((r) => r.method === 'GET' && r.url.startsWith('/api/v1/price-books'))) {
    req.flush({ content: [], totalElements: 0, totalPages: 0, number: 0, size: 10 });
  }
  for (const req of http.match((r) => r.method === 'GET' && /\/api\/v1\/quotes\/\d+\/documents$/.test(r.url))) {
    req.flush([]);
  }
}

function setupShell(
  params: Record<string, string> = {},
  queryParams: Record<string, string> = {},
) {
  const paramMap$ = new BehaviorSubject(convertToParamMap(params));
  const queryParamMap$ = new BehaviorSubject(convertToParamMap(queryParams));

  TestBed.configureTestingModule({
    imports: [QuoteWizardShellComponent],
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      provideRouter([]),
      provideNoopAnimations(),
      {
        provide: ActivatedRoute,
        useValue: {
          paramMap: paramMap$.asObservable(),
          queryParamMap: queryParamMap$.asObservable(),
        },
      },
    ],
  });

  const fixture = TestBed.createComponent(QuoteWizardShellComponent);
  const http = TestBed.inject(HttpTestingController);
  const router = TestBed.inject(Router);
  fixture.detectChanges();

  return { fixture, component: fixture.componentInstance, http, router, paramMap$, queryParamMap$ };
}

describe('QuoteWizardShellComponent (DRG-706 / DRG-685)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  describe('route registration & pure context parsing', () => {
    it('registers wizard and :id/wizard before :id in QUOTES_ROUTES', () => {
      const paths = QUOTES_ROUTES.map((r) => r.path);
      expect(paths.indexOf('wizard')).toBeGreaterThan(-1);
      expect(paths.indexOf(':id/wizard')).toBeGreaterThan(-1);
      expect(paths.indexOf('wizard')).toBeLessThan(paths.indexOf(':id'));
      expect(paths.indexOf(':id/wizard')).toBeLessThan(paths.indexOf(':id'));
    });

    it('parseQuoteIdParam rejects missing, zero, negative, and non-numeric ids', () => {
      expect(parseQuoteIdParam('42')).toBe(42);
      expect(parseQuoteIdParam('0')).toBeNull();
      expect(parseQuoteIdParam('-5')).toBeNull();
      expect(parseQuoteIdParam('abc')).toBeNull();
      expect(parseQuoteIdParam('42abc')).toBeNull();
      expect(parseQuoteIdParam('')).toBeNull();
      expect(parseQuoteIdParam(null)).toBeNull();
    });

    it('parseEntryContext validates lead, opportunity, quote, empty, and malformed params', () => {
      expect(parseEntryContext({})).toMatchObject({ valid: false, hasParams: false, source: null });
      expect(parseEntryContext({ source: 'lead', leadId: '7', organizationId: '9', customerName: 'Northwind' }))
        .toMatchObject({ valid: true, source: 'lead', leadId: 7, organizationId: 9, customerName: 'Northwind' });
      expect(parseEntryContext({ source: 'opportunity', dealId: '4', dealUuid: 'u-4', customerName: 'Acme' }))
        .toMatchObject({ valid: true, source: 'opportunity', dealId: 4, dealUuid: 'u-4', customerName: 'Acme' });
      expect(parseEntryContext({ source: 'quote' })).toMatchObject({ valid: true, source: 'quote' });
      expect(parseEntryContext({ source: 'lead' })).toMatchObject({ valid: false, hasParams: true });
      expect(parseEntryContext({ source: 'opportunity', dealId: '-3' })).toMatchObject({ valid: false, hasParams: true });
      expect(parseEntryContext({ source: 'unknown' })).toMatchObject({ valid: false, hasParams: true });
    });
  });

  function progress(el: HTMLElement) {
    return el.querySelector('app-wizard-progress [role="progressbar"]');
  }

  describe('server-authoritative resume & reload', () => {
    it('shows loading state while GET /api/v1/quotes/:id is pending, then derives stage and aria-current="step"', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;

      expect(el.querySelector('[data-testid="wizard-loading"]')).toBeTruthy();
      expect(progress(el)).toBeNull();

      const req = http.expectOne('/api/v1/quotes/42');
      expect(req.request.method).toBe('GET');
      req.flush(makeQuote());
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(el.querySelector('[data-testid="wizard-loading"]')).toBeNull();
      expect(component.wizard.stage()).toBe('S4');
      expect(component.canAdvance()).toBe(true);
      expect(el.querySelector('[data-testid="wizard-stage-title"]')?.textContent).toContain('Current Stage: Review');
      expect(el.querySelector('[data-testid="wizard-step-S3"] mat-icon')?.textContent?.trim()).toBe('check_circle');
      expect(el.querySelector('[data-testid="wizard-step-S4"]')?.getAttribute('aria-current')).toBe('step');
      expect(el.querySelector('[data-testid="wizard-step-S1"]')?.getAttribute('aria-current')).toBeNull();
      expect(el.querySelector('[data-testid="wizard-step-S6"]')?.getAttribute('aria-disabled')).toBe('true');

      http.verify();
    });

    it('re-derives from server on reload without consulting browser storage', () => {
      localStorage.setItem('quoteWizardStage', 'S2');
      sessionStorage.setItem('quoteWizardStage', 'S2');
      const getItemSpy = vi.spyOn(Storage.prototype, 'getItem');

      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(
        makeQuote({ status: 'APPROVED', approvalState: 'APPROVED', version: 7 }),
      );
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(component.wizard.stage()).toBe('S6');
      expect(component.canAdvance()).toBe(true);
      expect(getItemSpy).not.toHaveBeenCalled();
      expect(progress(fixture.nativeElement)?.getAttribute('aria-valuenow')).toBe('83');

      http.verify();
    });

    it.each(['REJECTED', 'CANCELLED', 'EXPIRED'] as const)('shows %s without claiming all stages completed', (status) => {
      const { fixture, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ status }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      const el = fixture.nativeElement as HTMLElement;
      expect(el.querySelector('app-wizard-progress')?.textContent?.toLowerCase()).toContain(status.toLowerCase());
      expect(progress(el)).toBeNull();
      expect(el.querySelector('.wizard-step-btn.is-complete')).toBeNull();
      http.verify();
    });

    it('renders terminal banner and mounts handoff stage for closed quotes with canAdvance=false', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ status: 'ACCEPTED', version: 8 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('TERMINAL');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-terminal-banner"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-terminal-banner"]')?.textContent).toContain('Opportunities');
      expect(el.querySelector('[data-testid="wizard-handoff-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('100');

      http.verify();
    });
  });

  describe('fail-closed invalid/missing context (cannot silently advance)', () => {
    it.each(['0', '-5', 'not-a-number'])('refuses malformed route id "%s" with INVALID_CONTEXT and zero HTTP calls', (badId) => {
      const { fixture, component, http, router } = setupShell({ id: badId });
      const navSpy = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const el = fixture.nativeElement as HTMLElement;

      http.expectNone(`/api/v1/quotes/${badId}`);
      expect(component.effectiveRefusal()).toBe('INVALID_CONTEXT');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-error"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-step-S2"]')?.getAttribute('aria-disabled')).toBe('true');

      (el.querySelector('[data-testid="wizard-step-S2"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(component.wizard.stage()).toBe('S1');
      expect(el.querySelector('[data-testid="wizard-nav-notice"]')?.textContent).toContain('Cannot advance to Configure');

      component.onAdvance();
      expect(navSpy).not.toHaveBeenCalled();

      http.verify();
    });

    it('refuses incomplete query params on /quotes/wizard without advancing', () => {
      const { fixture, component, http } = setupShell({}, { source: 'lead' });
      const el = fixture.nativeElement as HTMLElement;

      expect(component.effectiveRefusal()).toBe('INVALID_CONTEXT');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-error"]')?.textContent).toContain('valid numeric leadId');
      http.verify();
    });

    it('starts with a neutral hint, then guides draft entry and resets without a write', () => {
      const { fixture, component, http } = setupShell({}, {});
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('S1');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-empty-context"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-s1-create-form"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-link-opportunities"]')?.textContent?.trim()).toBe('Browse Opportunities');
      expect(el.textContent).toContain('CPQ Wizard');
      expect(el.querySelector('[role="alert"]')).toBeNull();
      expect(el.querySelector('[data-testid="wizard-start-hint"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('0');
      const create = (el.querySelector('[data-testid="wizard-s1-create-btn"]') as HTMLButtonElement);
      const name = (el.querySelector('[data-testid="wizard-s1-name-input"]') as HTMLInputElement);
      expect(create.disabled).toBe(true);
      name.value = 'Renewal';
      name.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-guidance"]')?.textContent).toContain('customer external ID');
      component.s1CustomerExternalId.set('ACME');
      component.s1Currency.set('EU');
      fixture.detectChanges();
      expect(create.disabled).toBe(true);
      component.s1Currency.set('EUR');
      const duration = el.querySelector('[data-testid="wizard-s1-duration-input"]') as HTMLInputElement;
      duration.value = '1.5';
      duration.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(create.disabled).toBe(true);
      expect(el.querySelector('[data-testid="wizard-guidance"]')?.textContent).toContain('whole number');
      duration.value = '24';
      duration.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(create.disabled).toBe(false);
      expect(el.querySelector('[data-testid="wizard-guidance"]')).toBeNull();
      (el.querySelector('[data-testid="wizard-reset"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(name.value).toBe('');
      expect(component.s1Currency()).toBe('USD');
      expect(duration.value).toBe('12');
      expect(component.s1CustomerExternalId()).toBe('');
      expect(create.disabled).toBe(true);
      expect(el.querySelector('[data-testid="wizard-start-hint"]')).toBeTruthy();
      http.verify();
    });

    it('clears the opportunity link as well as its prefilled fields on reset', () => {
      const { fixture, router, component, http } = setupShell({}, {
        source: 'opportunity', dealId: '3', dealUuid: 'opp-3', customerName: 'Acme',
      });
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      fixture.nativeElement.querySelector('[data-testid="wizard-reset"]').click();
      fixture.detectChanges();
      expect(navigate).toHaveBeenCalledWith(['/cpq-wizard']);
      expect(component.entryContext().hasParams).toBe(false);
      expect(component.canCreateDraft()).toBe(false);
      http.verify();
    });

    it('shows validated opportunity context using Opportunities copy (never Deal)', () => {
      const { fixture, component, http } = setupShell(
        {},
        { source: 'opportunity', dealId: '4', dealUuid: 'u-4', organizationId: '9', customerName: 'Acme Corp' },
      );
      const el = fixture.nativeElement as HTMLElement;

      expect(component.entryContext().valid).toBe(true);
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-entry-summary"]')?.textContent).toContain('Opportunity #4 — Acme Corp');
      expect(el.textContent).not.toContain('Starting from Deal');
      http.verify();
    });
  });

  describe('unavailable, error, and refusal recovery states', () => {
    it('shows unavailable banner on HTTP 503 and retries cleanly', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;

      http.expectOne('/api/v1/quotes/42').flush(null, { status: 503, statusText: 'Service Unavailable' });
      fixture.detectChanges();

      expect(el.querySelector('[data-testid="wizard-unavailable"]')).toBeTruthy();
      expect(component.canAdvance()).toBe(false);

      (el.querySelector('[data-testid="wizard-retry"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      http.expectOne('/api/v1/quotes/42').flush(makeQuote());
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(el.querySelector('[data-testid="wizard-unavailable"]')).toBeNull();
      expect(component.wizard.stage()).toBe('S4');
      expect(component.canAdvance()).toBe(true);
      http.verify();
    });

    it('shows error banner on HTTP 404 with recovery links', () => {
      const { fixture, component, http } = setupShell({ id: '999' });
      const el = fixture.nativeElement as HTMLElement;

      http.expectOne('/api/v1/quotes/999').flush({ message: 'Not found' }, { status: 404, statusText: 'Not Found' });
      fixture.detectChanges();

      expect(el.querySelector('[data-testid="wizard-error"]')?.textContent).toContain('Quote not found');
      expect(component.canAdvance()).toBe(false);
      http.verify();
    });

    it('surfaces VERSION_CHANGED refusal on refresh and clears it after Acknowledge', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ version: 3 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      const el = fixture.nativeElement as HTMLElement;
      (el.querySelector('[data-testid="wizard-refresh"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ version: 4 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(component.effectiveRefusal()).toBe('VERSION_CHANGED');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-refusal-code"]')?.getAttribute('data-refusal-code')).toBe('VERSION_CHANGED');

      (el.querySelector('[data-testid="wizard-acknowledge"]') as HTMLButtonElement).click();
      fixture.detectChanges();

      expect(component.effectiveRefusal()).toBeNull();
      expect(component.canAdvance()).toBe(true);
      http.verify();
    });

    it('shows STALE_PRICE and APPROVAL_PENDING refusals with disabled advance', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ rampScheduleStale: true }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('S3');
      expect(component.effectiveRefusal()).toBe('STALE_PRICE');
      expect(el.querySelector('[data-testid="wizard-refusal-banner"]')?.getAttribute('role')).toBe('status');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-refusal-code"]')?.getAttribute('data-refusal-code')).toBe('STALE_PRICE');

      component.wizard.apply(makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING', rampScheduleStale: false }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(component.wizard.stage()).toBe('S5');
      expect(component.effectiveRefusal()).toBe('APPROVAL_PENDING');
      expect(component.canAdvance()).toBe(false);
      http.verify();
    });
  });

  describe('accessible progress bar & keyboard navigation', () => {
    it('supports ArrowRight, ArrowLeft, Home, and End across step controls without bypassing canAdvance', () => {
      const { fixture, component, http } = setupShell({}, {});
      const el = fixture.nativeElement as HTMLElement;
      const nav = el.querySelector('nav[aria-label="Quote wizard progress"]');
      expect(nav).toBeTruthy();

      const stepBtn = (id: string): HTMLButtonElement => {
        const btn = el.querySelector<HTMLButtonElement>(`[data-testid="wizard-step-${id}"]`);
        if (!btn) throw new Error(`Missing step button ${id}`);
        return btn;
      };

      stepBtn('S1').dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
      fixture.detectChanges();
      expect(component.focusedStepIndex()).toBe(1);
      expect(stepBtn('S2').getAttribute('tabindex')).toBe('0');

      stepBtn('S2').dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
      fixture.detectChanges();
      expect(component.focusedStepIndex()).toBe(5);
      expect(stepBtn('S6').getAttribute('tabindex')).toBe('0');

      stepBtn('S6').dispatchEvent(new KeyboardEvent('keydown', { key: 'Home', bubbles: true }));
      fixture.detectChanges();
      expect(component.focusedStepIndex()).toBe(0);
      expect(stepBtn('S1').getAttribute('tabindex')).toBe('0');

      stepBtn('S1').dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }));
      fixture.detectChanges();
      expect(component.focusedStepIndex()).toBe(5);
      expect(component.wizard.stage()).toBe('S1');
      expect(component.canAdvance()).toBe(false);

      http.verify();
    });
  });

  describe('Wave 07 stage wiring, S1 inline draft creation, and signal/event routing (DRG-685)', () => {
    it('creates a draft quote inline from S1 pre-filled context and navigates to /quotes/:id/wizard', () => {
      const { fixture, component, http, router } = setupShell(
        {},
        { source: 'opportunity', dealId: '101', dealUuid: 'deal-uuid-101', organizationId: '55', customerName: 'Acme Corp' },
      );
      const navSpy = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const el = fixture.nativeElement as HTMLElement;

      expect((el.querySelector('[data-testid="wizard-s1-name-input"]') as HTMLInputElement).value).toBe(
        'Quote — Acme Corp',
      );
      expect((el.querySelector('[data-testid="wizard-s1-customer-input"]') as HTMLInputElement).value).toBe('55');

      const form = el.querySelector('[data-testid="wizard-s1-create-form"]') as HTMLFormElement;
      form.dispatchEvent(new Event('submit'));
      fixture.detectChanges();

      const createReq = http.expectOne('/api/v1/quotes');
      expect(createReq.request.method).toBe('POST');
      expect(createReq.request.body).toMatchObject({
        name: 'Quote — Acme Corp',
        customerExternalId: '55',
        currency: 'USD',
        durationInMonths: 12,
        dealExternalId: 'deal-uuid-101',
      });
      createReq.flush(makeQuote({ id: 77, lineItems: [], totalAmount: undefined, version: 1 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(navSpy).toHaveBeenCalledWith(['/quotes', 77, 'wizard']);
      expect(component.wizard.stage()).toBe('S2');
      expect(el.querySelector('[data-testid="wizard-configure-stage"]')).toBeTruthy();
      expect(localStorage.length).toBe(0);
      expect(sessionStorage.length).toBe(0);
      http.verify();
    });

    it('mounts configure (S2), pricing (S3 & S4 DRAFT), approval (S4 IN_REVIEW, S5, S6), and handoff (TERMINAL) per routing matrix', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;

      // S2 (empty lines -> Configure)
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ lineItems: [], totalAmount: undefined }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(el.querySelector('[data-testid="wizard-configure-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('17');

      // S3 (stale/unpriced -> Pricing)
      component.wizard.apply(makeQuote({ lineItems: [line(1)], totalAmount: undefined }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(el.querySelector('[data-testid="wizard-pricing-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('33');

      // S4 DRAFT (priced -> Pricing)
      component.wizard.apply(makeQuote({ status: 'DRAFT', totalAmount: 12000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(el.querySelector('[data-testid="wizard-pricing-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('50');

      // S4 IN_REVIEW -> Approval stage (Approve/Reject actionable)
      component.wizard.apply(makeQuote({ status: 'IN_REVIEW', approvalState: 'NONE', totalAmount: 12000 }));
      fixture.detectChanges();
      expect(component.wizard.stage()).toBe('S4');
      expect(el.querySelector('[data-testid="wizard-approval-stage"]')).toBeTruthy();

      // S5 PENDING_APPROVAL -> Approval stage
      component.wizard.apply(makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING', totalAmount: 12000 }));
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-approval-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('67');

      // S6 APPROVED / SENT -> Approval stage
      component.wizard.apply(makeQuote({ status: 'APPROVED', approvalState: 'APPROVED', totalAmount: 12000 }));
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-approval-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('83');

      // TERMINAL ACCEPTED -> Terminal banner + Handoff stage
      component.wizard.apply(makeQuote({ status: 'ACCEPTED', approvalState: 'APPROVED', totalAmount: 12000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(el.querySelector('[data-testid="wizard-terminal-banner"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-handoff-stage"]')).toBeTruthy();
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('100');

      http.verify();
    });

    it('allows viewing a prior reached stage (S2 from S4) without mutating server state or unlocking blocked forward steps', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ status: 'DRAFT', totalAmount: 12000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      const el = fixture.nativeElement as HTMLElement;

      expect(el.querySelector('[data-testid="wizard-pricing-stage"]')).toBeTruthy();

      // Click prior step S2 -> mounts Configure stage while server stage remains S4
      (el.querySelector('[data-testid="wizard-step-S2"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      expect(component.wizard.stage()).toBe('S4');
      expect(component.activeViewStage()).toBe('S2');
      expect(progress(el)?.getAttribute('aria-valuenow')).toBe('50');
      expect(progress(el)?.getAttribute('aria-valuetext')).toContain('Step 4 of 6 — Review');
      expect(el.querySelector('[data-testid="wizard-configure-stage"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-step-S6"]')?.getAttribute('aria-disabled')).toBe('true');

      // Return to current stage
      (el.querySelector('[data-testid="wizard-return-current-stage"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(component.activeViewStage()).toBe('S4');
      expect(el.querySelector('[data-testid="wizard-pricing-stage"]')).toBeTruthy();

      http.verify();
    });

    it('wires quoteUpdated -> apply, reloadRequested -> resume (no false VERSION_CHANGED), conflictDetected -> handleConflict, and stageError -> dismissible banner', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ lineItems: [], totalAmount: undefined, version: 1 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      const el = fixture.nativeElement as HTMLElement;

      const configureDebug = fixture.debugElement.query(By.directive(WizardConfigureStageComponent));
      const configureCmp = configureDebug.componentInstance as WizardConfigureStageComponent;

      // 1. stageError -> wizard-stage-error-banner + dismiss
      configureCmp.stageError.emit('Line rule failed [CONFIG_RULE]');
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-stage-error-banner"]')?.textContent).toContain('[CONFIG_RULE]');
      (el.querySelector('[data-testid="wizard-stage-error-dismiss"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-stage-error-banner"]')).toBeNull();

      // 2. reloadRequested -> calls wizard.resume(42), updating baselineVersion so bumped version does NOT falsely trigger VERSION_CHANGED
      configureCmp.reloadRequested.emit();
      fixture.detectChanges();
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ version: 2, lineItems: [line(1)], totalAmount: undefined }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(component.wizard.stage()).toBe('S3');
      expect(component.effectiveRefusal()).toBe('STALE_PRICE'); // NOT VERSION_CHANGED!

      // 3. quoteUpdated -> wizard.apply() moves baseline cleanly to S4
      const pricingCmp = fixture.debugElement.query(By.directive(WizardPricingStageComponent))
        .componentInstance as WizardPricingStageComponent;
      pricingCmp.quoteUpdated.emit(makeQuote({ version: 3, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(component.wizard.stage()).toBe('S4');
      expect(component.effectiveRefusal()).toBeNull();

      // 4. conflictDetected -> wizard.handleConflict() triggers refresh and sets VERSION_CHANGED
      pricingCmp.conflictDetected.emit(
        new HttpErrorResponse({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } }),
      );
      fixture.detectChanges();
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ version: 4, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      expect(component.effectiveRefusal()).toBe('VERSION_CHANGED');

      // Also verify approval & handoff child components bind outputs cleanly
      component.wizard.apply(makeQuote({ status: 'IN_REVIEW', version: 5 }));
      fixture.detectChanges();
      const approvalCmp = fixture.debugElement.query(By.directive(WizardApprovalStageComponent))
        .componentInstance as WizardApprovalStageComponent;
      approvalCmp.quoteUpdated.emit(makeQuote({ status: 'ACCEPTED', version: 6 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);
      const handoffCmp = fixture.debugElement.query(By.directive(WizardHandoffStageComponent))
        .componentInstance as WizardHandoffStageComponent;
      handoffCmp.stageError.emit('Documents unavailable [503]');
      fixture.detectChanges();
      expect(el.querySelector('[data-testid="wizard-stage-error-banner"]')?.textContent).toContain('[503]');

      http.verify();
    });

    it('keeps pricing stage mounted across 409 conflict refresh so pricing-conflict-banner and reload recovery work (J5)', () => {
      const { fixture, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;
      http
        .expectOne('/api/v1/quotes/42')
        .flush(makeQuote({ status: 'DRAFT', version: 2, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      const submitBtn = el.querySelector('[data-testid="pricing-submit-btn"]') as HTMLButtonElement;
      expect(submitBtn.disabled).toBe(false);
      submitBtn.click();

      const submitReq = http.expectOne('/api/v1/quotes/42/approvals');
      expect(submitReq.request.method).toBe('POST');
      expect(submitReq.request.body).toEqual({ expectedVersion: 2 });
      expect('tier' in (submitReq.request.body as Record<string, unknown>)).toBe(false);
      submitReq.flush(
        { errorCode: 'STALE_APPROVAL_SUBMISSION', message: 'Quote modified concurrently' },
        { status: 409, statusText: 'Conflict' },
      );
      fixture.detectChanges();

      // Shell's handleConflict() triggers GET /api/v1/quotes/42 while keeping pricing stage mounted
      http
        .expectOne('/api/v1/quotes/42')
        .flush(makeQuote({ status: 'DRAFT', version: 4, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();

      expect(el.querySelector('[data-testid="wizard-refusal-code"]')?.getAttribute('data-refusal-code')).toBe('VERSION_CHANGED');
      expect(el.querySelector('[data-testid="pricing-conflict-banner"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="pricing-conflict-refusal"]')?.textContent?.trim()).toBe('VERSION_CHANGED');

      const reloadBtn = el.querySelector('[data-testid="pricing-reload-quote-btn"]') as HTMLButtonElement;
      expect(reloadBtn).toBeTruthy();
      expect(reloadBtn.disabled).toBe(false);
      reloadBtn.click();
      fixture.detectChanges();

      // reloadRequested -> wizard.resume(42) clears both stage conflict banner and shell refusal banner
      http
        .expectOne('/api/v1/quotes/42')
        .flush(makeQuote({ status: 'DRAFT', version: 4, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();

      expect(el.querySelector('[data-testid="pricing-conflict-banner"]')).toBeNull();
      expect(el.querySelector('[data-testid="wizard-refusal-banner"]')).toBeNull();
      expect(el.querySelector('[data-testid="wizard-quote-version"]')?.textContent?.trim()).toBe('4');

      expect(http.match((r) => r.url.startsWith('/api/v1/approvals'))).toHaveLength(0);
      http.verify();
    });

    it('DRG-1004 Submit for Approval from S4 posts { expectedVersion } without tier to /api/v1/quotes/:id/approvals and transitions shell to S5 Approval', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;
      http
        .expectOne('/api/v1/quotes/42')
        .flush(makeQuote({ status: 'DRAFT', version: 2, lineItems: [line(1)], totalAmount: 15000 }));
      fixture.detectChanges();
      flushStageBackgroundReads(http);

      const submitBtn = el.querySelector('[data-testid="pricing-submit-btn"]') as HTMLButtonElement;
      expect(submitBtn.disabled).toBe(false);
      submitBtn.click();

      const approvalReq = http.expectOne('/api/v1/quotes/42/approvals');
      expect(approvalReq.request.method).toBe('POST');
      expect(approvalReq.request.body).toEqual({ expectedVersion: 2 });
      expect('tier' in (approvalReq.request.body as Record<string, unknown>)).toBe(false);
      approvalReq.flush({
        id: 701,
        uuid: 'apr-701',
        quoteId: 42,
        tier: 'SALES_VP',
        status: 'PENDING',
        requestedBy: 'rep-1',
        createdAt: '2026-12-09T18:00:00Z',
      });

      const refreshedReq = http.expectOne('/api/v1/quotes/42');
      expect(refreshedReq.request.method).toBe('GET');
      refreshedReq.flush(
        makeQuote({
          status: 'PENDING_APPROVAL',
          approvalState: 'PENDING',
          approvalTier: 'SALES_VP',
          version: 3,
          lineItems: [line(1)],
          totalAmount: 15000,
        }),
      );
      fixture.detectChanges();

      expect(component.wizard.stage()).toBe('S5');
      expect(el.querySelector('[data-testid="wizard-quote-status"]')?.textContent?.trim()).toBe('PENDING_APPROVAL');
      expect(el.querySelector('[data-testid="approval-pending-panel"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="approval-tier-label"]')?.textContent).toContain('Sales VP');
      expect(http.match((r) => r.url.startsWith('/api/v1/approvals'))).toHaveLength(0);
      expect(http.match((r) => r.url.endsWith('/submit'))).toHaveLength(0);
      http.verify();
    });
  });
});

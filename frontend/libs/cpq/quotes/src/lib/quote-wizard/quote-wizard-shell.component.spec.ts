import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteWizardShellComponent } from './quote-wizard-shell.component';
import { QUOTES_ROUTES } from '../quotes.routes';
import { parseEntryContext, parseQuoteIdParam } from './wizard-entry-context';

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

describe('QuoteWizardShellComponent (DRG-706)', () => {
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

  describe('server-authoritative resume & reload', () => {
    it('shows loading state while GET /api/v1/quotes/:id is pending, then derives stage and aria-current="step"', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      const el = fixture.nativeElement as HTMLElement;

      expect(el.querySelector('[data-testid="wizard-loading"]')).toBeTruthy();

      const req = http.expectOne('/api/v1/quotes/42');
      expect(req.request.method).toBe('GET');
      req.flush(makeQuote());
      fixture.detectChanges();

      expect(el.querySelector('[data-testid="wizard-loading"]')).toBeNull();
      expect(component.wizard.stage()).toBe('S4');
      expect(component.canAdvance()).toBe(true);
      expect(el.querySelector('[data-testid="wizard-stage-title"]')?.textContent).toContain('S4 — Review');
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

      expect(component.wizard.stage()).toBe('S6');
      expect(component.canAdvance()).toBe(true);
      expect(getItemSpy).not.toHaveBeenCalled();

      http.verify();
    });

    it('renders terminal banner for closed quotes with canAdvance=false and recovery links', () => {
      const { fixture, component, http } = setupShell({ id: '42' });
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ status: 'ACCEPTED', version: 8 }));
      fixture.detectChanges();
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('TERMINAL');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-terminal-banner"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-terminal-banner"]')?.textContent).toContain('Opportunities');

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

      // Clicking a forward step or calling onAdvance must NOT silently advance
      (el.querySelector('[data-testid="wizard-step-S2"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(component.wizard.stage()).toBe('S1');
      expect(el.querySelector('[data-testid="wizard-nav-notice"]')?.textContent).toContain('Cannot advance to S2');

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

    it('renders explicit empty S1 context with Opportunities recovery links and disabled advance', () => {
      const { fixture, component, http } = setupShell({}, {});
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('S1');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-empty-context"]')).toBeTruthy();
      expect(el.querySelector('[data-testid="wizard-link-opportunities"]')?.textContent?.trim()).toBe('Browse Opportunities');
      const advanceBtn = el.querySelector<HTMLButtonElement>('[data-testid="wizard-advance-btn"]');
      expect(advanceBtn?.disabled).toBe(true);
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

      const el = fixture.nativeElement as HTMLElement;
      (el.querySelector('[data-testid="wizard-refresh"]') as HTMLButtonElement).click();
      fixture.detectChanges();
      http.expectOne('/api/v1/quotes/42').flush(makeQuote({ version: 4 }));
      fixture.detectChanges();

      expect(component.effectiveRefusal()).toBe('VERSION_CHANGED');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-refusal-code"]')?.textContent?.trim()).toBe('VERSION_CHANGED');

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
      const el = fixture.nativeElement as HTMLElement;

      expect(component.wizard.stage()).toBe('S3');
      expect(component.effectiveRefusal()).toBe('STALE_PRICE');
      expect(component.canAdvance()).toBe(false);
      expect(el.querySelector('[data-testid="wizard-refusal-code"]')?.textContent?.trim()).toBe('STALE_PRICE');

      component.wizard.apply(makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING', rampScheduleStale: false }));
      fixture.detectChanges();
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
      // Stage never moved forward despite keyboard focus moving across steps
      expect(component.wizard.stage()).toBe('S1');
      expect(component.canAdvance()).toBe(false);

      http.verify();
    });
  });
});

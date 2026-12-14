import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { PriceBookService } from '@frontend/cpq-pricing-data-access';
import type { PriceBookDto, QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { WizardState, deriveWizardState } from '../../wizard-state';
import { WizardPricingStageComponent } from './wizard-pricing-stage.component';

function makeLine(id: number, overrides: Partial<QuoteLineItemDto> = {}): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `SKU-${id}`,
    productName: `Enterprise Seat ${id}`,
    quantity: 5,
    listPrice: 200,
    discountAmount: 100,
    netPrice: 180,
    extendedAmount: 900,
    lineNumber: id,
    sortOrder: id,
    pricingExplanationCode: 'VOLUME_TIER_1',
    createdAt: '2026-12-07T00:00:00Z',
    updatedAt: '2026-12-07T00:00:00Z',
    ...overrides,
  };
}

function makeQuote(overrides: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-2026-042',
    name: 'Acme Annual Expansion',
    customerExternalId: 'CUST-42',
    status: 'DRAFT',
    approvalState: 'NONE',
    currency: 'USD',
    region: 'NA',
    durationInMonths: 12,
    validUntil: '2027-02-28',
    notes: 'Net 30',
    subtotal: 2000,
    totalDiscount: 200,
    totalTax: 90,
    totalAmount: 1890,
    arr: 1800,
    tcv: 1890,
    acv: 1800,
    exitArr: 1800,
    rampScheduleStale: false,
    lineItems: [makeLine(11), makeLine(12)],
    version: 3,
    createdAt: '2026-12-07T00:00:00Z',
    updatedAt: '2026-12-07T00:00:00Z',
    ...overrides,
  };
}

interface StageHarness {
  fixture: ComponentFixture<WizardPricingStageComponent>;
  component: WizardPricingStageComponent;
  quoteServiceMock: {
    calculate: ReturnType<typeof vi.fn>;
    update: ReturnType<typeof vi.fn>;
    submit: ReturnType<typeof vi.fn>;
  };
  priceBookServiceMock: {
    priceBooks: ReturnType<typeof signal<PriceBookDto[]>>;
    loading: ReturnType<typeof signal<boolean>>;
    error: ReturnType<typeof signal<string | null>>;
    list: ReturnType<typeof vi.fn>;
    listByRegion: ReturnType<typeof vi.fn>;
  };
  quoteUpdatedSpy: ReturnType<typeof vi.fn>;
  reloadRequestedSpy: ReturnType<typeof vi.fn>;
  conflictDetectedSpy: ReturnType<typeof vi.fn>;
  stageErrorSpy: ReturnType<typeof vi.fn>;
}

function setupStage(
  initialQuote: QuoteDto = makeQuote(),
  initialState: WizardState = deriveWizardState(initialQuote),
  initialBusy = false,
): StageHarness {
  const quoteServiceMock = {
    calculate: vi.fn(),
    update: vi.fn(),
    submit: vi.fn(),
  };
  const priceBookServiceMock = {
    priceBooks: signal<PriceBookDto[]>([
      {
        id: 7,
        uuid: 'pb-uuid-7',
        name: 'North America Standard',
        region: 'NA',
        currency: 'USD',
        isDefault: true,
        createdAt: '2026-12-01T00:00:00Z',
        updatedAt: '2026-12-01T00:00:00Z',
      },
    ]),
    loading: signal(false),
    error: signal<string | null>(null),
    list: vi.fn(),
    listByRegion: vi.fn(),
  };

  TestBed.configureTestingModule({
    imports: [WizardPricingStageComponent],
    providers: [
      provideRouter([]),
      provideNoopAnimations(),
      { provide: QuoteService, useValue: quoteServiceMock },
      { provide: PriceBookService, useValue: priceBookServiceMock },
    ],
  });

  const fixture = TestBed.createComponent(WizardPricingStageComponent);
  fixture.componentRef.setInput('quote', initialQuote);
  fixture.componentRef.setInput('wizardState', initialState);
  fixture.componentRef.setInput('busy', initialBusy);

  const component = fixture.componentInstance;
  const quoteUpdatedSpy = vi.fn();
  const reloadRequestedSpy = vi.fn();
  const conflictDetectedSpy = vi.fn();
  const stageErrorSpy = vi.fn();

  component.quoteUpdated.subscribe(quoteUpdatedSpy);
  component.reloadRequested.subscribe(reloadRequestedSpy);
  component.conflictDetected.subscribe(conflictDetectedSpy);
  component.stageError.subscribe(stageErrorSpy);

  fixture.detectChanges();

  return {
    fixture,
    component,
    quoteServiceMock,
    priceBookServiceMock,
    quoteUpdatedSpy,
    reloadRequestedSpy,
    conflictDetectedSpy,
    stageErrorSpy,
  };
}

describe('WizardPricingStageComponent (DRG-708)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('makes the scrollable line pricing breakdown reachable and named for keyboard users', () => {
    const { fixture } = setupStage();
    const el = fixture.nativeElement as HTMLElement;
    const region = el.querySelector<HTMLElement>('[data-testid="pricing-lines-table"]')!.parentElement!;
    expect(region.tabIndex).toBe(0);
    expect(region.getAttribute('role')).toBe('region');
    const heading = el.querySelector('#' + region.getAttribute('aria-labelledby'));
    expect(heading?.textContent).toContain('Line Pricing Breakdown');
  });

  it('renders authoritative server totals, line identities, and read-only price book context with Opportunities copy', () => {
    const getItemSpy = vi.spyOn(Storage.prototype, 'getItem');
    const setItemSpy = vi.spyOn(Storage.prototype, 'setItem');

    const { fixture, priceBookServiceMock } = setupStage();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelector('[data-testid="pricing-quote-id"]')?.textContent).toContain('#42');
    expect(el.querySelector('[data-testid="pricing-quote-version"]')?.textContent).toContain('v3');
    expect(el.querySelector('[data-testid="pricing-total-amount"]')?.textContent).toContain('$1,890.00');
    expect(el.querySelector('[data-testid="pricing-arr"]')?.textContent).toContain('$1,800.00');
    expect(el.querySelector('[data-testid="pricing-tcv"]')?.textContent).toContain('$1,890.00');
    expect(el.querySelector('[data-testid="pricing-acv"]')?.textContent).toContain('$1,800.00');

    // Authoritative server line IDs and UUIDs preserved in DOM attributes
    const row11 = el.querySelector('[data-testid="pricing-line-row-11"]');
    const row12 = el.querySelector('[data-testid="pricing-line-row-12"]');
    expect(row11?.getAttribute('data-line-id')).toBe('11');
    expect(row11?.getAttribute('data-line-uuid')).toBe('line-uuid-11');
    expect(row12?.getAttribute('data-line-id')).toBe('12');
    expect(row12?.getAttribute('data-line-uuid')).toBe('line-uuid-12');

    // Read-only PriceBookService lookup by quote region
    expect(priceBookServiceMock.listByRegion).toHaveBeenCalledWith('NA', 0, 10);
    expect(el.querySelector('[data-testid="pricing-price-books-list"]')?.textContent).toContain(
      'North America Standard',
    );

    // User-facing copy uses Opportunities (never Deals)
    expect(el.querySelector('[data-testid="pricing-link-opportunities"]')?.textContent).toContain(
      'Opportunities',
    );
    expect(el.textContent).not.toContain('Deals');

    // Zero browser storage usage
    expect(getItemSpy).not.toHaveBeenCalled();
    expect(setItemSpy).not.toHaveBeenCalled();
  });

  it('shows the server waterfall unit, extended amount, revision, and reason', () => {
    const { fixture } = setupStage(
      makeQuote({
        lineItems: [
          makeLine(11, {
            quantity: 500,
            listPrice: 100,
            unitPrice: 88,
            netPrice: 88,
            extendedAmount: 44000,
            pricingRevision: '4',
            pricingReason: 'DISC_VOLUME_NAMED_SEAT',
          }),
        ],
      }),
    );
    const row = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="pricing-waterfall-11"]');
    expect(row?.querySelector('[data-testid="waterfall-unit"]')?.textContent).toContain('88.00');
    expect(row?.querySelector('[data-testid="waterfall-extended"]')?.textContent).toContain('44,000.00');
    expect(row?.querySelector('[data-testid="waterfall-revision"]')?.textContent?.trim()).toBe('4');
    expect(row?.querySelector('[data-testid="waterfall-reason"]')?.textContent?.trim()).toBe(
      'DISC_VOLUME_NAMED_SEAT',
    );
  });

  it('calculates pricing via QuoteService.calculate and emits quoteUpdated with server QuoteDto', () => {
    const staleQuote = makeQuote({ totalAmount: undefined, rampScheduleStale: false });
    const { fixture, quoteServiceMock, quoteUpdatedSpy } = setupStage(staleQuote);
    const el = fixture.nativeElement as HTMLElement;

    // Submit starts disabled because flat quote has no totalAmount
    const submitBtn = el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]');
    expect(submitBtn?.disabled).toBe(true);
    expect(el.querySelector('[data-testid="pricing-stale-banner"]')).toBeTruthy();

    const calculated = makeQuote({ version: 4, totalAmount: 2450, arr: 2450, tcv: 2450, acv: 2450 });
    quoteServiceMock.calculate.mockReturnValue(of(calculated));

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.click();
    fixture.detectChanges();

    expect(quoteServiceMock.calculate).toHaveBeenCalledWith(42);
    expect(quoteUpdatedSpy).toHaveBeenCalledWith(calculated);

    // Shell applies updated QuoteDto back as input -> submit becomes enabled
    fixture.componentRef.setInput('quote', calculated);
    fixture.componentRef.setInput('wizardState', deriveWizardState(calculated));
    fixture.detectChanges();

    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      false,
    );
    expect(el.querySelector('[data-testid="pricing-total-amount"]')?.textContent).toContain('$2,450.00');
  });

  it('submits freshly priced quote for approval via QuoteService.submit and emits quoteUpdated', () => {
    const { fixture, quoteServiceMock, quoteUpdatedSpy } = setupStage();
    const el = fixture.nativeElement as HTMLElement;

    const submitted = makeQuote({
      version: 4,
      status: 'PENDING_APPROVAL',
      approvalState: 'PENDING',
    });
    quoteServiceMock.submit.mockReturnValue(of(submitted));

    const submitBtn = el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]');
    expect(submitBtn?.disabled).toBe(false);
    submitBtn?.click();
    fixture.detectChanges();

    expect(quoteServiceMock.submit).toHaveBeenCalledWith(42, 3);
    expect(quoteUpdatedSpy).toHaveBeenCalledWith(submitted);
  });

  it('enforces fail-closed repricing after commercial term edits until calculate succeeds', () => {
    const { fixture, component, quoteServiceMock, quoteUpdatedSpy } = setupStage();
    const el = fixture.nativeElement as HTMLElement;
    const submitBtn = () =>
      el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]');

    expect(submitBtn()?.disabled).toBe(false);

    // 1. Dirty commercial edit immediately blocks submit
    component.commercialForm.controls.durationInMonths.setValue(24);
    component.commercialForm.controls.region.setValue('EMEA');
    fixture.detectChanges();

    expect(component.hasDirtyCommercialEdits()).toBe(true);
    expect(submitBtn()?.disabled).toBe(true);
    expect(el.querySelector('[data-testid="pricing-stale-banner"]')).toBeTruthy();

    // 2. Saving commercial terms via QuoteService.update keeps submit BLOCKED (needsRepriceAfterEdit)
    const updatedAfterPut = makeQuote({
      version: 4,
      durationInMonths: 24,
      region: 'EMEA',
      totalAmount: 1890, // Flat quote still carries old totalAmount on the wire
    });
    quoteServiceMock.update.mockReturnValue(of(updatedAfterPut));

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-save-terms-btn"]')?.click();
    fixture.detectChanges();

    expect(quoteServiceMock.update).toHaveBeenCalledWith(42, {
      durationInMonths: 24,
      region: 'EMEA',
      validUntil: '2027-02-28',
      notes: 'Net 30',
    });
    expect(quoteUpdatedSpy).toHaveBeenCalledWith(updatedAfterPut);
    expect(component.needsRepriceAfterEdit()).toBe(true);

    // Simulate shell feeding updatedAfterPut back into inputs
    fixture.componentRef.setInput('quote', updatedAfterPut);
    fixture.componentRef.setInput('wizardState', deriveWizardState(updatedAfterPut));
    fixture.detectChanges();

    // Submit MUST stay blocked until Recalculate succeeds
    expect(component.needsRepriceAfterEdit()).toBe(true);
    expect(submitBtn()?.disabled).toBe(true);
    expect(el.querySelector('[data-testid="pricing-reprice-required-badge"]')).toBeTruthy();

    // 3. Recalculate succeeds -> clears needsRepriceAfterEdit -> submit unlocks
    const repriced = makeQuote({
      version: 5,
      durationInMonths: 24,
      region: 'EMEA',
      totalAmount: 3600,
    });
    quoteServiceMock.calculate.mockReturnValue(of(repriced));

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.click();
    fixture.detectChanges();

    expect(quoteServiceMock.calculate).toHaveBeenCalledWith(42);
    expect(component.needsRepriceAfterEdit()).toBe(false);

    fixture.componentRef.setInput('quote', repriced);
    fixture.componentRef.setInput('wizardState', deriveWizardState(repriced));
    fixture.detectChanges();

    expect(submitBtn()?.disabled).toBe(false);
    expect(el.querySelector('[data-testid="pricing-reprice-required-badge"]')).toBeNull();
  });

  it('blocks submit for empty lines, rampScheduleStale, VERSION_CHANGED refusal, and busy lock', () => {
    // Empty lines
    const emptyQuote = makeQuote({ lineItems: [], totalAmount: undefined });
    const { fixture } = setupStage(emptyQuote);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[data-testid="pricing-lines-empty"]')).toBeTruthy();
    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      true,
    );
    expect(
      el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.disabled,
    ).toBe(true);

    // rampScheduleStale === true
    const rampStale = makeQuote({ rampScheduleStale: true, totalAmount: 1890 });
    fixture.componentRef.setInput('quote', rampStale);
    fixture.componentRef.setInput('wizardState', deriveWizardState(rampStale));
    fixture.detectChanges();
    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      true,
    );
    expect(
      el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.disabled,
    ).toBe(false);

    // VERSION_CHANGED refusal blocks submit & calculate
    const healthy = makeQuote();
    const versionConflictState: WizardState = {
      ...deriveWizardState(healthy),
      canAdvance: false,
      refusal: 'VERSION_CHANGED',
    };
    fixture.componentRef.setInput('quote', healthy);
    fixture.componentRef.setInput('wizardState', versionConflictState);
    fixture.detectChanges();
    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      true,
    );
    expect(
      el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.disabled,
    ).toBe(true);

    // Shell busy lock disables actions
    fixture.componentRef.setInput('wizardState', deriveWizardState(healthy));
    fixture.componentRef.setInput('busy', true);
    fixture.detectChanges();
    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      true,
    );
    expect(
      el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.disabled,
    ).toBe(true);
  });

  it('handles HTTP 409 QUOTE_VERSION_CONFLICT by emitting conflictDetected, preserving server IDs, and offering Reload quote', () => {
    const { fixture, component, quoteServiceMock, conflictDetectedSpy, reloadRequestedSpy } =
      setupStage();
    const el = fixture.nativeElement as HTMLElement;

    const conflictErr = new HttpErrorResponse({
      status: 409,
      statusText: 'Conflict',
      error: { errorCode: 'QUOTE_VERSION_CONFLICT', message: 'Quote modified by another user' },
    });
    quoteServiceMock.update.mockReturnValue(throwError(() => conflictErr));

    component.commercialForm.controls.notes.setValue('Updated concurrently');
    fixture.detectChanges();

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-save-terms-btn"]')?.click();
    fixture.detectChanges();

    expect(conflictDetectedSpy).toHaveBeenCalledWith(conflictErr);
    expect(el.querySelector('[data-testid="pricing-conflict-banner"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="pricing-conflict-refusal"]')?.textContent?.trim()).toBe(
      'VERSION_CHANGED',
    );
    expect(el.querySelector('[data-testid="pricing-conflict-identity"]')?.textContent).toContain(
      'Server quote #42 · version 3 · 2 line(s) preserved',
    );
    // Server line IDs & UUIDs stay intact without local overwrite
    expect(el.querySelector('[data-testid="pricing-line-row-11"]')?.getAttribute('data-line-uuid')).toBe(
      'line-uuid-11',
    );
    expect(el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.disabled).toBe(
      true,
    );

    // Reload button emits reloadRequested
    el.querySelector<HTMLButtonElement>('[data-testid="pricing-reload-quote-btn"]')?.click();
    fixture.detectChanges();
    expect(reloadRequestedSpy).toHaveBeenCalledTimes(1);
  });

  it('handles HTTP 409 RAMP_SCHEDULE_STALE on submit via refusalForConflict -> STALE_PRICE', () => {
    const { fixture, quoteServiceMock, conflictDetectedSpy, reloadRequestedSpy } = setupStage();
    const el = fixture.nativeElement as HTMLElement;

    const staleConflict = new HttpErrorResponse({
      status: 409,
      statusText: 'Conflict',
      error: { errorCode: 'RAMP_SCHEDULE_STALE', message: 'Ramp schedule must be recalculated' },
    });
    quoteServiceMock.submit.mockReturnValue(throwError(() => staleConflict));

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-submit-btn"]')?.click();
    fixture.detectChanges();

    expect(quoteServiceMock.submit).toHaveBeenCalledWith(42, 3);
    expect(conflictDetectedSpy).toHaveBeenCalledWith(staleConflict);
    expect(el.querySelector('[data-testid="pricing-conflict-refusal"]')?.textContent?.trim()).toBe(
      'STALE_PRICE',
    );
    el.querySelector<HTMLButtonElement>('[data-testid="pricing-reload-quote-btn"]')?.click();
    expect(reloadRequestedSpy).toHaveBeenCalledTimes(1);
  });

  it('renders H1 error banner and owning-screen links on non-409 rejected/503 failures and emits stageError', () => {
    const { fixture, quoteServiceMock, stageErrorSpy, priceBookServiceMock } = setupStage();
    const el = fixture.nativeElement as HTMLElement;

    const serviceDown = new HttpErrorResponse({
      status: 503,
      statusText: 'Service Unavailable',
      error: { errorCode: 'PRICING_UNAVAILABLE', message: 'Pricing engine offline' },
    });
    quoteServiceMock.calculate.mockReturnValue(throwError(() => serviceDown));

    el.querySelector<HTMLButtonElement>('[data-testid="pricing-recalculate-btn"]')?.click();
    fixture.detectChanges();

    expect(stageErrorSpy).toHaveBeenCalledWith('Pricing engine offline [PRICING_UNAVAILABLE]');
    const banner = el.querySelector('[data-testid="pricing-error-banner"]');
    expect(banner?.getAttribute('role')).toBe('alert');
    expect(banner?.textContent).toContain('Pricing engine offline [PRICING_UNAVAILABLE]');
    expect(el.querySelector('[data-testid="pricing-error-link-price-books"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="pricing-error-link-simulator"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="pricing-error-link-quote"]')).toBeTruthy();
    expect(el.querySelector('[data-testid="pricing-error-link-opportunities"]')?.textContent).toContain(
      'Opportunities',
    );

    // PriceBookService error state renders explicitly without hiding quote totals
    priceBookServiceMock.priceBooks.set([]);
    priceBookServiceMock.error.set('Price book service unavailable [503]');
    fixture.detectChanges();
    expect(el.querySelector('[data-testid="pricing-price-books-error"]')?.textContent).toContain(
      'Price book service unavailable [503]',
    );
    expect(el.querySelector('[data-testid="pricing-total-amount"]')?.textContent).toContain('$1,890.00');
  });
});

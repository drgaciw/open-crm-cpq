import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { firstValueFrom, of, throwError } from 'rxjs';
import { PriceBookService } from '@frontend/cpq-pricing-data-access';
import type { PriceBookDto, QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { WizardState, deriveWizardState } from '../../wizard-state';
import {
  WizardPricingAdapter,
  buildCommercialUpdateRequest,
  canAuthorCommercialTerms,
  canRecalculateQuote,
  classifyPricingError,
  evaluateStalePrice,
  evaluateSubmitEligibility,
  extractCommercialTerms,
  formatPricingHttpError,
  isCommercialDraftDirty,
} from './wizard-pricing.adapter';

function makeLine(id: number, overrides: Partial<QuoteLineItemDto> = {}): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `PROD-${id}`,
    productName: `Product ${id}`,
    quantity: 2,
    listPrice: 500,
    netPrice: 450,
    extendedAmount: 900,
    sortOrder: id,
    lineNumber: id,
    createdAt: '2026-12-07T00:00:00Z',
    updatedAt: '2026-12-07T00:00:00Z',
    ...overrides,
  };
}

function makeQuote(overrides: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-0042',
    name: 'Enterprise Annual Quote',
    customerExternalId: 'CUST-1',
    status: 'DRAFT',
    approvalState: 'NONE',
    currency: 'USD',
    region: 'NA',
    durationInMonths: 12,
    validUntil: '2027-01-31',
    notes: 'Standard annual terms',
    subtotal: 1000,
    totalDiscount: 100,
    totalTax: 0,
    totalAmount: 900,
    arr: 900,
    tcv: 900,
    acv: 900,
    rampScheduleStale: false,
    lineItems: [makeLine(101)],
    version: 3,
    createdAt: '2026-12-07T00:00:00Z',
    updatedAt: '2026-12-07T00:00:00Z',
    ...overrides,
  };
}

describe('WizardPricingAdapter (DRG-708)', () => {
  let quoteServiceMock: {
    calculate: ReturnType<typeof vi.fn>;
    update: ReturnType<typeof vi.fn>;
    submit: ReturnType<typeof vi.fn>;
  };
  let priceBookServiceMock: {
    priceBooks: ReturnType<typeof signal<PriceBookDto[]>>;
    loading: ReturnType<typeof signal<boolean>>;
    error: ReturnType<typeof signal<string | null>>;
    list: ReturnType<typeof vi.fn>;
    listByRegion: ReturnType<typeof vi.fn>;
    create: ReturnType<typeof vi.fn>;
    update: ReturnType<typeof vi.fn>;
    delete: ReturnType<typeof vi.fn>;
  };
  let adapter: WizardPricingAdapter;

  beforeEach(() => {
    quoteServiceMock = {
      calculate: vi.fn(),
      update: vi.fn(),
      submit: vi.fn(),
    };
    priceBookServiceMock = {
      priceBooks: signal<PriceBookDto[]>([]),
      loading: signal(false),
      error: signal<string | null>(null),
      list: vi.fn(),
      listByRegion: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      delete: vi.fn(),
    };

    TestBed.configureTestingModule({
      providers: [
        WizardPricingAdapter,
        { provide: QuoteService, useValue: quoteServiceMock },
        { provide: PriceBookService, useValue: priceBookServiceMock },
      ],
    });
    adapter = TestBed.inject(WizardPricingAdapter);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  describe('pure stale-price & submit-eligibility helpers (fail-closed DRG-705 Q1)', () => {
    it('allows submit when quote is freshly priced with lines, no stale flags, and no refusal', () => {
      const quote = makeQuote();
      const state = deriveWizardState(quote);

      const stale = evaluateStalePrice(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
      });
      const eligibility = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
        busy: false,
      });

      expect(stale.stale).toBe(false);
      expect(stale.reasons).toEqual([]);
      expect(eligibility.canSubmit).toBe(true);
      expect(eligibility.reasons).toEqual([]);
      expect(eligibility.primaryMessage).toBeNull();
    });

    it('blocks submit when lineItems are empty', () => {
      const quote = makeQuote({ lineItems: [], totalAmount: undefined });
      const state = deriveWizardState(quote);

      const eligibility = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
        busy: false,
      });

      expect(eligibility.canSubmit).toBe(false);
      expect(eligibility.reasons).toContain('NO_LINES');
      expect(eligibility.reasons).toContain('UNPRICED');
      expect(canRecalculateQuote(quote, state, false)).toBe(false);
    });

    it('fails closed on flat quote missing totalAmount (DRG-705 Q1)', () => {
      const quote = makeQuote({ totalAmount: undefined, rampScheduleStale: false });
      const state = deriveWizardState(quote);

      const stale = evaluateStalePrice(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
      });
      const eligibility = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
        busy: false,
      });

      expect(state.stage).toBe('S3');
      expect(state.refusal).toBe('STALE_PRICE');
      expect(stale.stale).toBe(true);
      expect(stale.reasons).toContain('TOTAL_MISSING');
      expect(eligibility.canSubmit).toBe(false);
      expect(eligibility.reasons).toContain('UNPRICED');
      expect(eligibility.reasons).toContain('WIZARD_REFUSAL');
    });

    it('fails closed when rampScheduleStale is true even if totalAmount is present', () => {
      const quote = makeQuote({ rampScheduleStale: true, totalAmount: 900 });
      const state = deriveWizardState(quote);

      const eligibility = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
        busy: false,
      });

      expect(eligibility.canSubmit).toBe(false);
      expect(eligibility.reasons).toContain('RAMP_STALE');
      expect(eligibility.reasons).toContain('WIZARD_REFUSAL');
    });

    it('blocks submit when commercial edits are dirty or saved without recalculating', () => {
      const quote = makeQuote();
      const state = deriveWizardState(quote);

      const dirtyResult = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: true,
        needsRepriceAfterEdit: false,
        busy: false,
      });
      expect(dirtyResult.canSubmit).toBe(false);
      expect(dirtyResult.reasons).toContain('DIRTY_COMMERCIAL_EDITS');

      const unrepricedResult = evaluateSubmitEligibility(quote, state, {
        dirtyEdits: false,
        needsRepriceAfterEdit: true,
        busy: false,
      });
      expect(unrepricedResult.canSubmit).toBe(false);
      expect(unrepricedResult.reasons).toContain('NEEDS_REPRICE_AFTER_EDIT');
    });

    it('blocks submit, authoring, and calculate on VERSION_CHANGED or terminal refusals', () => {
      const quote = makeQuote();
      const versionChanged: WizardState = {
        ...deriveWizardState(quote),
        canAdvance: false,
        refusal: 'VERSION_CHANGED',
      };

      expect(canAuthorCommercialTerms(quote, versionChanged)).toBe(false);
      expect(canRecalculateQuote(quote, versionChanged, false)).toBe(false);
      const eligibility = evaluateSubmitEligibility(quote, versionChanged, {
        dirtyEdits: false,
        needsRepriceAfterEdit: false,
        busy: false,
      });
      expect(eligibility.canSubmit).toBe(false);
      expect(eligibility.reasons).toContain('WIZARD_REFUSAL');

      const acceptedQuote = makeQuote({ status: 'ACCEPTED' });
      const terminalState = deriveWizardState(acceptedQuote);
      expect(canAuthorCommercialTerms(acceptedQuote, terminalState)).toBe(false);
      expect(
        evaluateSubmitEligibility(acceptedQuote, terminalState, {
          dirtyEdits: false,
          needsRepriceAfterEdit: false,
          busy: false,
        }).canSubmit,
      ).toBe(false);
    });

    it('blocks submit when busy or an active 409 conflict exists', () => {
      const quote = makeQuote();
      const state = deriveWizardState(quote);

      expect(
        evaluateSubmitEligibility(quote, state, {
          dirtyEdits: false,
          needsRepriceAfterEdit: false,
          busy: true,
        }).canSubmit,
      ).toBe(false);

      expect(
        evaluateSubmitEligibility(quote, state, {
          dirtyEdits: false,
          needsRepriceAfterEdit: false,
          busy: false,
          activeConflict: true,
        }).canSubmit,
      ).toBe(false);
    });
  });

  describe('commercial-terms diffing and request building', () => {
    it('builds partial QuoteUpdateRequest with commercial fields only and zero pricing totals', () => {
      const quote = makeQuote({ durationInMonths: 12, region: 'NA', validUntil: '2027-01-31', notes: 'Initial' });
      const baseline = extractCommercialTerms(quote);
      const edited = { ...baseline, durationInMonths: 24, region: 'EMEA', notes: 'Updated terms' };

      expect(isCommercialDraftDirty(baseline, baseline)).toBe(false);
      expect(isCommercialDraftDirty(baseline, edited)).toBe(true);

      const req = buildCommercialUpdateRequest(quote, edited);
      expect(req).toEqual({
        durationInMonths: 24,
        region: 'EMEA',
        validUntil: '2027-01-31',
        notes: 'Updated terms',
      });
      expect('totalAmount' in req).toBe(false);
      expect('subtotal' in req).toBe(false);
      expect('status' in req).toBe(false);
    });
  });

  describe('error classification & H1 formatting', () => {
    it('classifies HTTP 409 RAMP_SCHEDULE_STALE as STALE_PRICE conflict', () => {
      const err = new HttpErrorResponse({
        status: 409,
        statusText: 'Conflict',
        error: { errorCode: 'RAMP_SCHEDULE_STALE', message: 'Schedule changed since pricing' },
      });

      const failure = classifyPricingError(err, 'submit');
      expect(failure.kind).toBe('conflict');
      expect(failure.status).toBe(409);
      expect(failure.conflict?.refusal).toBe('STALE_PRICE');
      expect(failure.message).toContain('[RAMP_SCHEDULE_STALE]');
    });

    it('classifies HTTP 409 QUOTE_VERSION_CONFLICT and STALE_APPROVAL_SUBMISSION as VERSION_CHANGED', () => {
      const versionErr = new HttpErrorResponse({
        status: 409,
        statusText: 'Conflict',
        error: { errorCode: 'QUOTE_VERSION_CONFLICT', message: 'Version mismatch' },
      });
      const versionFailure = classifyPricingError(versionErr, 'update');
      expect(versionFailure.kind).toBe('conflict');
      expect(versionFailure.conflict?.refusal).toBe('VERSION_CHANGED');
      expect(versionFailure.message).toContain('[QUOTE_VERSION_CONFLICT]');

      const approvalErr = new HttpErrorResponse({
        status: 409,
        statusText: 'Conflict',
        error: { errorCode: 'STALE_APPROVAL_SUBMISSION', message: 'Quote changed' },
      });
      const approvalFailure = classifyPricingError(approvalErr, 'submit');
      expect(approvalFailure.kind).toBe('conflict');
      expect(approvalFailure.conflict?.refusal).toBe('VERSION_CHANGED');
      expect(approvalFailure.message).toContain('[STALE_APPROVAL_SUBMISSION]');
    });

    it('formats non-409 rejected (422) and unavailable (503/0) errors cleanly', () => {
      const rejected = new HttpErrorResponse({
        status: 422,
        statusText: 'Unprocessable Entity',
        error: { errorCode: 'RAMP_NOT_SUPPORTED', message: 'Ramp pricing is disabled' },
      });
      const rejectedFailure = classifyPricingError(rejected, 'calculate');
      expect(rejectedFailure.kind).toBe('error');
      expect(rejectedFailure.unavailable).toBe(false);
      expect(rejectedFailure.message).toBe('Ramp pricing is disabled [RAMP_NOT_SUPPORTED]');

      const unavailable = new HttpErrorResponse({
        status: 503,
        statusText: 'Service Unavailable',
      });
      const unavailableFailure = classifyPricingError(unavailable, 'calculate');
      expect(unavailableFailure.kind).toBe('error');
      expect(unavailableFailure.unavailable).toBe(true);
      expect(formatPricingHttpError(unavailable)).toContain('temporarily unavailable');
    });
  });

  describe('QuoteService & read-only PriceBookService delegation', () => {
    it('calculatePricing delegates to QuoteService.calculate and returns authoritative quote', async () => {
      const priced = makeQuote({ version: 4, totalAmount: 1800, rampScheduleStale: false });
      quoteServiceMock.calculate.mockReturnValue(of(priced));

      const result = await firstValueFrom(adapter.calculatePricing(42));
      expect(quoteServiceMock.calculate).toHaveBeenCalledWith(42);
      expect(result).toEqual({ ok: true, quote: priced });
    });

    it('updateCommercialTerms delegates to QuoteService.update and surfaces 409 conflict', async () => {
      const conflictErr = new HttpErrorResponse({
        status: 409,
        error: { errorCode: 'QUOTE_VERSION_CONFLICT', message: 'Concurrent update' },
      });
      quoteServiceMock.update.mockReturnValue(throwError(() => conflictErr));

      const result = await firstValueFrom(
        adapter.updateCommercialTerms(42, { durationInMonths: 24 }),
      );
      expect(quoteServiceMock.update).toHaveBeenCalledWith(42, { durationInMonths: 24 });
      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(result.failure.kind).toBe('conflict');
        expect(result.failure.conflict?.refusal).toBe('VERSION_CHANGED');
      }
    });

    it('submitForApproval delegates to QuoteService.submit with expectedVersion (no tier) and handles 409 RAMP_SCHEDULE_STALE & 422 rejection', async () => {
      const pending = makeQuote({
        status: 'PENDING_APPROVAL',
        approvalState: 'PENDING',
        approvalTier: 'DEAL_DESK',
        version: 4,
      });
      quoteServiceMock.submit.mockReturnValueOnce(of(pending));
      const okResult = await firstValueFrom(adapter.submitForApproval(42, 3));
      expect(quoteServiceMock.submit).toHaveBeenCalledWith(42, 3);
      expect(okResult).toEqual({ ok: true, quote: pending });

      const staleErr = new HttpErrorResponse({
        status: 409,
        error: { errorCode: 'RAMP_SCHEDULE_STALE', message: 'Recalculate first' },
      });
      quoteServiceMock.submit.mockReturnValueOnce(throwError(() => staleErr));

      const staleResult = await firstValueFrom(adapter.submitForApproval(42, 3));
      expect(staleResult.ok).toBe(false);
      if (!staleResult.ok) {
        expect(staleResult.failure.kind).toBe('conflict');
        expect(staleResult.failure.conflict?.refusal).toBe('STALE_PRICE');
      }

      const rejectedErr = new HttpErrorResponse({
        status: 422,
        error: { errorCode: 'QUOTE_INVALID_STATE', message: 'Quote cannot be submitted' },
      });
      quoteServiceMock.submit.mockReturnValueOnce(throwError(() => rejectedErr));

      const rejectedResult = await firstValueFrom(adapter.submitForApproval(42, 3));
      expect(rejectedResult.ok).toBe(false);
      if (!rejectedResult.ok) {
        expect(rejectedResult.failure.kind).toBe('error');
        expect(rejectedResult.failure.message).toBe(
          'Quote cannot be submitted [QUOTE_INVALID_STATE]',
        );
      }
    });

    it('loadPriceBookContext calls read-only PriceBookService list/listByRegion and never mutates', () => {
      const getItemSpy = vi.spyOn(Storage.prototype, 'getItem');
      const setItemSpy = vi.spyOn(Storage.prototype, 'setItem');

      adapter.loadPriceBookContext('EMEA');
      expect(priceBookServiceMock.listByRegion).toHaveBeenCalledWith('EMEA', 0, 10);

      adapter.loadPriceBookContext(undefined);
      expect(priceBookServiceMock.list).toHaveBeenCalledWith(0, 10, 'name,asc');

      expect(priceBookServiceMock.create).not.toHaveBeenCalled();
      expect(priceBookServiceMock.update).not.toHaveBeenCalled();
      expect(priceBookServiceMock.delete).not.toHaveBeenCalled();
      expect(getItemSpy).not.toHaveBeenCalled();
      expect(setItemSpy).not.toHaveBeenCalled();
    });
  });
});

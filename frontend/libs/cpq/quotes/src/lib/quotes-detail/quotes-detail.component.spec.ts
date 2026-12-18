import { SelectionModel } from '@angular/cdk/collections';
import { Clipboard } from '@angular/cdk/clipboard';
import { LiveAnnouncer } from '@angular/cdk/a11y';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatCheckbox } from '@angular/material/checkbox';
import { By } from '@angular/platform-browser';
import { provideRouter, Router } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialog } from '@angular/material/dialog';
import { signal } from '@angular/core';
import { of, Subject, throwError } from 'rxjs';
import { DecisionAuditService, NotificationService } from '@frontend/shared-data-access';
import { QuoteRejectDialogComponent } from '../quote-reject-dialog/quote-reject-dialog.component';
import { CopyButtonComponent } from '@frontend/shared-ui';
import { QuotesDetailComponent } from './quotes-detail.component';
import { QuoteService } from '../quote.service';
import { MOCK_QUOTES } from '../quotes.mock';
import { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteListItem } from '../quotes.model';

function toQuoteDto(item: QuoteListItem): QuoteDto {
  return {
    id: item.id,
    uuid: item.uuid,
    quoteNumber: item.quoteNumber,
    name: item.name,
    description: item.description,
    customerExternalId: item.customerExternalId,
    dealExternalId: item.dealExternalId,
    status: item.status,
    dealType: item.dealType,
    currency: item.currency,
    region: item.region,
    durationInMonths: item.durationInMonths,
    totalAmount: item.totalAmount,
    arr: item.arr,
    tcv: item.tcv,
    lineItems: Array.from({ length: item.lineItemCount }, (_, i) => ({
      id: i + 1,
      uuid: `li-${item.id}-${i}`,
      productExternalId: `prod-${i}`,
      productName: `Product ${i}`,
      quantity: 1,
      listPrice: 100 + i,
      netPrice: 100 + i,
      sortOrder: i,
      createdAt: item.createdAt,
      updatedAt: item.createdAt,
    })),
    createdAt: item.createdAt,
    updatedAt: item.createdAt,
  };
}

/** UI-CRM-SLDS Phase 4: mat-tab-group lazily renders only the active tab; switch before asserting its content. */
function selectTab(fixture: ComponentFixture<QuotesDetailComponent>, label: string): void {
  const tabs = Array.from(
    (fixture.nativeElement as HTMLElement).querySelectorAll('.mat-mdc-tab'),
  ) as HTMLElement[];
  const tab = tabs.find((t) => t.textContent?.trim() === label);
  expect(tab).toBeTruthy();
  tab!.click();
  fixture.detectChanges();
}

describe('QuotesDetailComponent', () => {
  let fixture: ComponentFixture<QuotesDetailComponent>;
  let component: QuotesDetailComponent;
  let router: Router;
  let getByIdSpy: ReturnType<typeof vi.fn>;
  let calculateSpy: ReturnType<typeof vi.fn>;
  let submitSpy: ReturnType<typeof vi.fn>;
  let approveSpy: ReturnType<typeof vi.fn>;
  let rejectSpy: ReturnType<typeof vi.fn>;
  let sendSpy: ReturnType<typeof vi.fn>;
  let acceptSpy: ReturnType<typeof vi.fn>;
  let expireSpy: ReturnType<typeof vi.fn>;
  let cancelSpy: ReturnType<typeof vi.fn>;
  let cloneQuoteSpy: ReturnType<typeof vi.fn>;
  let deleteSpy: ReturnType<typeof vi.fn>;
  let updateSpy: ReturnType<typeof vi.fn>;
  let listDocumentsSpy: ReturnType<typeof vi.fn>;
  let addLineItemSpy: ReturnType<typeof vi.fn>;
  let updateLineItemSpy: ReturnType<typeof vi.fn>;
  let removeLineItemSpy: ReturnType<typeof vi.fn>;
  let bulkRemoveLineItemsSpy: ReturnType<typeof vi.fn>;
  let dialogOpen: ReturnType<typeof vi.fn>;
  let notificationSuccessSpy: ReturnType<typeof vi.fn>;
  let clipboardCopySpy: ReturnType<typeof vi.fn>;
  let liveAnnouncerSpy: ReturnType<typeof vi.fn>;

  const selectedQuote = signal<QuoteDto | null>(null);
  const loading = signal(false);
  const error = signal<string | null>(null);
  const missingQuoteId = signal<number | null>(null);

  beforeEach(async () => {
    missingQuoteId.set(null);
    getByIdSpy = vi.fn((id: number) => {
      const match = MOCK_QUOTES.find((q) => q.id === id);
      selectedQuote.set(match ? toQuoteDto(match) : null);
      if (!match) {
        error.set('Quote not found');
      }
    });
    calculateSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        totalAmount: 99999,
      }),
    );
    submitSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        status: 'PENDING_APPROVAL',
        approvalState: 'PENDING',
        approvalTier: 'DEAL_DESK',
      }),
    );
    approveSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[1]),
        status: 'APPROVED',
      }),
    );
    rejectSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[1]),
        status: 'REJECTED',
      }),
    );
    sendSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[3]),
        status: 'SENT',
      }),
    );
    acceptSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[4]),
        status: 'ACCEPTED',
      }),
    );
    expireSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[4]),
        status: 'EXPIRED',
      }),
    );
    cancelSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        status: 'CANCELLED',
      }),
    );
    cloneQuoteSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        id: 99,
        name: 'Acme CRM Seat Rollout (Copy)',
        status: 'DRAFT',
        lineItems: toQuoteDto(MOCK_QUOTES[0]).lineItems,
      }),
    );
    deleteSpy = vi.fn(() => of(undefined));
    updateSpy = vi.fn(() =>
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        name: 'Header updated',
      }),
    );
    listDocumentsSpy = vi.fn(() => of([]));
    addLineItemSpy = vi.fn(() =>
      of({
        id: 50,
        uuid: 'li-new',
        productExternalId: 'prod-x',
        quantity: 1,
        sortOrder: 0,
        createdAt: '2026-08-30T12:00:00Z',
        updatedAt: '2026-08-30T12:00:00Z',
      }),
    );
    updateLineItemSpy = vi.fn(() =>
      of({
        id: 1,
        uuid: 'li-1-0',
        productExternalId: 'prod-0',
        productName: 'Updated name',
        quantity: 3,
        listPrice: 250,
        sortOrder: 0,
        createdAt: '2026-08-01T10:00:00Z',
        updatedAt: '2026-08-30T12:00:00Z',
      } satisfies QuoteLineItemDto),
    );
    removeLineItemSpy = vi.fn(() => of(undefined));
    bulkRemoveLineItemsSpy = vi.fn(() => of(undefined));
    dialogOpen = vi.fn(() => ({
      afterClosed: () => of(true),
    }));
    notificationSuccessSpy = vi.fn();
    clipboardCopySpy = vi.fn(() => true);
    liveAnnouncerSpy = vi.fn(() => Promise.resolve());
    selectedQuote.set(null);
    loading.set(false);
    error.set(null);

    const serviceMock = {
      selectedQuote,
      loading,
      error,
      missingQuoteId,
      getById: getByIdSpy,
      calculate: calculateSpy,
      submit: submitSpy,
      approve: approveSpy,
      reject: rejectSpy,
      send: sendSpy,
      accept: acceptSpy,
      expire: expireSpy,
      cancel: cancelSpy,
      cloneQuote: cloneQuoteSpy,
      delete: deleteSpy,
      update: updateSpy,
      listDocuments: listDocumentsSpy,
      generateDocuments: vi.fn(() => of(null)),
      downloadDocument: vi.fn(() => of(new Blob())),
      addLineItem: addLineItemSpy,
      updateLineItem: updateLineItemSpy,
      removeLineItem: removeLineItemSpy,
      bulkRemoveLineItems: bulkRemoveLineItemsSpy,
      expandRampSchedule: vi.fn(() => of([])),
    };

    await TestBed.configureTestingModule({
      imports: [QuotesDetailComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: QuoteService, useValue: serviceMock },
        { provide: MatDialog, useValue: { open: dialogOpen } },
        {
          provide: NotificationService,
          useValue: {
            success: notificationSuccessSpy,
            error: vi.fn(),
            info: vi.fn(),
            warning: vi.fn(),
            dismiss: vi.fn(),
          },
        },
        { provide: Clipboard, useValue: { copy: clipboardCopySpy } },
        { provide: LiveAnnouncer, useValue: { announce: liveAnnouncerSpy } },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(QuotesDetailComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('id', '1');
    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('loads quote via QuoteService.getById on init', () => {
    expect(getByIdSpy).toHaveBeenCalledWith(1);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Acme CRM Seat Rollout');
    expect(compiled.textContent).toContain('Q-2026-0001');
    // Quote details (customer) live under the Pricing tab (UI-CRM-SLDS Phase 4).
    selectTab(fixture, 'Pricing');
    expect(fixture.nativeElement.textContent).toContain('cust-acme');
  });

  it('refreshAfterPrimaryChange reloads the displayed quote via getById', () => {
    getByIdSpy.mockClear();
    component.refreshAfterPrimaryChange();
    expect(getByIdSpy).toHaveBeenCalledWith(1);
  });

  it('records accept and dismiss on the tier advisory without submitting', () => {
    localStorage.clear();
    component.tierSuggestion.set({
      status: 'READY',
      suggestion: {
        value: 'SALES_VP',
        confidence: 0.85,
        probabilities: { SALES_VP: 0.85 },
        rubricVersion: 'uat',
        model: 'Fixture',
        advisory: true,
        computedAt: '2026-11-23T18:00:00Z',
      },
    });
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    const panel = () => host.querySelector('app-agent-panel');
    const button = (name: string) => Array.from(panel()?.querySelectorAll('button') ?? [])
      .find(item => item.textContent?.trim() === name);
    const notification = TestBed.inject(NotificationService);
    const audit = TestBed.inject(DecisionAuditService);
    expect.soft(host.querySelector('[data-testid="advisory-chip"]')?.textContent).toContain('85%');

    button('Accept')?.click();
    fixture.detectChanges();
    expect.soft(notification.info).toHaveBeenCalledWith('Decision recorded (nothing submitted)');
    expect.soft(audit.entries().slice(-1)[0]).toMatchObject({ recordType: 'QUOTE', area: 'approval-tier', outcome: 'ACCEPTED' });
    expect.soft(component.tierSuggestion()?.status).toBe('READY');
    expect.soft(submitSpy).not.toHaveBeenCalled();
    expect.soft(panel()?.querySelector('[data-testid="advisory-recorded"]')?.textContent)
      .toContain('You accepted this advisory');
    expect.soft(host.querySelector('[data-testid="advisory-chip"]')?.textContent).toContain('Accepted');

    component.tierSuggestion.set({ ...component.tierSuggestion()!, suggestion: {
      ...component.tierSuggestion()!.suggestion!, computedAt: '2026-11-24T18:00:00Z' } });
    fixture.detectChanges();
    button('Dismiss')?.click();
    fixture.detectChanges();
    expect.soft(audit.entries().slice(-1)[0]?.outcome).toBe('DISMISSED');
    expect(component.tierSuggestion()).toBeNull();
    expect(host.querySelector('app-agent-panel [aria-label="Evidence"]')).toBeNull();
  });

  it('lists line items from quote.lineItems', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('prod-0');
    expect(compiled.textContent).toContain('Product 0');
    expect(compiled.textContent).toContain('prod-1');
  });

  it('names the loading progressbar while QuoteService.loading', () => {
    selectedQuote.set(null);
    loading.set(true);
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('mat-spinner[role="progressbar"]')
      ?.getAttribute('aria-label')).toBe('Loading quote details');
  });

  it('shows error banner and retry calls getById again', () => {
    selectedQuote.set(null);
    error.set('Network failure');
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Network failure');

    getByIdSpy.mockClear();
    component.retry();
    expect(getByIdSpy).toHaveBeenCalledWith(1);
  });

  it('shows empty state when quote is missing after load', () => {
    selectedQuote.set(null);
    error.set(null);
    loading.set(false);
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('Quote not found');
  });

  it('shows the dedicated missing quote and Back control after a native detail 404', () => {
    selectedQuote.set(null);
    loading.set(false);
    error.set('Missing quote [RESOURCE_NOT_FOUND]');
    missingQuoteId.set(1);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const missing = host.querySelector('app-empty-state');
    expect(missing?.textContent ?? '').toContain('Quote not found');
    expect(host.querySelector('[role="alert"]')).toBeNull();
    missing?.querySelector('button')?.click();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes']);
  });

  it('navigates back to quotes list', () => {
    component.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes']);
  });

  it('enables Calculate and Submit for DRAFT and calls QuoteService', () => {
    expect(component.canCalculate()).toBe(true);
    expect(component.canSubmit()).toBe(true);

    component.onCalculate();
    expect(calculateSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.totalAmount).toBe(99999);

    component.onSubmit();
    expect(submitSpy).toHaveBeenCalledWith(1, 0);
    expect(selectedQuote()?.status).toBe('PENDING_APPROVAL');
    expect(selectedQuote()?.approvalTier).toBe('DEAL_DESK');
  });

  it('DRG-1004 passes quote expectedVersion (and no client tier) when submitting for approval from quote detail', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'DRAFT', version: 5 });
    submitSpy.mockReturnValueOnce(
      of({
        ...toQuoteDto(MOCK_QUOTES[0]),
        status: 'PENDING_APPROVAL',
        approvalState: 'PENDING',
        approvalTier: 'SALES_VP',
        version: 6,
      }),
    );
    fixture.detectChanges();

    component.onSubmit();

    expect(submitSpy).toHaveBeenCalledWith(1, 5);
    expect(selectedQuote()?.status).toBe('PENDING_APPROVAL');
    expect(selectedQuote()?.approvalTier).toBe('SALES_VP');
    expect(selectedQuote()?.version).toBe(6);
  });

  it('prompts before Submit while a confident tier advisory is undecided, and never blocks', () => {
    localStorage.clear();
    component.tierSuggestion.set({
      status: 'READY',
      suggestion: {
        value: 'SALES_VP', confidence: 0.85, probabilities: { SALES_VP: 0.85 }, rubricVersion: 'uat',
        model: 'Fixture', advisory: true, computedAt: '2026-12-05T18:00:00Z',
      },
    });
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    component.onSubmit();
    fixture.detectChanges();
    expect.soft(submitSpy).not.toHaveBeenCalled();
    const prompt = host.querySelector('[data-testid="advisory-prompt"]');
    expect.soft(prompt?.textContent).toContain('85% confidence');
    const submitAnyway = Array.from(prompt?.querySelectorAll('button') ?? [])
      .find((b) => b.textContent?.trim() === 'Submit anyway');
    submitAnyway?.click();
    fixture.detectChanges();
    expect.soft(submitSpy).toHaveBeenCalledWith(1, 0);
    expect(host.querySelector('[data-testid="advisory-prompt"]')).toBeNull();
  });

  it('does not prompt before Submit for a low-confidence tier advisory', () => {
    localStorage.clear();
    const suggestion = {
      value: 'SALES_VP', confidence: 0.4, probabilities: { SALES_VP: 0.4 }, rubricVersion: 'uat',
      model: 'Fixture', advisory: true as const, computedAt: '2026-12-05T19:00:00Z',
    };
    component.tierSuggestion.set({ status: 'READY', suggestion });
    component.onSubmit();
    expect(submitSpy).toHaveBeenCalledTimes(1);
  });

  it('disables Calculate/Submit for non-editable status', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1])); // IN_REVIEW
    fixture.detectChanges();

    expect(component.canCalculate()).toBe(false);
    expect(component.canSubmit()).toBe(false);
    expect(component.canEditLines()).toBe(false);

    component.onCalculate();
    component.onSubmit();
    expect(calculateSpy).not.toHaveBeenCalled();
    expect(submitSpy).not.toHaveBeenCalled();
  });

  it('names the server governing period and pending approval instead of a blended discount', () => {
    selectedQuote.set({
      ...toQuoteDto(MOCK_QUOTES[0]),
      approvalTier: 'SALES_VP',
      approvalState: 'PENDING',
      rampGovernance: {
        governingLineItemId: 1,
        governingPeriod: 1,
        discountPercent: 32,
        reasons: ['Period 1 exceeds the 25% discount threshold.'],
      },
    });
    fixture.detectChanges();
    const banner = fixture.nativeElement.querySelector('[data-testid="ramp-governance-banner"]') as HTMLElement;
    expect(banner.textContent).toContain('Governing period: 1');
    expect(banner.textContent).toContain('Product 0');
    expect(banner.textContent).toContain('Discount: 32%');
    expect(banner.textContent).toContain('Period 1 exceeds the 25% discount threshold.');
    expect(banner.textContent).toContain('Use the current request in Approvals');
    expect(banner.textContent).not.toContain('14%');
  });

  it('shows the server step-down reason without inventing a margin decision', () => {
    selectedQuote.set({
      ...toQuoteDto(MOCK_QUOTES[0]),
      rampGovernance: { governingPeriod: 2, stepDown: true, reasons: ['Quantity decreases from 150 to 100.'] },
    });
    fixture.detectChanges();
    const banner = fixture.nativeElement.querySelector('[data-testid="ramp-governance-banner"]') as HTMLElement;
    expect(banner.textContent).toContain('A decrease in quantity or unit price requires approval');
    expect(banner.textContent).toContain('Quantity decreases from 150 to 100.');
    expect(banner.textContent).not.toContain('margin');
  });

  it('blocks submit, send and accept while stale and hides the previous governing policy', () => {
    for (const status of ['DRAFT', 'APPROVED', 'SENT'] as const) {
      selectedQuote.set({
        ...toQuoteDto(MOCK_QUOTES[0]), status, rampScheduleStale: true,
        rampGovernance: { governingPeriod: 1, discountPercent: 32 },
      });
      fixture.detectChanges();
      expect(component.canSubmit()).toBe(false);
      expect(component.canSend()).toBe(false);
      expect(component.canAccept()).toBe(false);
      component.onSubmit();
      component.onSend();
      component.onAccept();
      expect(fixture.nativeElement.querySelector('[data-testid="ramp-stale-banner"]')).toBeTruthy();
      expect(fixture.nativeElement.querySelector('[data-testid="ramp-governance-banner"]')).toBeNull();
    }
    expect(submitSpy).not.toHaveBeenCalled();
    expect(sendSpy).not.toHaveBeenCalled();
    expect(acceptSpy).not.toHaveBeenCalled();
  });

  it('keeps Calculate available to repair stale pricing and re-enables submit after a fresh result', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), rampScheduleStale: true });
    calculateSpy.mockReturnValue(of({ ...toQuoteDto(MOCK_QUOTES[0]), rampScheduleStale: false }));
    expect(component.canCalculate()).toBe(true);
    expect(component.canSubmit()).toBe(false);
    component.onCalculate();
    expect(calculateSpy).toHaveBeenCalledWith(1);
    expect(component.canSubmit()).toBe(true);
  });

  it('blocks send and accept on pending or rejected ramp approval until the current request is approved', () => {
    for (const approvalState of ['PENDING', 'REJECTED'] as const) {
      selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'APPROVED', approvalState, rampGovernance: { governingPeriod: 1 } });
      expect(component.canSend()).toBe(false);
      component.onSend();
      selectedQuote.update((quote) => quote ? { ...quote, status: 'SENT' } : quote);
      expect(component.canAccept()).toBe(false);
      component.onAccept();
    }
    expect(sendSpy).not.toHaveBeenCalled();
    expect(acceptSpy).not.toHaveBeenCalled();
    selectedQuote.update((quote) => quote ? { ...quote, approvalState: 'APPROVED' } : quote);
    expect(component.canAccept()).toBe(true);
  });

  it('allows a fresh draft ramp to submit for its pending approval', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'DRAFT', approvalState: 'PENDING', rampGovernance: { governingPeriod: 1 } });
    expect(component.canSubmit()).toBe(true);
    component.onSubmit();
    expect(submitSpy).toHaveBeenCalledWith(1, 0);
  });

  it('allows a bound pending ramp edit, then reprices the stale draft returned by the server', () => {
    const quote = toQuoteDto(MOCK_QUOTES[0]);
    const line = quote.lineItems?.[0];
    if (!line) { throw new Error('Expected a quote fixture line'); }
    const rampLine: QuoteLineItemDto = { ...line, lineItemType: 'SUBSCRIPTION', billingFrequency: 'MONTHLY',
      schedule: { steps: [{ sequence: 1, startMonth: 1, months: quote.durationInMonths, quantity: 50, priceBasis: 'ABSOLUTE', unitPrice: 40 }] },
    };
    selectedQuote.set({ ...quote, status: 'PENDING_APPROVAL', approvalState: 'PENDING', lineItems: [rampLine],
      rampGovernance: { governingLineItemId: line.id, governingPeriod: 1, discountPercent: 32 },
    });
    fixture.detectChanges();
    expect(component.canEditLines()).toBe(true);
    expect(component.canCalculate()).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('Editing this ramp retires its current approval');
    getByIdSpy.mockImplementation(() => selectedQuote.set({ ...quote, status: 'DRAFT', rampScheduleStale: true, lineItems: [rampLine] }));
    component.startLineEdit(rampLine);
    component.editForm.controls.productName.setValue('Changed pending offer');
    component.onSaveLineEdit(rampLine);
    expect(updateLineItemSpy).toHaveBeenCalledWith(1, line.id, expect.objectContaining({ schedule: rampLine.schedule, billingFrequency: 'MONTHLY' }));
    expect(component.canCalculate()).toBe(true);
    expect(component.canSubmit()).toBe(false);
    calculateSpy.mockReturnValue(of({ ...quote, status: 'DRAFT', rampScheduleStale: false, lineItems: [rampLine] }));
    component.onCalculate();
    expect(calculateSpy).toHaveBeenCalledWith(1);
    expect(component.canSubmit()).toBe(true);
  });

  it('keeps flat pending approvals and unbound old ramp payloads locked', () => {
    const quote = toQuoteDto(MOCK_QUOTES[0]);
    selectedQuote.set({ ...quote, status: 'PENDING_APPROVAL', approvalState: 'PENDING' });
    expect(component.canEditLines()).toBe(false);
    expect(component.canCalculate()).toBe(false);
    selectedQuote.update((value) => value ? { ...value, rampGovernance: { governingPeriod: 1 } } : value);
    expect(component.canEditLines()).toBe(false); // A policy object alone is not a persisted ramp.
  });

  it('detects a term mismatch in an older payload without a stale flag', () => {
    const quote = toQuoteDto(MOCK_QUOTES[0]);
    const line = quote.lineItems?.[0];
    if (!line) { throw new Error('Expected a quote fixture line'); }
    selectedQuote.set({
      ...quote, durationInMonths: 24,
      lineItems: [{ ...line, lineItemType: 'SUBSCRIPTION', billingFrequency: 'MONTHLY',
        schedule: { steps: [{ sequence: 1, startMonth: 1, months: 36, quantity: 50, priceBasis: 'ABSOLUTE', unitPrice: 40 }] },
      }],
    });
    fixture.detectChanges();
    expect(component.canSubmit()).toBe(false);
    expect(fixture.nativeElement.querySelector('[data-testid="ramp-stale-banner"]').textContent).toContain('24-month quote term');
  });

  it('leaves flat and older quote payloads without a ramp policy banner', () => {
    fixture.detectChanges();
    expect(component.canSubmit()).toBe(true);
    expect(fixture.nativeElement.querySelector('[data-testid="ramp-governance-banner"]')).toBeNull();
    expect(fixture.nativeElement.querySelector('[data-testid="ramp-stale-banner"]')).toBeNull();
  });

  it('keeps accepted quotes immutable including Calculate', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'ACCEPTED' });
    expect(component.canEditLines()).toBe(false);
    component.onCalculate();
    expect(calculateSpy).not.toHaveBeenCalled();
  });

  it('explains approval supersession and stale schedule errors with recovery steps', () => {
    submitSpy.mockReturnValue(throwError(() => ({ error: { errorCode: 'APPROVAL_SUPERSEDED', message: 'Superseded' } })));
    component.onSubmit();
    expect(component.actionError()).toContain('use the current request in Approvals');
    submitSpy.mockReturnValue(throwError(() => ({ error: { errorCode: 'RAMP_SCHEDULE_STALE', message: 'Stale' } })));
    component.onSubmit();
    expect(component.actionError()).toContain('save, and Calculate');
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'SENT' });
    acceptSpy.mockReturnValue(throwError(() => ({ error: { errorCode: 'RAMP_APPROVAL_REQUIRED', message: 'Approval required' } })));
    component.onAccept();
    expect(component.actionError()).toContain('resolve the current request in Approvals');
  });

  it('enables Approve/Reject for IN_REVIEW only; PENDING_APPROVAL is decided in the approvals inbox', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1])); // IN_REVIEW
    fixture.detectChanges();
    expect(component.canApproveReject()).toBe(true);

    component.onApprove();
    // Route input id stays "1"; actions use route id, not mock quote.id.
    expect(approveSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.status).toBe('APPROVED');

    selectedQuote.set(toQuoteDto(MOCK_QUOTES[2])); // PENDING_APPROVAL
    fixture.detectChanges();
    expect(component.canApproveReject()).toBe(false);
  });

  it('rejects with an optional reason from the reject dialog, not window.prompt (H-CPQ-Q-005)', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1]));
    fixture.detectChanges();
    const prompt = vi.spyOn(window, 'prompt');
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of({ reason: 'No budget' }) });

    component.onReject();
    expect(dialogOpen).toHaveBeenCalledWith(QuoteRejectDialogComponent, expect.anything());
    expect(prompt).not.toHaveBeenCalled();
    expect(rejectSpy).toHaveBeenCalledWith(1, 'No budget');
    expect(selectedQuote()?.status).toBe('REJECTED');
  });

  it('rejects without a reason when the dialog reason is left empty', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1]));
    fixture.detectChanges();
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of({ reason: '' }) });

    component.onReject();
    expect(rejectSpy).toHaveBeenCalledWith(1, undefined);
  });

  it('cancels reject when the dialog is dismissed', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1]));
    fixture.detectChanges();
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of(undefined) });

    component.onReject();
    expect(rejectSpy).not.toHaveBeenCalled();
  });

  it('enables Send only for APPROVED', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[3])); // APPROVED
    fixture.detectChanges();
    expect(component.canSend()).toBe(true);
    expect(component.canApproveReject()).toBe(false);
    expect(component.canAccept()).toBe(false);

    component.onSend();
    expect(sendSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.status).toBe('SENT');
  });

  it('enables Accept only for SENT', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[4])); // SENT
    fixture.detectChanges();
    expect(component.canAccept()).toBe(true);
    expect(component.canSend()).toBe(false);

    component.onAccept();
    expect(acceptSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.status).toBe('ACCEPTED');
  });

  it('does not call approve/send/accept when status gates fail', () => {
    // DRAFT (id 1)
    component.onApprove();
    component.onSend();
    component.onAccept();
    expect(approveSpy).not.toHaveBeenCalled();
    expect(sendSpy).not.toHaveBeenCalled();
    expect(acceptSpy).not.toHaveBeenCalled();
  });

  it('adds a line item when editable and re-prices the quote', () => {
    getByIdSpy.mockClear();
    component.lineForm.setValue({
      productExternalId: 'prod-x',
      productName: 'Extra Seat',
      listPrice: 100,
      quantity: 2,
      notes: 'addon',
    });
    component.onAddLineItem();

    expect(addLineItemSpy).toHaveBeenCalledWith(1, {
      productExternalId: 'prod-x',
      productName: 'Extra Seat',
      listPrice: 100,
      quantity: 2,
      notes: 'addon',
    });
    expect(calculateSpy).toHaveBeenCalledWith(1);
  });

  it.each([
    { productExternalId: '   ', quantity: 2, control: 'productExternalId', error: 'required' },
    { productExternalId: 'prod-owned', quantity: 2.5, control: 'quantity', error: 'wholeNumber' },
  ] as const)('keeps invalid $control out of Add line requests', ({ productExternalId, quantity, control, error }) => {
    component.lineForm.patchValue({ productExternalId, listPrice: 10, quantity });
    component.onAddLineItem();

    expect(component.lineForm.controls[control].hasError(error)).toBe(true);
    expect(addLineItemSpy).not.toHaveBeenCalled();
  });

  it('keeps the optional quantity default and trims a valid Product external ID', () => {
    component.lineForm.patchValue({ productExternalId: '  prod-owned  ', listPrice: 10, quantity: null });
    component.onAddLineItem();

    expect(addLineItemSpy).toHaveBeenCalledWith(1, { productExternalId: 'prod-owned', listPrice: 10, quantity: 1 });
  });

  it('omits blank productName/notes on add', () => {
    component.lineForm.setValue({
      productExternalId: 'prod-y',
      productName: '  ',
      listPrice: 50,
      quantity: 1,
      notes: '',
    });
    component.onAddLineItem();

    expect(addLineItemSpy).toHaveBeenCalledWith(1, {
      productExternalId: 'prod-y',
      listPrice: 50,
      quantity: 1,
    });
  });

  it('embeds the ramp editor and does not show a governing-period banner', () => {
    // The ramp editor lives under the Pricing tab (UI-CRM-SLDS Phase 4).
    selectTab(fixture, 'Pricing');
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('cpq-quote-ramp-editor')).toBeTruthy();
    expect(compiled.textContent).not.toContain('Governing period');
    expect(compiled.textContent).not.toContain('governing period');
  });

  it('keeps an existing ramp schedule when a line is edited', () => {
    const line = selectedQuote()!.lineItems![0];
    line.lineItemType = 'SUBSCRIPTION';
    line.billingFrequency = 'MONTHLY';
    line.productType = 'NAMED_SEAT';
    line.unitOfMeasure = 'seat';
    line.notes = 'Keep the negotiated commitment';
    line.schedule = {
      steps: [
        {
          sequence: 1,
          startMonth: 1,
          months: 12,
          quantity: 1,
          priceBasis: 'ABSOLUTE',
          unitPrice: 40,
        },
      ],
    };
    component.startLineEdit(line);
    component.editForm.setValue({
      productName: 'Updated name',
      listPrice: 250,
      quantity: 3,
    });
    component.onSaveLineEdit(line);

    expect(updateLineItemSpy).toHaveBeenCalledWith(1, line.id, {
      productExternalId: line.productExternalId,
      productName: 'Updated name',
      listPrice: 250,
      quantity: 3,
      schedule: line.schedule,
      lineItemType: 'SUBSCRIPTION',
      billingFrequency: 'MONTHLY',
      productType: 'NAMED_SEAT',
      unitOfMeasure: 'seat',
      notes: 'Keep the negotiated commitment',
      sortOrder: line.sortOrder,
    });
  });

  it('updates a line item via updateLineItem and re-prices', () => {
    getByIdSpy.mockClear();
    const line = selectedQuote()!.lineItems![0];
    component.startLineEdit(line);
    component.editForm.setValue({
      productName: 'Updated name',
      listPrice: 250,
      quantity: 3,
    });
    component.onSaveLineEdit(line);

    expect(updateLineItemSpy).toHaveBeenCalledWith(1, line.id, {
      productExternalId: line.productExternalId,
      productName: 'Updated name',
      listPrice: 250,
      quantity: 3,
      sortOrder: line.sortOrder,
    });
    expect(calculateSpy).toHaveBeenCalledWith(1);
    expect(component.editingLineId()).toBeNull();
  });

  it('freezes the inline draft during a native save and unlocks it on error', () => {
    const quote = selectedQuote()!;
    const line = quote.lineItems![0];
    const pending = new Subject<QuoteLineItemDto>();
    updateLineItemSpy.mockReturnValueOnce(pending);
    component.startLineEdit(line);
    const draft = { productName: 'Saved draft line', listPrice: 175, quantity: 3 };
    component.editForm.setValue(draft);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    const fields = Array.from(host.querySelectorAll<HTMLInputElement>('[data-testid="quote-lines-table"] .edit-field input'));
    expect(fields).toHaveLength(3);
    expect(fields.map((field) => field.readOnly)).toEqual([false, false, false]);

    component.onSaveLineEdit(line);
    fixture.detectChanges();

    expect(component.actionBusy()).toBe(true);
    expect(fields.map((field) => field.readOnly)).toEqual([true, true, true]);
    expect(component.editForm.getRawValue()).toEqual(draft);
    expect(component.editForm.enabled).toBe(true);

    pending.error({ status: 503, error: { message: 'Temporary unavailable' } });
    fixture.detectChanges();

    expect(component.actionBusy()).toBe(false);
    expect(fields.map((field) => field.readOnly)).toEqual([false, false, false]);
    expect(component.editingLineId()).toBe(line.id);
    expect(component.editForm.getRawValue()).toEqual(draft);
  });

  it('removes a line item via removeLineItem and re-prices', () => {
    getByIdSpy.mockClear();
    const line = selectedQuote()!.lineItems![0];
    component.onRemoveLineItem(line);

    expect(removeLineItemSpy).toHaveBeenCalledWith(1, line.id);
    expect(calculateSpy).toHaveBeenCalledWith(1);
  });

  describe('DRG-449 waterfall per line and automatic re-pricing', () => {
    it('shows list, discount, net and margin for each line', () => {
      const quote = toQuoteDto(MOCK_QUOTES[0]);
      const [first, second] = quote.lineItems!;
      selectedQuote.set({
        ...quote,
        lineItems: [
          { ...first, listPrice: 100, discountAmount: 12.5, netPrice: 87.5, marginFraction: 0.352 },
          { ...second, listPrice: 50, discountAmount: 0, netPrice: 50 },
        ],
      });
      fixture.detectChanges();

      const table = (fixture.nativeElement as HTMLElement).querySelector('[data-testid="quote-lines-table"]')!;
      const headers = Array.from(table.querySelectorAll('[role="columnheader"]')).map((h) => h.textContent?.trim());
      expect(headers).toEqual(expect.arrayContaining(['List price', 'Discount', 'Net', 'Margin']));
      const rows = Array.from(table.querySelectorAll('.line-row:not(.line-head)')) as HTMLElement[];
      expect(rows[0].querySelector('[data-testid="line-discount"]')?.textContent).toContain('12.50');
      expect(rows[0].querySelector('[data-testid="line-margin"]')?.textContent?.trim()).toBe('35.2%');
      // No margin from pricing (placeholder source or missing cost) is shown as unknown, never as 0%.
      expect(rows[1].querySelector('[data-testid="line-margin"]')?.textContent?.trim()).toBe('—');
    });

    it('shows server unit, extended, revision, and reason on the pricing waterfall', () => {
      const quote = toQuoteDto(MOCK_QUOTES[0]);
      const line = quote.lineItems![0];
      selectedQuote.set({
        ...quote,
        currency: 'USD',
        lineItems: [
          {
            ...line,
            productName: 'Named seats',
            quantity: 500,
            listPrice: 100,
            unitPrice: 88,
            extendedAmount: 44000,
            pricingRevision: '4',
            pricingReason: 'DISC_VOLUME_NAMED_SEAT',
          },
        ],
      });
      fixture.detectChanges();
      selectTab(fixture, 'Pricing');

      const waterfall = (fixture.nativeElement as HTMLElement).querySelector(
        '[data-testid="quote-waterfall-line-1"]',
      );
      expect(waterfall?.querySelector('[data-testid="waterfall-unit"]')?.textContent).toContain('88.00');
      expect(waterfall?.querySelector('[data-testid="waterfall-extended"]')?.textContent).toContain('44,000.00');
      expect(waterfall?.querySelector('[data-testid="waterfall-revision"]')?.textContent?.trim()).toBe('4');
      expect(waterfall?.querySelector('[data-testid="waterfall-reason"]')?.textContent?.trim()).toBe(
        'DISC_VOLUME_NAMED_SEAT',
      );
    });

    it('re-prices automatically after a flat line change and shows the server result', () => {
      getByIdSpy.mockClear();
      component.lineForm.setValue({ productExternalId: 'prod-x', productName: '', listPrice: 10, quantity: 1, notes: '' });
      component.onAddLineItem();

      expect(calculateSpy).toHaveBeenCalledExactlyOnceWith(1);
      expect(getByIdSpy).not.toHaveBeenCalled();
      expect(component.quote()?.totalAmount).toBe(99999);
      expect(component.actionBusy()).toBe(false);
    });

    it('does not auto-reprice a ramp quote: its schedule is checked and calculated by the seller', () => {
      const quote = toQuoteDto(MOCK_QUOTES[0]);
      const line = quote.lineItems![0];
      selectedQuote.set({ ...quote, lineItems: [{ ...line, lineItemType: 'SUBSCRIPTION', billingFrequency: 'MONTHLY',
        schedule: { steps: [{ sequence: 1, startMonth: 1, months: quote.durationInMonths, quantity: 1,
          priceBasis: 'ABSOLUTE', unitPrice: 40 }] } }] });
      fixture.detectChanges();
      getByIdSpy.mockClear();

      component.onRemoveLineItem(component.lineItems()[0]);

      expect(calculateSpy).not.toHaveBeenCalled();
      expect(getByIdSpy).toHaveBeenCalledWith(1);
    });

    it('keeps the line change and explains when automatic re-pricing fails', () => {
      calculateSpy.mockReturnValue(throwError(() => ({ error: { message: 'Pricing service unavailable' } })));
      getByIdSpy.mockClear();
      const line = selectedQuote()!.lineItems![0];

      component.onRemoveLineItem(line);

      expect(removeLineItemSpy).toHaveBeenCalledWith(1, line.id);
      expect(getByIdSpy).toHaveBeenCalledWith(1);
      expect(component.actionBusy()).toBe(false);
      expect(component.actionError()).toContain('automatic re-pricing failed');
      expect(component.actionError()).toContain('Pricing service unavailable');
    });

    it('refreshes the edited line row immediately even when automatic re-pricing fails', () => {
      calculateSpy.mockReturnValue(
        throwError(() => ({
          error: {
            message: 'Customer with external ID: CUST-GOLD-001',
            errorCode: 'PRICING_EXECUTION_FAILED',
          },
        })),
      );
      // Simulate an in-flight background getById refresh that has not yet returned.
      getByIdSpy.mockClear();
      getByIdSpy.mockImplementation(() => undefined);
      const line = selectedQuote()?.lineItems?.[0];
      if (!line) {
        throw new Error('Expected a quote fixture line');
      }
      component.startLineEdit(line);
      component.editForm.setValue({
        productName: 'Updated name',
        listPrice: 250,
        quantity: 3,
      });

      component.onSaveLineEdit(line);
      fixture.detectChanges();

      expect(updateLineItemSpy).toHaveBeenCalledWith(1, line.id, {
        productExternalId: line.productExternalId,
        productName: 'Updated name',
        listPrice: 250,
        quantity: 3,
        sortOrder: line.sortOrder,
      });
      expect(calculateSpy).toHaveBeenCalledWith(1);
      expect(getByIdSpy).toHaveBeenCalledWith(1);
      expect(component.editingLineId()).toBeNull();
      expect(component.actionBusy()).toBe(false);
      expect(component.actionError()).toContain('automatic re-pricing failed');
      expect(component.actionError()).toContain('PRICING_EXECUTION_FAILED');

      const firstRow = (fixture.nativeElement as HTMLElement).querySelector(
        '[data-testid="quote-lines-table"] .line-row:not(.line-head)',
      ) as HTMLElement | null;
      expect(firstRow?.textContent).toContain('Updated name');
      expect(firstRow?.textContent).toContain('3');
      expect(firstRow?.textContent).toContain('250.00');
      expect(firstRow?.textContent).not.toContain('Product 0');
    });

    it('refreshes the edited line row immediately while automatic re-pricing is still in flight', () => {
      const pendingCalculate = new Subject<QuoteDto>();
      calculateSpy.mockReturnValueOnce(pendingCalculate);
      const line = selectedQuote()?.lineItems?.[0];
      if (!line) {
        throw new Error('Expected a quote fixture line');
      }
      component.startLineEdit(line);
      component.editForm.setValue({
        productName: 'Updated name',
        listPrice: 250,
        quantity: 3,
      });

      component.onSaveLineEdit(line);
      fixture.detectChanges();

      expect(component.editingLineId()).toBeNull();
      const firstRow = (fixture.nativeElement as HTMLElement).querySelector(
        '[data-testid="quote-lines-table"] .line-row:not(.line-head)',
      ) as HTMLElement | null;
      expect(firstRow?.textContent).toContain('Updated name');
      expect(firstRow?.textContent).toContain('250.00');
      expect(firstRow?.textContent).not.toContain('Product 0');
      pendingCalculate.complete();
    });
  });

  it('does not edit or remove lines when not editable', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1]));
    fixture.detectChanges();
    const line = selectedQuote()!.lineItems![0];

    component.startLineEdit(line);
    expect(component.editingLineId()).toBeNull();

    component.onRemoveLineItem(line);
    expect(removeLineItemSpy).not.toHaveBeenCalled();
  });

  it('shows action error banner when calculate fails', () => {
    calculateSpy.mockReturnValue(
      throwError(() => ({ error: { message: 'Quote must have at least one line item' } })),
    );
    component.onCalculate();
    fixture.detectChanges();

    expect(component.actionError()).toBe('Quote must have at least one line item');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Quote must have at least one line item',
    );
  });

  it('shows action error banner when approve fails', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1]));
    fixture.detectChanges();
    approveSpy.mockReturnValue(
      throwError(() => ({ error: { message: 'Not authorized to approve' } })),
    );
    component.onApprove();
    fixture.detectChanges();

    expect(component.actionError()).toBe('Not authorized to approve');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Not authorized to approve',
    );
  });

  it('enables Expire only for SENT and confirms before expire', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[4])); // SENT
    fixture.detectChanges();
    expect(component.canExpire()).toBe(true);

    component.onExpire();
    expect(dialogOpen).toHaveBeenCalled();
    expect(expireSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.status).toBe('EXPIRED');
  });

  it('does not expire when status is not SENT', () => {
    // DRAFT
    expect(component.canExpire()).toBe(false);
    component.onExpire();
    expect(dialogOpen).not.toHaveBeenCalled();
    expect(expireSpy).not.toHaveBeenCalled();
  });

  it('skips expire when ConfirmDialog is dismissed', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[4]));
    fixture.detectChanges();
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of(false) });

    component.onExpire();
    expect(dialogOpen).toHaveBeenCalled();
    expect(expireSpy).not.toHaveBeenCalled();
  });

  it('enables Cancel when not ACCEPTED or CANCELLED and confirms', () => {
    expect(component.canCancel()).toBe(true);
    component.onCancelQuote();
    expect(dialogOpen).toHaveBeenCalled();
    expect(cancelSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()?.status).toBe('CANCELLED');
  });

  it('disables Cancel for ACCEPTED and CANCELLED', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[4]), status: 'ACCEPTED' });
    fixture.detectChanges();
    expect(component.canCancel()).toBe(false);
    component.onCancelQuote();
    expect(cancelSpy).not.toHaveBeenCalled();

    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'CANCELLED' });
    fixture.detectChanges();
    expect(component.canCancel()).toBe(false);
  });

  it('clones with ConfirmDialog, notes header and lines copied, navigates to new DRAFT', () => {
    component.onClone();
    expect(dialogOpen).toHaveBeenCalled();
    const dialogData = dialogOpen.mock.calls[0][1].data as {
      message: string;
    };
    expect(dialogData.message).toMatch(/header and line items/i);
    expect(dialogData.message).toMatch(/Calculate/i);
    expect(dialogData.message).not.toMatch(/line items are not copied/i);
    expect(dialogData.message).toMatch(/waterfall|ARR/i);
    expect(cloneQuoteSpy).toHaveBeenCalledWith(1);
    expect(router.navigate).toHaveBeenCalledWith(['/quotes', 99]);
  });

  it('skips clone when ConfirmDialog is dismissed', () => {
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of(false) });
    component.onClone();
    expect(cloneQuoteSpy).not.toHaveBeenCalled();
  });

  function openMoreMenu(): HTMLElement {
    const trigger = (fixture.nativeElement as HTMLElement).querySelector(
      '[data-testid="quote-more-actions"]',
    ) as HTMLButtonElement | null;
    expect(trigger).toBeTruthy();
    trigger!.click();
    fixture.detectChanges();
    const panel = document.querySelector('.mat-mdc-menu-panel, .mat-menu-panel') as HTMLElement | null;
    expect(panel).toBeTruthy();
    return panel!;
  }

  it('exposes Expire, Cancel quote, Clone, and Delete via More menu', () => {
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('More');
    expect(compiled.querySelector('[data-testid="quote-more-actions"]')).toBeTruthy();
    // Primaries stay outside the menu
    expect(compiled.textContent).toMatch(/\bCalculate\b/);
    expect(compiled.textContent).toMatch(/\bSubmit\b/);
    expect(compiled.textContent).toMatch(/\bSend\b/);
    expect(compiled.textContent).toMatch(/\bAccept\b/);

    const panel = openMoreMenu();
    // Icon ligature text is concatenated with labels (no word boundary before Expire/Clone/…).
    expect(panel.textContent).toContain('Expire');
    expect(panel.textContent).toContain('Cancel quote');
    expect(panel.textContent).toContain('Clone');
    expect(panel.textContent).toContain('Delete');
    expect(panel.textContent).toContain('Approve');
    expect(panel.textContent).toContain('Reject');
  });

  // Reject, Expire, Cancel quote, Clone and Delete open a dialog before anything changes; screen
  // readers announce that only when the item declares aria-haspopup="dialog". Approve acts at once.
  it('declares which More menu actions open a dialog', () => {
    const panel = openMoreMenu();
    const popups = Object.fromEntries(Array.from(panel.querySelectorAll('[mat-menu-item], .mat-mdc-menu-item'))
      .map((b) => [b.querySelector('span')?.textContent?.trim(), b.getAttribute('aria-haspopup')]));
    expect(popups).toEqual({
      Approve: null,
      Reject: 'dialog',
      Expire: 'dialog',
      'Cancel quote': 'dialog',
      Clone: 'dialog',
      Delete: 'dialog',
    });
  });

  it('renders Delete in More menu and soft-deletes via ConfirmDialog then navigates to list', () => {
    const panel = openMoreMenu();
    expect(panel.textContent).toContain('Delete');
    expect(component.canDelete()).toBe(true);

    component.onDelete();
    expect(dialogOpen).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({
        data: expect.objectContaining({
          title: 'Delete quote',
          confirmText: 'Delete',
          confirmColor: 'warn',
          message: expect.stringMatching(/Soft-delete/i),
        }),
      }),
    );
    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(selectedQuote()).toBeNull();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes']);
    expect(component.actionBusy()).toBe(false);
    expect(component.actionError()).toBeNull();
  });

  it('allows Delete for CANCELLED and EXPIRED (not only DRAFT)', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'CANCELLED' });
    fixture.detectChanges();
    expect(component.canDelete()).toBe(true);

    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[0]), status: 'EXPIRED' });
    fixture.detectChanges();
    expect(component.canDelete()).toBe(true);
  });

  it('disables Delete when status is ACCEPTED', () => {
    selectedQuote.set({ ...toQuoteDto(MOCK_QUOTES[4]), status: 'ACCEPTED' });
    fixture.detectChanges();
    expect(component.canDelete()).toBe(false);

    component.onDelete();
    expect(dialogOpen).not.toHaveBeenCalled();
    expect(deleteSpy).not.toHaveBeenCalled();
  });

  it('skips delete when ConfirmDialog is dismissed', () => {
    dialogOpen.mockReturnValueOnce({ afterClosed: () => of(false) });
    component.onDelete();
    expect(dialogOpen).toHaveBeenCalled();
    expect(deleteSpy).not.toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalledWith(['/quotes']);
  });

  it('shows QUOTE_ACCEPTED_NO_DELETE banner on delete failure and stays on detail', () => {
    deleteSpy.mockReturnValueOnce(
      throwError(() => ({
        error: {
          message: 'Cannot delete an accepted quote',
          errorCode: 'QUOTE_ACCEPTED_NO_DELETE',
        },
      })),
    );

    component.onDelete();
    fixture.detectChanges();

    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(component.actionBusy()).toBe(false);
    expect(component.actionError()).toBe(
      'Cannot delete an accepted quote [QUOTE_ACCEPTED_NO_DELETE]',
    );
    expect(router.navigate).not.toHaveBeenCalledWith(['/quotes']);
    expect(selectedQuote()?.id).toBe(1);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain(
      'Cannot delete an accepted quote [QUOTE_ACCEPTED_NO_DELETE]',
    );
  });

  it('explains pending approval delete refusal and retains the quote on detail', () => {
    selectedQuote.update((quote) => quote ? { ...quote, status: 'PENDING_APPROVAL' } : quote);
    const before = selectedQuote();
    deleteSpy.mockReturnValueOnce(throwError(() => ({
      status: 409,
      error: {
        message: 'Cannot delete a quote while approval is pending',
        errorCode: 'QUOTE_APPROVAL_PENDING',
      },
    })));

    component.onDelete();
    fixture.detectChanges();

    expect(deleteSpy).toHaveBeenCalledWith(1);
    expect(component.actionBusy()).toBe(false);
    expect(selectedQuote()).toBe(before);
    expect(router.navigate).not.toHaveBeenCalledWith(['/quotes']);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Cannot delete a quote while approval is pending [QUOTE_APPROVAL_PENDING]',
    );
  });

  it('renders documents panel, header edit, and clone note (lines copied; Calculate required)', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('cpq-quote-header-edit')).toBeTruthy();
    expect(el.textContent).toMatch(/Calculate/i);
    // Documents panel and clone note live under the Documents tab (UI-CRM-SLDS Phase 4).
    selectTab(fixture, 'Documents');
    expect(fixture.nativeElement.querySelector('cpq-quote-documents-panel')).toBeTruthy();
    expect(fixture.nativeElement.textContent).toMatch(/header and line items/i);
    expect(listDocumentsSpy).toHaveBeenCalledWith(1);
  });

  it('shows header Edit when DRAFT and hides it when not editable', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(component.canEditLines()).toBe(true);
    expect(el.querySelector('cpq-quote-header-edit')?.textContent).toMatch(/\bEdit\b/);

    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1])); // IN_REVIEW
    fixture.detectChanges();
    expect(component.canEditLines()).toBe(false);
    expect(el.querySelector('cpq-quote-header-edit')?.textContent).toMatch(
      /DRAFT or REJECTED/,
    );
    expect(el.querySelector('cpq-quote-header-edit')?.textContent).not.toMatch(
      /\bEdit\b/,
    );
  });

  // --- UI-CRM-SLDS Phase 4: CPQ sales workspace recipe ---------------------

  it('shows status and totals in the PageHeader highlights slot', async () => {
    selectedQuote.set({
      ...toQuoteDto(MOCK_QUOTES[0]),
      totalAmount: 54321,
      arr: 12345,
      currency: 'USD',
    });
    fixture.detectChanges();
    await fixture.whenStable();
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    fixture.detectChanges();

    const highlights = fixture.nativeElement.querySelector(
      '.page-header-highlights',
    ) as HTMLElement;
    expect(highlights).toBeTruthy();
    expect(highlights.textContent).toContain('Status');
    expect(highlights.textContent).toMatch(/\$54,321|54321/);
  });

  it('renders the SLDS record highlights panel with customer, status, totals and validity', async () => {
    selectedQuote.set({
      ...toQuoteDto(MOCK_QUOTES[0]),
      customerExternalId: 'cust-northwind',
      totalAmount: 54321,
      arr: 12345,
      currency: 'USD',
      validUntil: '2027-01-31',
    });
    fixture.detectChanges();
    await fixture.whenStable();
    await new Promise<void>((resolve) => setTimeout(resolve, 0));
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    const header = el.querySelector('app-page-header') as HTMLElement;
    expect(header.querySelector('.page-header--record')).toBeTruthy();
    expect(header.querySelector('.page-header-object-label')?.textContent?.trim()).toBe('Quote');
    expect(header.querySelector('.page-header-icon mat-icon')?.textContent?.trim()).toBe('request_quote');
    // Quotes use the info object tone everywhere (list view icon and record header, §5.4).
    expect(header.querySelector('.page-header-icon')?.classList).toContain('page-header-icon--info');
    const fields: Record<string, string> = {};
    header.querySelectorAll('.quote-highlights .highlight').forEach((item) => {
      const label = item.querySelector('.highlight-label')?.textContent?.trim() ?? '';
      const value = item.querySelector('.highlight-value, app-status-badge');
      fields[label] = (value?.textContent ?? '').replace(/\s+/g, ' ').trim();
    });
    expect(Object.keys(fields)).toEqual(['Quote #', 'Customer', 'Status', 'Total', 'ARR', 'Valid Until']);
    expect(fields['Customer']).toBe('cust-northwind');
    expect(fields['Total']).toMatch(/\$54,321/);
    expect(fields['Valid Until']).toBe('Jan 31, 2027');
    // e2e hook: `.quote-highlights app-status-badge` (uat/suites/quotes.mjs)
    expect(header.querySelector('.quote-highlights app-status-badge')).toBeTruthy();
  });

  it('wraps the complete stored Description inside the read-only Pricing details card', () => {
    const stored = 'Owned reference ' + 'X'.repeat(220);
    selectedQuote.set({ ...selectedQuote()!, description: stored });
    selectTab(fixture, 'Pricing');

    const host = fixture.nativeElement as HTMLElement;
    const card = Array.from(host.querySelectorAll('mat-card'))
      .find(node => node.querySelector('mat-card-title')?.textContent?.trim() === 'Quote details');
    const description = card?.querySelector<HTMLElement>('.info-item.full-width .value');

    expect(description).toBeTruthy();
    expect(description!.textContent?.trim()).toBe(stored);
    expect(getComputedStyle(description!).overflowWrap).toBe('anywhere');
  });

  it('renders the primary lifecycle actions as SLDS 2 brand buttons (§5.5)', () => {
    const el = fixture.nativeElement as HTMLElement;
    const actions = el.querySelector('app-page-header .header-actions') as HTMLElement;
    const byLabel = (label: string) =>
      Array.from(actions.querySelectorAll<HTMLButtonElement>('button')).find(
        (b) => b.textContent?.replace(/\s+/g, ' ').trim().endsWith(label),
      );
    for (const label of ['Submit', 'Send', 'Accept']) {
      const button = byLabel(label);
      expect(button?.hasAttribute('mat-flat-button')).toBe(true);
      expect(button?.hasAttribute('mat-raised-button')).toBe(false);
    }
    expect(byLabel('Calculate')?.hasAttribute('mat-stroked-button')).toBe(true);
    expect(actions.querySelector('[data-testid="quote-more-actions"]')).toBeTruthy();
  });

  it('organizes the detail body into Lines / Pricing / Documents tabs', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('mat-tab-group')).toBeTruthy();
    const tabLabels = Array.from(
      el.querySelectorAll('.mdc-tab__text-label, .mat-mdc-tab .mdc-tab__text-label'),
    ).map((n) => n.textContent?.trim());
    expect(tabLabels.some((label) => label === 'Lines')).toBe(true);
    expect(tabLabels.some((label) => label === 'Pricing')).toBe(true);
    expect(tabLabels.some((label) => label === 'Documents')).toBe(true);
  });

  it('wraps line items in a data-testid table and offers bulk select when editable', () => {
    const el = fixture.nativeElement as HTMLElement;
    const table = el.querySelector('[data-testid="quote-lines-table"]');
    expect(table).toBeTruthy();
    // DRAFT quote (id 1) is editable: bulk-select checkboxes are present.
    expect(table!.querySelectorAll('mat-checkbox').length).toBeGreaterThan(0);
  });

  it('hides the bulk-select affordance when lines are not editable', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1])); // IN_REVIEW
    fixture.detectChanges();
    const table = fixture.nativeElement.querySelector(
      '[data-testid="quote-lines-table"]',
    ) as HTMLElement;
    expect(table).toBeTruthy();
    expect(table.querySelectorAll('mat-checkbox').length).toBe(0);
  });

  it('names each native line checkbox, falling back to the product external ID', () => {
    const quote = selectedQuote();
    const [named, unnamed] = quote?.lineItems ?? [];
    if (!quote || !named || !unnamed) {
      throw new Error('Expected a quote fixture with two lines');
    }
    selectedQuote.set({ ...quote, lineItems: [named, { ...unnamed, productName: undefined }] });
    fixture.detectChanges();

    const checkboxes = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll(
      '[data-testid="quote-lines-table"] input[type="checkbox"]',
    ));
    expect(checkboxes.map((input) => input.getAttribute('aria-label'))).toEqual([
      'Select all line items',
      `Select line ${named.productName}`,
      `Select line ${unnamed.productExternalId}`,
    ]);
  });

  it('backs line selection with SelectionModel<number> and toggles single rows cleanly', () => {
    const lines = selectedQuote()!.lineItems!;
    expect(component.lineSelection).toBeInstanceOf(SelectionModel);
    expect(component.lineSelection.isMultipleSelection()).toBe(true);
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.allLinesSelected()).toBe(false);
    expect(component.someLinesSelected()).toBe(false);

    component.toggleLineSelection(lines[0]);
    fixture.detectChanges();
    expect(component.lineSelection.isSelected(lines[0].id)).toBe(true);
    expect(component.selectedLineIds().has(lines[0].id)).toBe(true);
    expect(component.selectedLineIds().size).toBe(1);
    expect(component.allLinesSelected()).toBe(false);
    expect(component.someLinesSelected()).toBe(true);

    component.toggleLineSelection(lines[0]);
    fixture.detectChanges();
    expect(component.lineSelection.isSelected(lines[0].id)).toBe(false);
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.someLinesSelected()).toBe(false);
  });

  it('removes three selected lines with the displayed quote version in one request', () => {
    selectedQuote.update((quote) => {
      const [first, second] = quote!.lineItems!;
      return { ...quote!, version: 7, lineItems: [first, second, { ...first, id: 3, uuid: 'li-1-2' }] };
    });
    getByIdSpy.mockClear();
    const lines = selectedQuote()!.lineItems!.slice(0, 3);
    expect(lines).toHaveLength(3);
    for (const line of lines) {
      component.toggleLineSelection(line);
    }

    component.onRemoveSelectedLines();

    expect(bulkRemoveLineItemsSpy).toHaveBeenCalledExactlyOnceWith(1, {
      lineItemIds: lines.map((line) => line.id),
      expectedQuoteVersion: 7,
    });
    expect(removeLineItemSpy).not.toHaveBeenCalled();
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.lineSelection.isEmpty()).toBe(true);
    expect(calculateSpy).toHaveBeenCalledExactlyOnceWith(1);
  });

  it('refreshes and clears the stale selection after a bulk version conflict', () => {
    selectedQuote.update((quote) => quote && { ...quote, version: 7 });
    getByIdSpy.mockClear();
    bulkRemoveLineItemsSpy.mockReturnValue(throwError(() => ({
      status: 409,
      error: { message: 'Quote changed; reload before editing', errorCode: 'QUOTE_VERSION_CONFLICT' },
    })));
    component.toggleLineSelection(selectedQuote()!.lineItems![0]);

    component.onRemoveSelectedLines();

    expect(getByIdSpy).toHaveBeenCalledExactlyOnceWith(1);
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.lineSelection.isEmpty()).toBe(true);
    expect(component.actionBusy()).toBe(false);
    expect(component.actionError()).toContain('QUOTE_VERSION_CONFLICT');
  });

  it('select-all sets checked/indeterminate state, deselects all, and clears on reload', () => {
    const lines = selectedQuote()!.lineItems!;
    const headerCheckbox = fixture.debugElement.query(By.directive(MatCheckbox))
      .componentInstance as MatCheckbox;

    // Partial selection -> indeterminate header checkbox
    component.toggleLineSelection(lines[0]);
    fixture.detectChanges();
    expect(component.allLinesSelected()).toBe(false);
    expect(component.someLinesSelected()).toBe(true);
    expect(headerCheckbox.checked).toBe(false);
    expect(headerCheckbox.indeterminate).toBe(true);

    // Select all -> checked, not indeterminate
    component.toggleSelectAllLines();
    fixture.detectChanges();
    expect(component.selectedLineIds().size).toBe(lines.length);
    expect(component.allLinesSelected()).toBe(true);
    expect(component.someLinesSelected()).toBe(false);
    expect(headerCheckbox.checked).toBe(true);
    expect(headerCheckbox.indeterminate).toBe(false);

    // Toggle select-all again -> deselect all
    component.toggleSelectAllLines();
    fixture.detectChanges();
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.lineSelection.isEmpty()).toBe(true);
    expect(component.allLinesSelected()).toBe(false);
    expect(component.someLinesSelected()).toBe(false);
    expect(headerCheckbox.checked).toBe(false);
    expect(headerCheckbox.indeterminate).toBe(false);

    // Reload via retry() clears selection
    component.toggleSelectAllLines();
    expect(component.selectedLineIds().size).toBe(lines.length);
    component.retry();
    fixture.detectChanges();
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.lineSelection.isEmpty()).toBe(true);
    expect(component.allLinesSelected()).toBe(false);
    expect(component.someLinesSelected()).toBe(false);

    // Reload via route id change clears selection
    component.toggleLineSelection(lines[0]);
    expect(component.selectedLineIds().size).toBe(1);
    fixture.componentRef.setInput('id', '2');
    fixture.detectChanges();
    expect(component.selectedLineIds().size).toBe(0);
    expect(component.lineSelection.isEmpty()).toBe(true);
  });

  it('does not bulk-remove when lines are not editable or none selected', () => {
    // Nothing selected on the editable DRAFT fixture.
    component.onRemoveSelectedLines();
    expect(removeLineItemSpy).not.toHaveBeenCalled();

    selectedQuote.set(toQuoteDto(MOCK_QUOTES[1])); // IN_REVIEW: not editable
    fixture.detectChanges();
    const line = selectedQuote()!.lineItems![0];
    component.toggleLineSelection(line);
    component.onRemoveSelectedLines();
    expect(removeLineItemSpy).not.toHaveBeenCalled();
  });

  it('requires at least one line before submitting a draft for approval', () => {
    const draft = selectedQuote()!;
    selectedQuote.set({ ...draft, lineItems: [] });
    fixture.detectChanges();
    const submit = fixture.nativeElement.querySelector('button[title="Add a line item before submitting"]');
    expect(submit?.disabled).toBe(true);
    component.onSubmit();
    expect(submitSpy).not.toHaveBeenCalled();

    selectedQuote.set(draft);
    fixture.detectChanges();
    expect(submit.disabled).toBe(false);
  });

  it('exposes a line-edit-invalid signal that disables Submit until the open edit is saved or cancelled', () => {
    const line = selectedQuote()!.lineItems![0];
    expect(component.canSubmit()).toBe(true);

    component.startLineEdit(line);
    component.editForm.controls.listPrice.setValue(null); // required -> invalid
    expect(component.lineEditInvalid()).toBe(true);
    expect(component.canSubmit()).toBe(false);

    component.onSubmit();
    expect(submitSpy).not.toHaveBeenCalled();

    component.cancelLineEdit();
    expect(component.lineEditInvalid()).toBe(false);
    expect(component.canSubmit()).toBe(true);
  });

  it('re-enables Submit once an open line edit becomes valid again', () => {
    const line = selectedQuote()!.lineItems![0];
    component.startLineEdit(line);
    component.editForm.controls.listPrice.setValue(null);
    expect(component.canSubmit()).toBe(false);

    component.editForm.controls.listPrice.setValue(199);
    expect(component.lineEditInvalid()).toBe(false);
    expect(component.canSubmit()).toBe(true);
  });

  it('shows a success toast after Calculate', () => {
    component.onCalculate();
    expect(calculateSpy).toHaveBeenCalledWith(1);
    expect(notificationSuccessSpy).toHaveBeenCalled();
  });

  it('shows a success toast after Submit', () => {
    component.onSubmit();
    expect(submitSpy).toHaveBeenCalledWith(1, 0);
    expect(notificationSuccessSpy).toHaveBeenCalled();
  });

  it('shows a success toast after Send', () => {
    selectedQuote.set(toQuoteDto(MOCK_QUOTES[3])); // APPROVED
    fixture.detectChanges();
    component.onSend();
    expect(sendSpy).toHaveBeenCalledWith(1);
    expect(notificationSuccessSpy).toHaveBeenCalled();
  });

  it('does not toast when Calculate fails', () => {
    calculateSpy.mockReturnValue(throwError(() => ({ error: { message: 'boom' } })));
    component.onCalculate();
    expect(notificationSuccessSpy).not.toHaveBeenCalled();
    expect(component.actionError()).toBe('boom');
  });

  // --- Angular Material CDK Phase 1.2: CopyButtonComponent -----------------

  it('renders app-copy-button for quote number and copies it to clipboard on click', () => {
    const copyBtnDebug = fixture.debugElement.query(By.directive(CopyButtonComponent));
    expect(copyBtnDebug).toBeTruthy();

    const copyBtnInstance = copyBtnDebug.componentInstance as CopyButtonComponent;
    expect(copyBtnInstance.value()).toBe('Q-2026-0001');
    expect(copyBtnInstance.label()).toBe('quote number');

    const nativeButton = (copyBtnDebug.nativeElement as HTMLElement).querySelector(
      'button',
    ) as HTMLButtonElement | null;
    expect(nativeButton).toBeTruthy();
    expect(nativeButton!.getAttribute('aria-label')).toBe('Copy quote number');

    nativeButton!.click();
    fixture.detectChanges();

    expect(clipboardCopySpy).toHaveBeenCalledWith('Q-2026-0001');
    expect(liveAnnouncerSpy).toHaveBeenCalledWith(
      'Copied quote number to clipboard',
      'polite',
    );
  });

  it('omits app-copy-button when quoteNumber is absent', () => {
    selectedQuote.set({
      ...toQuoteDto(MOCK_QUOTES[0]),
      quoteNumber: undefined,
    });
    fixture.detectChanges();

    const copyBtnDebug = fixture.debugElement.query(By.directive(CopyButtonComponent));
    expect(copyBtnDebug).toBeNull();
  });

  it('resumes the loaded quote in the guided quote wizard (DRG-706)', () => {
    const resumeBtn = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>(
      '[data-testid="resume-in-wizard"]',
    );
    expect(resumeBtn).toBeTruthy();

    resumeBtn?.click();
    expect(router.navigate).toHaveBeenCalledWith(['/quotes', 1, 'wizard']);
  });
});

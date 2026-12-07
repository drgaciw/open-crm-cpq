import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { Subject, of } from 'rxjs';
import type { QuoteDocumentDto, QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { deriveWizardState } from '../../wizard-state';
import { WizardHandoffStageComponent } from './wizard-handoff-stage.component';

function makeLine(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `SKU-${id}`,
    quantity: 2,
    sortOrder: id,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
  };
}

function makeQuote(overrides: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-2026-0042',
    name: 'Northwind Annual Subscription',
    customerExternalId: 'CUST-42',
    status: 'ACCEPTED',
    approvalState: 'APPROVED',
    durationInMonths: 12,
    currency: 'USD',
    totalAmount: 48500,
    validUntil: '2026-12-31',
    version: 6,
    lineItems: [makeLine(1), makeLine(2)],
    createdAt: '2026-12-01T09:00:00Z',
    updatedAt: '2026-12-07T18:30:00Z',
    ...overrides,
  };
}

function makeDoc(overrides: Partial<QuoteDocumentDto> = {}): QuoteDocumentDto {
  return {
    id: 700,
    uuid: 'doc-uuid-700',
    quoteId: 42,
    documentType: 'PROPOSAL',
    fileName: 'Q-2026-0042-proposal.pdf',
    contentType: 'application/pdf',
    fileSize: 128000,
    createdAt: '2026-12-07T18:31:00Z',
    ...overrides,
  };
}

interface SetupResult {
  fixture: ComponentFixture<WizardHandoffStageComponent>;
  component: WizardHandoffStageComponent;
  listDocuments: ReturnType<typeof vi.fn>;
  element: HTMLElement;
}

function setupStage(
  quote: QuoteDto = makeQuote(),
  listDocumentsImpl: ReturnType<typeof vi.fn> = vi.fn(() => of([makeDoc()])),
  busy = false,
): SetupResult {
  TestBed.configureTestingModule({
    imports: [WizardHandoffStageComponent],
    providers: [
      provideRouter([]),
      provideNoopAnimations(),
      {
        provide: QuoteService,
        useValue: {
          listDocuments: listDocumentsImpl,
        },
      },
    ],
  });

  const fixture = TestBed.createComponent(WizardHandoffStageComponent);
  fixture.componentRef.setInput('quote', quote);
  fixture.componentRef.setInput('wizardState', deriveWizardState(quote));
  fixture.componentRef.setInput('busy', busy);
  fixture.detectChanges();

  return {
    fixture,
    component: fixture.componentInstance,
    listDocuments: listDocumentsImpl,
    element: fixture.nativeElement as HTMLElement,
  };
}

describe('WizardHandoffStageComponent (DRG-710)', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('renders ACCEPTED artifact summary, read-only PDF documents, owning-screen links, and capability limits without claiming fulfillment complete', () => {
    const getItemSpy = vi.spyOn(Storage.prototype, 'getItem');
    const docs: QuoteDocumentDto[] = [
      makeDoc({ id: 701, documentType: 'PROPOSAL', fileName: 'proposal-v1.pdf' }),
      makeDoc({ id: 702, documentType: 'ORDER_FORM', fileName: 'order-form-v1.pdf' }),
    ];
    const { listDocuments, element } = setupStage(
      makeQuote({ status: 'ACCEPTED' }),
      vi.fn(() => of(docs)),
    );

    expect(listDocuments).toHaveBeenCalledTimes(1);
    expect(listDocuments).toHaveBeenCalledWith(42);
    expect(getItemSpy).not.toHaveBeenCalled();

    const banner = element.querySelector('[data-testid="handoff-outcome-banner"]');
    expect(banner?.getAttribute('data-outcome-kind')).toBe('ACCEPTED');
    expect(banner?.textContent).toContain('Quote accepted');

    const summary = element.querySelector('[data-testid="handoff-artifact-summary"]');
    expect(summary?.querySelector('[data-testid="handoff-quote-number"]')?.textContent?.trim()).toBe('Q-2026-0042');
    expect(summary?.querySelector('[data-testid="handoff-quote-id"]')?.textContent?.trim()).toBe('42');
    expect(summary?.querySelector('[data-testid="handoff-quote-status"]')?.textContent?.trim()).toBe('Accepted');
    expect(summary?.querySelector('[data-testid="handoff-quote-version"]')?.textContent?.trim()).toBe('6');
    expect(summary?.querySelector('[data-testid="handoff-line-count"]')?.textContent?.trim()).toBe('2');
    expect(summary?.querySelector('[data-testid="handoff-quote-total"]')?.textContent).toContain('48,500');
    expect(summary?.querySelector('[data-testid="handoff-valid-until"]')?.textContent?.trim()).toBe('2026-12-31');

    const docItems = element.querySelectorAll('[data-testid="handoff-document-item"]');
    expect(docItems.length).toBe(2);
    expect(docItems.item(0).textContent).toContain('Proposal');
    expect(docItems.item(0).textContent).toContain('proposal-v1.pdf');
    expect(docItems.item(1).textContent).toContain('Order form');
    expect(docItems.item(1).textContent).toContain('order-form-v1.pdf');

    const limits = element.querySelector('[data-testid="handoff-capability-limits"]');
    expect(limits?.textContent).toContain('Order orchestration');
    expect(limits?.textContent).toContain('Subscription activation');
    expect(limits?.textContent).toContain('Contract / Asset S4 apply');
    expect(element.querySelector('[data-testid="handoff-non-completion-notice"]')?.textContent).toContain(
      'commercial agreement only',
    );

    expect(element.querySelector('[data-testid="handoff-link-quote"]')?.getAttribute('href')).toBe('/quotes/42');
    expect(element.querySelector('[data-testid="handoff-link-approvals"]')?.getAttribute('href')).toBe('/approvals');
    expect(element.querySelector('[data-testid="handoff-link-quotes"]')?.getAttribute('href')).toBe('/quotes');
    const oppLink = element.querySelector('[data-testid="handoff-link-opportunities"]');
    expect(oppLink?.getAttribute('href')).toBe('/deals');
    expect(oppLink?.textContent).toContain('Opportunities');

    const fullText = (element.textContent ?? '').toLowerCase();
    expect(fullText).toContain('opportunities');
    expect(fullText).not.toContain('deals');
    expect(fullText).not.toContain('fulfillment complete');
    expect(fullText).not.toContain('order fulfilled');
    expect(fullText).not.toContain('subscription active');
  });

  it.each([
    { status: 'PENDING_APPROVAL' as const, expectedKind: 'PENDING_APPROVAL', expectedLabel: 'Pending Approval' },
    { status: 'EXPIRED' as const, expectedKind: 'EXPIRED', expectedLabel: 'Expired' },
    { status: 'CANCELLED' as const, expectedKind: 'CANCELLED', expectedLabel: 'Cancelled' },
    { status: 'REJECTED' as const, expectedKind: 'REJECTED', expectedLabel: 'Rejected' },
  ])(
    'renders accurate outcome banner and artifact details for $status without claiming completion',
    ({ status, expectedKind, expectedLabel }) => {
      const quote = makeQuote({
        status,
        approvalState: status === 'PENDING_APPROVAL' ? 'PENDING' : status === 'REJECTED' ? 'REJECTED' : 'NONE',
        quoteNumber: undefined,
        totalAmount: undefined,
      });
      const { element } = setupStage(quote, vi.fn(() => of([])));

      const banner = element.querySelector('[data-testid="handoff-outcome-banner"]');
      expect(banner?.getAttribute('data-outcome-kind')).toBe(expectedKind);
      expect(element.querySelector('[data-testid="handoff-quote-status"]')?.textContent?.trim()).toBe(expectedLabel);
      expect(element.querySelector('[data-testid="handoff-quote-number"]')?.textContent?.trim()).toBe('#42');
      expect(element.querySelector('[data-testid="handoff-quote-total"]')?.textContent?.trim()).toBe('—');

      const fullText = (element.textContent ?? '').toLowerCase();
      expect(fullText).not.toContain('fulfillment complete');
      expect(fullText).not.toContain('deals');
    },
  );

  it('renders zero downstream kickoff or document mutation buttons anywhere in the DOM', () => {
    const { element } = setupStage(makeQuote({ status: 'ACCEPTED' }), vi.fn(() => of([makeDoc()])));

    const buttons = Array.from(element.querySelectorAll('button'));
    const labels = buttons.map((btn) => (btn.textContent ?? '').trim().toLowerCase());

    // Only the read-only Reload quote button is present when documents succeeded.
    expect(labels.length).toBe(1);
    expect(labels[0]).toContain('reload quote');

    const forbidden = [
      'start fulfillment',
      'submit order',
      'create subscription',
      'activate subscription',
      'apply s4',
      'generate',
    ];
    const allControlText = Array.from(element.querySelectorAll('button, a'))
      .map((node) => (node.textContent ?? '').toLowerCase())
      .join(' ');
    for (const phrase of forbidden) {
      expect(allControlText).not.toContain(phrase);
    }
  });

  it('renders role="alert" unavailable banner on HTTP 503, emits stageError, never renders empty state, and retries cleanly', () => {
    const error503 = new HttpErrorResponse({
      status: 503,
      statusText: 'Service Unavailable',
      error: { message: 'Quote document service unavailable', errorCode: 'DOCS_UNAVAILABLE' },
    });
    const firstAttempt$ = new Subject<QuoteDocumentDto[]>();
    const listDocuments = vi
      .fn()
      .mockReturnValueOnce(firstAttempt$.asObservable())
      .mockReturnValueOnce(of([makeDoc({ fileName: 'recovered.pdf' })]));

    const { fixture, component, element } = setupStage(makeQuote(), listDocuments);
    const errors: string[] = [];
    component.stageError.subscribe((msg) => errors.push(msg));

    firstAttempt$.error(error503);
    fixture.detectChanges();

    const alert = element.querySelector('[data-testid="handoff-documents-error"]');
    expect(alert?.getAttribute('role')).toBe('alert');
    expect(alert?.textContent).toContain('Document service is temporarily unavailable');
    expect(alert?.textContent).toContain('Quote document service unavailable [DOCS_UNAVAILABLE]');
    expect(element.querySelector('[data-testid="handoff-documents-empty"]')).toBeNull();
    expect(element.querySelector('[data-testid="handoff-documents-list"]')).toBeNull();
    expect(errors).toEqual(['Quote document service unavailable [DOCS_UNAVAILABLE]']);

    const retryBtn = element.querySelector<HTMLButtonElement>('[data-testid="handoff-documents-retry"]');
    expect(retryBtn).toBeTruthy();
    retryBtn?.click();
    fixture.detectChanges();

    expect(listDocuments).toHaveBeenCalledTimes(2);
    expect(element.querySelector('[data-testid="handoff-documents-error"]')).toBeNull();
    expect(element.querySelector('[data-testid="handoff-documents-list"]')?.textContent).toContain('recovered.pdf');
  });

  it('renders unavailable alert and emits stageError on network status 0 failure', () => {
    const networkErr = new HttpErrorResponse({ status: 0, statusText: 'Unknown Error' });
    const pending$ = new Subject<QuoteDocumentDto[]>();
    const listDocuments = vi.fn(() => pending$.asObservable());

    const { fixture, component, element } = setupStage(makeQuote(), listDocuments);
    const emittedErrors: string[] = [];
    component.stageError.subscribe((msg) => emittedErrors.push(msg));

    expect(element.querySelector('[data-testid="handoff-documents-loading"]')?.getAttribute('role')).toBe('status');

    pending$.error(networkErr);
    fixture.detectChanges();

    expect(element.querySelector('[data-testid="handoff-documents-loading"]')).toBeNull();
    expect(element.querySelector('[data-testid="handoff-documents-empty"]')).toBeNull();
    const alert = element.querySelector('[data-testid="handoff-documents-error"]');
    expect(alert?.getAttribute('role')).toBe('alert');
    expect(alert?.textContent).toContain('Document service is temporarily unavailable');
    expect(emittedErrors.length).toBe(1);
    expect(emittedErrors[0]).toContain('temporarily unavailable');
  });

  it('emits conflictDetected and stageError when document read returns HTTP 409', () => {
    const pending$ = new Subject<QuoteDocumentDto[]>();
    const listDocuments = vi.fn(() => pending$.asObservable());

    const { fixture, component } = setupStage(makeQuote(), listDocuments);
    const conflicts: unknown[] = [];
    const errors: string[] = [];
    component.conflictDetected.subscribe((err) => conflicts.push(err));
    component.stageError.subscribe((msg) => errors.push(msg));

    const conflictErr = new HttpErrorResponse({
      status: 409,
      statusText: 'Conflict',
      error: { message: 'Quote version changed', errorCode: 'VERSION_CONFLICT' },
    });
    pending$.error(conflictErr);
    fixture.detectChanges();

    expect(conflicts).toEqual([conflictErr]);
    expect(errors).toEqual(['Quote version changed [VERSION_CONFLICT]']);
  });

  it('renders handoff-documents-empty only when document read succeeds with zero items', () => {
    const { element } = setupStage(makeQuote(), vi.fn(() => of([])));

    expect(element.querySelector('[data-testid="handoff-documents-error"]')).toBeNull();
    expect(element.querySelector('[data-testid="handoff-documents-list"]')).toBeNull();
    expect(element.querySelector('[data-testid="handoff-documents-empty"]')).toBeTruthy();
  });

  it('cancels stale in-flight document request when quote id changes', () => {
    const first$ = new Subject<QuoteDocumentDto[]>();
    const second$ = new Subject<QuoteDocumentDto[]>();
    const listDocuments = vi
      .fn()
      .mockReturnValueOnce(first$.asObservable())
      .mockReturnValueOnce(second$.asObservable());

    const { fixture, element } = setupStage(makeQuote({ id: 42 }), listDocuments);
    expect(listDocuments).toHaveBeenCalledWith(42);

    const nextQuote = makeQuote({ id: 99, quoteNumber: 'Q-2026-0099' });
    fixture.componentRef.setInput('quote', nextQuote);
    fixture.componentRef.setInput('wizardState', deriveWizardState(nextQuote));
    fixture.detectChanges();

    expect(listDocuments).toHaveBeenCalledWith(99);
    expect(first$.observed).toBe(false);

    second$.next([makeDoc({ id: 901, quoteId: 99, fileName: 'quote-99.pdf' })]);
    second$.complete();
    fixture.detectChanges();

    expect(element.querySelector('[data-testid="handoff-documents-list"]')?.textContent).toContain('quote-99.pdf');
  });

  it('emits reloadRequested from Reload quote button and respects busy input', () => {
    const { fixture, component, element } = setupStage(makeQuote(), vi.fn(() => of([])), false);
    let reloadCount = 0;
    component.reloadRequested.subscribe(() => {
      reloadCount += 1;
    });

    const reloadBtn = element.querySelector<HTMLButtonElement>('[data-testid="handoff-reload-btn"]');
    expect(reloadBtn).toBeTruthy();
    expect(reloadBtn?.disabled).toBe(false);

    reloadBtn?.click();
    expect(reloadCount).toBe(1);

    fixture.componentRef.setInput('busy', true);
    fixture.detectChanges();

    expect(reloadBtn?.disabled).toBe(true);
    reloadBtn?.click();
    expect(reloadCount).toBe(1);
  });
});

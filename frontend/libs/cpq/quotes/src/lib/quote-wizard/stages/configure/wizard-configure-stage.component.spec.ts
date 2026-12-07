import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { ProductService } from '@frontend/cpq-catalog';
import {
  ProductBundleDto,
  ProductBundleService,
} from '@frontend/cpq-product-bundles';
import type { ProductDto, QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import { deriveWizardState, type WizardState } from '../../wizard-state';
import { WizardConfigureStageComponent } from './wizard-configure-stage.component';

function makeLine(id: number, partial: Partial<QuoteLineItemDto> = {}): QuoteLineItemDto {
  return {
    id,
    uuid: `server-line-uuid-${id}`,
    productExternalId: `SKU-${id}`,
    productName: `Product ${id}`,
    quantity: 2,
    listPrice: 500,
    sortOrder: id,
    lineNumber: id,
    configurationHash: `hash-${id}`,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

function makeQuote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    quoteNumber: 'Q-2026-042',
    name: 'Acme Enterprise Quote',
    customerExternalId: 'CUST-42',
    status: 'DRAFT',
    approvalState: 'NONE',
    currency: 'USD',
    durationInMonths: 12,
    version: 3,
    lineItems: [makeLine(101)],
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

function makeProduct(id: number, sku: string, name: string): ProductDto {
  return {
    id,
    uuid: `prod-uuid-${id}`,
    sku,
    name,
    productType: 'SAAS_SEAT_NAMED',
    category: 'SUBSCRIPTION',
    status: 'ACTIVE',
    listPrice: 1200,
    currency: 'USD',
    billingFrequency: 'ANNUAL',
    configurable: true,
    bundle: false,
    createdAt: '',
    updatedAt: '',
  };
}

function makeBundle(id: number): ProductBundleDto {
  return {
    id,
    uuid: `bundle-uuid-${id}`,
    productId: 10,
    name: 'Growth Bundle',
    description: 'Core + Support',
    items: [
      { id: 1, productId: 10, quantity: 2, optional: false, sortOrder: 1 },
      { id: 2, productId: 11, quantity: 1, optional: false, sortOrder: 2 },
    ],
  };
}

describe('WizardConfigureStageComponent (DRG-707)', () => {
  let productServiceMock: {
    products: ReturnType<typeof signal<ProductDto[]>>;
    loading: ReturnType<typeof signal<boolean>>;
    error: ReturnType<typeof signal<string | null>>;
    list: ReturnType<typeof vi.fn>;
    search: ReturnType<typeof vi.fn>;
  };
  let bundleServiceMock: {
    bundles: ReturnType<typeof signal<ProductBundleDto[]>>;
    loading: ReturnType<typeof signal<boolean>>;
    error: ReturnType<typeof signal<string | null>>;
    list: ReturnType<typeof vi.fn>;
  };
  let quoteServiceMock: {
    addLineItem: ReturnType<typeof vi.fn>;
    updateLineItem: ReturnType<typeof vi.fn>;
    removeLineItem: ReturnType<typeof vi.fn>;
  };

  function setup(
    quote: QuoteDto = makeQuote(),
    wizardState: WizardState = deriveWizardState(quote),
    busy = false,
  ) {
    productServiceMock = {
      products: signal<ProductDto[]>([
        makeProduct(10, 'SKU-CORE', 'Core Platform'),
        makeProduct(11, 'SKU-SUP', 'Enterprise Support'),
      ]),
      loading: signal(false),
      error: signal<string | null>(null),
      list: vi.fn(),
      search: vi.fn(),
    };
    bundleServiceMock = {
      bundles: signal<ProductBundleDto[]>([makeBundle(50)]),
      loading: signal(false),
      error: signal<string | null>(null),
      list: vi.fn(),
    };
    quoteServiceMock = {
      addLineItem: vi.fn(() => of(makeLine(202))),
      updateLineItem: vi.fn(() => of(makeLine(101, { quantity: 5 }))),
      removeLineItem: vi.fn(() => of(void 0)),
    };

    TestBed.configureTestingModule({
      imports: [WizardConfigureStageComponent],
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: ProductService, useValue: productServiceMock },
        { provide: ProductBundleService, useValue: bundleServiceMock },
        { provide: QuoteService, useValue: quoteServiceMock },
      ],
    });

    const fixture = TestBed.createComponent(WizardConfigureStageComponent);
    fixture.componentRef.setInput('quote', quote);
    fixture.componentRef.setInput('wizardState', wizardState);
    fixture.componentRef.setInput('busy', busy);
    fixture.detectChanges();

    return { fixture, component: fixture.componentInstance };
  }

  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('renders authoritative server lines with id/uuid/lineNumber/configurationHash and updates cleanly on server reload', () => {
    const initial = makeQuote({ lineItems: [makeLine(101)] });
    const { fixture } = setup(initial);
    const el: HTMLElement = fixture.nativeElement;

    expect(el.querySelector('[data-testid="configure-line-row-101"]')).not.toBeNull();
    expect(el.querySelector('[data-testid="configure-line-uuid-101"]')?.textContent).toContain(
      'server-line-uuid-101',
    );
    expect(el.querySelector('[data-testid="configure-line-hash-101"]')?.textContent).toContain(
      'hash-101',
    );
    expect(el.textContent).not.toContain('Deals');
    expect(el.textContent).toContain('Opportunities');

    // Simulate authoritative server reload returning a second server line and new version
    const reloaded = makeQuote({
      version: 4,
      lineItems: [makeLine(101), makeLine(202, { productExternalId: 'SKU-SUP', productName: 'Enterprise Support' })],
    });
    fixture.componentRef.setInput('quote', reloaded);
    fixture.componentRef.setInput('wizardState', deriveWizardState(reloaded));
    fixture.detectChanges();

    expect(el.querySelector('[data-testid="configure-quote-version"]')?.textContent).toContain('v4');
    expect(el.querySelector('[data-testid="configure-line-row-101"]')).not.toBeNull();
    expect(el.querySelector('[data-testid="configure-line-row-202"]')).not.toBeNull();
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('adds a catalog product via QuoteService.addLineItem and emits reloadRequested', () => {
    const { fixture, component } = setup(makeQuote({ lineItems: [] }));
    const reloads = vi.fn();
    component.reloadRequested.subscribe(reloads);

    const qtyInput = fixture.nativeElement.querySelector(
      '[data-testid="configure-product-qty-10"]',
    ) as HTMLInputElement;
    qtyInput.value = '3';
    qtyInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const addBtn = fixture.nativeElement.querySelector(
      '[data-testid="configure-add-product-10"]',
    ) as HTMLButtonElement;
    addBtn.click();
    fixture.detectChanges();

    expect(quoteServiceMock.addLineItem).toHaveBeenCalledWith(
      42,
      expect.objectContaining({ productExternalId: 'SKU-CORE', quantity: 3, listPrice: 1200 }),
    );
    expect(reloads).toHaveBeenCalledTimes(1);
  });

  it('adds a product bundle via QuoteService.addLineItem and emits reloadRequested', () => {
    const { fixture, component } = setup(makeQuote({ lineItems: [] }));
    const reloads = vi.fn();
    component.reloadRequested.subscribe(reloads);

    const addBundleBtn = fixture.nativeElement.querySelector(
      '[data-testid="configure-add-bundle-50"]',
    ) as HTMLButtonElement;
    addBundleBtn.click();
    fixture.detectChanges();

    expect(quoteServiceMock.addLineItem).toHaveBeenCalledTimes(2);
    expect(reloads).toHaveBeenCalledTimes(1);
  });

  it('updates quantity and removes a server line via QuoteService and emits reloadRequested', () => {
    const { fixture, component } = setup();
    const reloads = vi.fn();
    component.reloadRequested.subscribe(reloads);

    const qtyInput = fixture.nativeElement.querySelector(
      '[data-testid="configure-line-qty-101"]',
    ) as HTMLInputElement;
    qtyInput.value = '5';
    qtyInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    (fixture.nativeElement.querySelector('[data-testid="configure-line-update-101"]') as HTMLButtonElement).click();
    expect(quoteServiceMock.updateLineItem).toHaveBeenCalledWith(
      42,
      101,
      expect.objectContaining({ productExternalId: 'SKU-101', quantity: 5 }),
    );

    (fixture.nativeElement.querySelector('[data-testid="configure-line-remove-101"]') as HTMLButtonElement).click();
    expect(quoteServiceMock.removeLineItem).toHaveBeenCalledWith(42, 101);
    expect(reloads).toHaveBeenCalledTimes(2);
  });

  it('emits conflictDetected on HTTP 409 and renders reload conflict banner preserving server lines', () => {
    const { fixture, component } = setup();
    const conflicts = vi.fn();
    const errors = vi.fn();
    const reloads = vi.fn();
    component.conflictDetected.subscribe(conflicts);
    component.stageError.subscribe(errors);
    component.reloadRequested.subscribe(reloads);

    const err409 = new HttpErrorResponse({
      status: 409,
      error: { message: 'Quote changed', errorCode: 'VERSION_CONFLICT' },
    });
    quoteServiceMock.addLineItem.mockReturnValueOnce(throwError(() => err409));

    (fixture.nativeElement.querySelector('[data-testid="configure-add-product-10"]') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(conflicts).toHaveBeenCalledWith(err409);
    expect(errors).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-testid="configure-conflict-banner"]')).not.toBeNull();
    // Server line identity remains intact
    expect(fixture.nativeElement.querySelector('[data-testid="configure-line-row-101"]')).not.toBeNull();

    (fixture.nativeElement.querySelector('[data-testid="configure-conflict-reload-btn"]') as HTMLButtonElement).click();
    expect(reloads).toHaveBeenCalledTimes(1);
  });

  it('emits stageError with H1 code on non-409 configuration failure and links to owning screens', () => {
    const { fixture, component } = setup();
    const errors = vi.fn();
    component.stageError.subscribe(errors);

    const err422 = new HttpErrorResponse({
      status: 422,
      error: {
        message: 'Selected product requires a mandatory support SKU',
        errorCode: 'CONFIG_RULE_REQUIRED',
      },
    });
    quoteServiceMock.addLineItem.mockReturnValueOnce(throwError(() => err422));

    (fixture.nativeElement.querySelector('[data-testid="configure-add-product-10"]') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(errors).toHaveBeenCalledWith(
      'Selected product requires a mandatory support SKU [CONFIG_RULE_REQUIRED]',
    );
    const banner = fixture.nativeElement.querySelector('[data-testid="configure-error-banner"]');
    expect(banner?.getAttribute('role')).toBe('alert');
    expect(banner?.textContent).toContain('[CONFIG_RULE_REQUIRED]');
    expect(banner?.querySelector('[data-testid="configure-link-catalog"]')).not.toBeNull();
    expect(banner?.querySelector('[data-testid="configure-link-bundles"]')).not.toBeNull();
    expect(banner?.querySelector('[data-testid="configure-link-quote"]')).not.toBeNull();
    expect(banner?.querySelector('[data-testid="configure-link-opportunities"]')?.textContent).toContain(
      'Opportunities',
    );
  });

  it('disables all add, update, and remove mutations when quote is terminal/closed or shell is busy', () => {
    const closedQuote = makeQuote({ status: 'ACCEPTED', totalAmount: 1000 });
    const { fixture } = setup(closedQuote, deriveWizardState(closedQuote), false);
    const el: HTMLElement = fixture.nativeElement;

    expect(el.querySelector('[data-testid="configure-readonly-badge"]')).not.toBeNull();
    expect((el.querySelector('[data-testid="configure-add-product-10"]') as HTMLButtonElement).disabled).toBe(true);
    expect((el.querySelector('[data-testid="configure-add-bundle-50"]') as HTMLButtonElement).disabled).toBe(true);
    expect((el.querySelector('[data-testid="configure-line-update-101"]') as HTMLButtonElement).disabled).toBe(true);
    expect((el.querySelector('[data-testid="configure-line-remove-101"]') as HTMLButtonElement).disabled).toBe(true);

    // Also locked when shell busy() is true on an editable DRAFT quote
    const draft = makeQuote({ status: 'DRAFT' });
    fixture.componentRef.setInput('quote', draft);
    fixture.componentRef.setInput('wizardState', deriveWizardState(draft));
    fixture.componentRef.setInput('busy', true);
    fixture.detectChanges();

    expect((el.querySelector('[data-testid="configure-add-product-10"]') as HTMLButtonElement).disabled).toBe(true);
    expect((el.querySelector('[data-testid="configure-line-remove-101"]') as HTMLButtonElement).disabled).toBe(true);
  });
});

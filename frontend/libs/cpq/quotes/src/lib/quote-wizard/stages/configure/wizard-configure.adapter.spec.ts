import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { of, throwError } from 'rxjs';
import { ProductService } from '@frontend/cpq-catalog';
import {
  ProductBundleDto,
  ProductBundleService,
} from '@frontend/cpq-product-bundles';
import type { ProductDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import {
  WizardConfigureAdapter,
  buildBundleLineRequests,
  buildLineUpdateRequest,
  buildProductLineRequest,
  formatConfigureHttpError,
  isHttpConflictError,
} from './wizard-configure.adapter';

function makeProduct(partial: Partial<ProductDto> = {}): ProductDto {
  return {
    id: 10,
    uuid: 'prod-uuid-10',
    sku: 'SKU-ENT-10',
    name: 'Enterprise Platform',
    productType: 'SAAS_SEAT_NAMED',
    category: 'SUBSCRIPTION',
    status: 'ACTIVE',
    listPrice: 1200,
    currency: 'USD',
    billingFrequency: 'ANNUAL',
    unitOfMeasure: 'SEAT',
    configurable: true,
    bundle: false,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

function makeLine(partial: Partial<QuoteLineItemDto> = {}): QuoteLineItemDto {
  return {
    id: 101,
    uuid: 'line-uuid-101',
    productExternalId: 'SKU-ENT-10',
    productName: 'Enterprise Platform',
    productType: 'SAAS_SEAT_NAMED',
    quantity: 2,
    listPrice: 1200,
    sortOrder: 1,
    lineNumber: 1,
    configurationHash: 'abc123def456',
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

function makeBundle(partial: Partial<ProductBundleDto> = {}): ProductBundleDto {
  return {
    id: 50,
    uuid: 'bundle-uuid-50',
    productId: 10,
    name: 'Enterprise Starter Bundle',
    description: 'Core platform + onboarding',
    items: [
      { id: 1, productId: 10, quantity: 5, optional: false, sortOrder: 1 },
      { id: 2, productId: 11, quantity: 1, optional: false, sortOrder: 2 },
    ],
    ...partial,
  };
}

describe('WizardConfigureAdapter (DRG-707)', () => {
  let adapter: WizardConfigureAdapter;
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

  beforeEach(() => {
    productServiceMock = {
      products: signal<ProductDto[]>([
        makeProduct({ id: 10, sku: 'SKU-ENT-10', name: 'Enterprise Platform', listPrice: 1200 }),
        makeProduct({ id: 11, sku: 'SKU-ONB-11', name: 'Onboarding Pack', listPrice: 500 }),
      ]),
      loading: signal(false),
      error: signal<string | null>(null),
      list: vi.fn(),
      search: vi.fn(),
    };
    bundleServiceMock = {
      bundles: signal<ProductBundleDto[]>([makeBundle()]),
      loading: signal(false),
      error: signal<string | null>(null),
      list: vi.fn(),
    };
    quoteServiceMock = {
      addLineItem: vi.fn(() => of(makeLine())),
      updateLineItem: vi.fn(() => of(makeLine({ quantity: 5 }))),
      removeLineItem: vi.fn(() => of(void 0)),
    };

    TestBed.configureTestingModule({
      providers: [
        WizardConfigureAdapter,
        { provide: ProductService, useValue: productServiceMock },
        { provide: ProductBundleService, useValue: bundleServiceMock },
        { provide: QuoteService, useValue: quoteServiceMock },
      ],
    });
    adapter = TestBed.inject(WizardConfigureAdapter);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('builds server-validated product, bundle, and update requests with zero client-side line IDs', () => {
    const prodReq = buildProductLineRequest(makeProduct(), 3);
    expect(prodReq).toEqual({
      productExternalId: 'SKU-ENT-10',
      productName: 'Enterprise Platform',
      productType: 'SAAS_SEAT_NAMED',
      quantity: 3,
      unitOfMeasure: 'SEAT',
      listPrice: 1200,
      billingFrequency: 'ANNUAL',
    });
    expect('id' in prodReq).toBe(false);
    expect('uuid' in prodReq).toBe(false);

    const bundleReqs = buildBundleLineRequests(makeBundle(), productServiceMock.products(), 2);
    expect(bundleReqs).toHaveLength(2);
    expect(bundleReqs[0]).toMatchObject({
      productExternalId: 'SKU-ENT-10',
      quantity: 10,
      listPrice: 1200,
      notes: 'Bundle: Enterprise Starter Bundle',
    });
    expect(bundleReqs[1]).toMatchObject({
      productExternalId: 'SKU-ONB-11',
      quantity: 2,
      listPrice: 500,
    });

    const parentFallback = buildBundleLineRequests(
      makeBundle({ id: 77, productId: 999, items: [] }),
      productServiceMock.products(),
      1,
    );
    expect(parentFallback).toHaveLength(1);
    expect(parentFallback[0]).toMatchObject({
      productExternalId: 'BUNDLE-77',
      listPrice: 0,
      quantity: 1,
    });

    const updReq = buildLineUpdateRequest(makeLine(), 8);
    expect(updReq).toMatchObject({
      productExternalId: 'SKU-ENT-10',
      quantity: 8,
      listPrice: 1200,
      configurationHash: 'abc123def456',
    });
  });

  it('delegates catalog listing, search, and bundle loading to ProductService and ProductBundleService', () => {
    adapter.loadCatalog();
    expect(productServiceMock.list).toHaveBeenCalledWith(0, 20, 'name,asc', { status: 'ACTIVE' });

    adapter.loadCatalog('  enterprise  ');
    expect(productServiceMock.search).toHaveBeenCalledWith('enterprise', 0, 20, 'name,asc', {
      status: 'ACTIVE',
    });

    adapter.loadBundles();
    expect(bundleServiceMock.list).toHaveBeenCalledWith(0, 20, 'name,asc');
  });

  it('adds product line, adds bundle lines sequentially, updates quantity, and removes line via QuoteService', () => {
    const productResult: QuoteLineItemDto[] = [];
    adapter.addProductLine(42, makeProduct(), 4).subscribe((line) => productResult.push(line));
    expect(quoteServiceMock.addLineItem).toHaveBeenCalledWith(
      42,
      expect.objectContaining({ productExternalId: 'SKU-ENT-10', quantity: 4, listPrice: 1200 }),
    );
    expect(productResult).toHaveLength(1);
    expect(adapter.mutating()).toBe(false);

    quoteServiceMock.addLineItem.mockClear();
    let bundleAdded: QuoteLineItemDto[] = [];
    adapter.addBundleLines(42, makeBundle(), 1).subscribe((lines) => (bundleAdded = lines));
    expect(quoteServiceMock.addLineItem).toHaveBeenCalledTimes(2);
    expect(bundleAdded).toHaveLength(2);

    adapter.updateLineQuantity(42, makeLine(), 6).subscribe();
    expect(quoteServiceMock.updateLineItem).toHaveBeenCalledWith(
      42,
      101,
      expect.objectContaining({ productExternalId: 'SKU-ENT-10', quantity: 6 }),
    );

    adapter.removeLine(42, 101).subscribe();
    expect(quoteServiceMock.removeLineItem).toHaveBeenCalledWith(42, 101);
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('classifies HTTP 409 conflicts separately from non-409 H1 errors', () => {
    const conflict = new HttpErrorResponse({
      status: 409,
      error: { message: 'Quote modified concurrently', errorCode: 'VERSION_CONFLICT' },
    });
    expect(isHttpConflictError(conflict)).toBe(true);
    quoteServiceMock.addLineItem.mockReturnValueOnce(throwError(() => conflict));

    let capturedConflict: unknown = null;
    adapter.addProductLine(42, makeProduct(), 1).subscribe({
      error: (err) => (capturedConflict = err),
    });
    expect(capturedConflict).toBe(conflict);
    expect(adapter.conflictError()).toBe(conflict);
    expect(adapter.mutationError()).toBeNull();

    const ruleError = new HttpErrorResponse({
      status: 422,
      error: {
        message: 'Product requires Enterprise Support add-on',
        errorCode: 'CONFIGURATION_RULE_VIOLATION',
      },
    });
    expect(isHttpConflictError(ruleError)).toBe(false);
    expect(formatConfigureHttpError(ruleError)).toBe(
      'Product requires Enterprise Support add-on [CONFIGURATION_RULE_VIOLATION]',
    );
    quoteServiceMock.addLineItem.mockReturnValueOnce(throwError(() => ruleError));

    adapter.addProductLine(42, makeProduct(), 1).subscribe({ error: () => {} });
    expect(adapter.conflictError()).toBeNull();
    expect(adapter.mutationError()).toBe(
      'Product requires Enterprise Support add-on [CONFIGURATION_RULE_VIOLATION]',
    );

    adapter.clearErrors();
    expect(adapter.conflictError()).toBeNull();
    expect(adapter.mutationError()).toBeNull();
  });
});

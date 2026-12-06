import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ProductBundleService } from './product-bundle.service';
import { MOCK_PRODUCT_BUNDLES } from './product-bundles.mock';

describe('ProductBundleService', () => {
  let service: ProductBundleService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        ProductBundleService,
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    service = TestBed.inject(ProductBundleService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('lists bundles from /api/v1/product-bundles', () => {
    service.list(0, 20, 'name,asc');

    const req = httpMock.expectOne(
      (r) =>
        r.url === '/api/v1/product-bundles' &&
        r.params.get('page') === '0' &&
        r.params.get('size') === '20',
    );
    expect(req.request.method).toBe('GET');
    req.flush({
      content: MOCK_PRODUCT_BUNDLES,
      number: 0,
      size: 20,
      totalElements: MOCK_PRODUCT_BUNDLES.length,
      totalPages: 1,
    });

    expect(service.bundles().length).toBe(MOCK_PRODUCT_BUNDLES.length);
    expect(service.pagination().totalElements).toBe(MOCK_PRODUCT_BUNDLES.length);
  });

  it('gets bundle by id', () => {
    service.getById(1);

    const req = httpMock.expectOne('/api/v1/product-bundles/1');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_PRODUCT_BUNDLES[0]);

    expect(service.selectedBundle()?.id).toBe(1);
  });

  it('creates a bundle via POST', () => {
    let createdId: number | undefined;
    service
      .create({ productId: 10, name: 'New Bundle' })
      .subscribe((b) => {
        createdId = b.id;
      });

    const req = httpMock.expectOne('/api/v1/product-bundles');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ productId: 10, name: 'New Bundle' });
    req.flush({ ...MOCK_PRODUCT_BUNDLES[0], id: 99, name: 'New Bundle' });

    expect(createdId).toBe(99);
  });

  it('adds and removes items on correct paths', () => {
    service.addItem(1, { productId: 20, quantity: 1 }).subscribe();
    const addReq = httpMock.expectOne('/api/v1/product-bundles/1/items');
    expect(addReq.request.method).toBe('POST');
    addReq.flush(MOCK_PRODUCT_BUNDLES[0]);

    service.removeItem(1, 101).subscribe();
    const removeReq = httpMock.expectOne(
      '/api/v1/product-bundles/1/items/101',
    );
    expect(removeReq.request.method).toBe('DELETE');
    removeReq.flush(null);
  });

  it('deletes a bundle', () => {
    service.delete(1).subscribe();
    const req = httpMock.expectOne('/api/v1/product-bundles/1');
    expect(req.request.method).toBe('DELETE');
    req.flush(null);
  });

  it('lists by product id via /product/{productId}', () => {
    service.listByProductId(10);

    const req = httpMock.expectOne('/api/v1/product-bundles/product/10');
    expect(req.request.method).toBe('GET');
    req.flush([MOCK_PRODUCT_BUNDLES[0], MOCK_PRODUCT_BUNDLES[2]]);

    expect(service.bundles().length).toBe(2);
  });

  it('keeps the empty product result when the superseded paged response arrives last', () => {
    service.list();
    const earlier = httpMock.expectOne((req) => req.url === '/api/v1/product-bundles');

    service.listByProductId(99);
    httpMock.expectOne('/api/v1/product-bundles/product/99').flush([]);
    if (!earlier.cancelled) {
      earlier.flush({ content: [MOCK_PRODUCT_BUNDLES[0]], number: 0, size: 20, totalElements: 1, totalPages: 1 });
    }

    expect(service.bundles()).toEqual([]);
    expect(service.pagination().totalElements).toBe(0);
    expect(service.isEmpty()).toBe(true);
  });

  it('keeps the latest unfiltered page loading when a superseded product filter fails', () => {
    service.listByProductId(10);
    const earlier = httpMock.expectOne('/api/v1/product-bundles/product/10');

    service.list();
    const latest = httpMock.expectOne((req) => req.url === '/api/v1/product-bundles');
    if (!earlier.cancelled) {
      earlier.flush({ message: 'Old filter failed' }, { status: 503, statusText: 'Service Unavailable' });
    }

    expect(service.loading()).toBe(true);
    expect(service.error()).toBeNull();
    latest.flush({ content: [MOCK_PRODUCT_BUNDLES[0]], number: 0, size: 20, totalElements: 1, totalPages: 1 });
    expect(service.bundles()).toEqual([MOCK_PRODUCT_BUNDLES[0]]);
    expect(service.error()).toBeNull();
  });

  it('list sets error banner with message [errorCode]', () => {
    service.list();

    const req = httpMock.expectOne(
      (r) => r.url === '/api/v1/product-bundles',
    );
    req.flush(
      { message: 'Upstream unavailable', errorCode: 'SERVICE_UNAVAILABLE' },
      { status: 503, statusText: 'Service Unavailable' },
    );

    expect(service.error()).toBe(
      'Upstream unavailable [SERVICE_UNAVAILABLE]',
    );
  });

  it('listByProductId sets error banner with message [errorCode]', () => {
    service.listByProductId(10);

    const req = httpMock.expectOne('/api/v1/product-bundles/product/10');
    req.flush(
      { message: 'Upstream unavailable', errorCode: 'SERVICE_UNAVAILABLE' },
      { status: 503, statusText: 'Service Unavailable' },
    );

    expect(service.error()).toBe('Upstream unavailable [SERVICE_UNAVAILABLE]');
  });

  it.each([
    [404, 'Not Found', null],
    [503, 'Service Unavailable', 'Upstream unavailable'],
  ])('listByProductId drops earlier rows on a %i', (status, statusText, error) => {
    service.bundles.set([MOCK_PRODUCT_BUNDLES[0]]);
    service.pagination.set({ page: 0, size: 20, totalElements: 1, totalPages: 1 });

    service.listByProductId(99);
    httpMock
      .expectOne('/api/v1/product-bundles/product/99')
      .flush({ message: 'Upstream unavailable' }, { status, statusText });

    expect(service.bundles()).toEqual([]);
    expect(service.pagination().totalElements).toBe(0);
    expect(service.error()).toBe(error);
    expect(service.loading()).toBe(false);
  });

  it('getById sets error banner with message [errorCode]', () => {
    service.getById(99);

    const req = httpMock.expectOne('/api/v1/product-bundles/99');
    req.flush(
      { message: 'Bundle not found', errorCode: 'RESOURCE_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );

    expect(service.error()).toBe('Bundle not found [RESOURCE_NOT_FOUND]');
  });
});

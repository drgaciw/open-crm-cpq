import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { CatalogVersionService } from './catalog-version.service';
import type { CatalogVersionDto, PublishedProductDto } from '@frontend/shared-models';

const MOCK_VERSION: CatalogVersionDto = {
  versionId: 'v-001',
  versionNumber: 1,
  tenantId: 'tenant-abc',
  publishedAt: '2025-06-01T12:00:00Z',
  publishedBy: 'user-42',
  productCount: 5,
};

const MOCK_PRODUCTS: PublishedProductDto[] = [
  {
    catalogVersionId: 'v-001',
    productId: 10,
    productUuid: 'uuid-10',
    sku: 'SKU-A',
    name: 'Widget A',
    productType: 'SAAS_FLAT_RATE',
    category: 'SUBSCRIPTION',
    status: 'ACTIVE',
    configurable: false,
    bundle: false,
  },
  {
    catalogVersionId: 'v-001',
    productId: 20,
    productUuid: 'uuid-20',
    sku: 'SKU-B',
    name: 'Widget B',
    productType: 'ADD_ON_API',
    category: 'ADD_ON',
    status: 'ACTIVE',
    listPrice: 49.99,
    currency: 'USD',
    billingFrequency: 'MONTHLY',
    configurable: true,
    bundle: false,
  },
];

describe('CatalogVersionService', () => {
  let service: CatalogVersionService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(CatalogVersionService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('publishes a new catalog version via POST', async () => {
    const result = firstValueFrom(service.publish());
    const req = http.expectOne('/api/v1/catalog/publish');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush(MOCK_VERSION);
    expect(await result).toEqual(MOCK_VERSION);
  });

  it('gets the latest catalog version', async () => {
    const result = firstValueFrom(service.getLatest());
    const req = http.expectOne('/api/v1/catalog/versions/latest');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_VERSION);
    expect(await result).toEqual(MOCK_VERSION);
  });

  it('gets a specific catalog version by id', async () => {
    const result = firstValueFrom(service.getVersion('v-001'));
    const req = http.expectOne('/api/v1/catalog/versions/v-001');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_VERSION);
    expect(await result).toEqual(MOCK_VERSION);
  });

  it('encodes the version id in the URL', async () => {
    const result = firstValueFrom(service.getVersion('v/special id'));
    const req = http.expectOne('/api/v1/catalog/versions/v%2Fspecial%20id');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_VERSION);
    expect(await result).toEqual(MOCK_VERSION);
  });

  it('gets products for a specific version', async () => {
    const result = firstValueFrom(service.getVersionProducts('v-001'));
    const req = http.expectOne('/api/v1/catalog/versions/v-001/products');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_PRODUCTS);
    expect(await result).toEqual(MOCK_PRODUCTS);
  });

  it('gets products from the latest version', async () => {
    const result = firstValueFrom(service.getLatestProducts());
    const req = http.expectOne('/api/v1/catalog/versions/latest/products');
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_PRODUCTS);
    expect(await result).toEqual(MOCK_PRODUCTS);
  });
});

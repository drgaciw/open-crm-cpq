import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { ContractService, extractLifecycleError, isAccessDenied, isConflictError } from './contract.service';
import { MOCK_ASSETS, MOCK_CONTRACTS } from './contracts.mock';

describe('ContractService', () => {
  let service: ContractService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(ContractService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists contracts from the paginated subscriptions endpoint, newest first', async () => {
    const page = firstValueFrom(service.list(1, 25));
    const req = http.expectOne((r) => r.url === '/api/v1/subscriptions');
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('size')).toBe('25');
    expect(req.request.params.get('sort')).toBe('createdAt,desc');
    req.flush({ content: MOCK_CONTRACTS, number: 1, size: 25, totalElements: 27, totalPages: 2 });
    expect((await page).content).toEqual(MOCK_CONTRACTS);
  });

  it('passes a column sort through', () => {
    service.list(0, 20, 'planName,asc').subscribe();
    const req = http.expectOne((r) => r.url === '/api/v1/subscriptions');
    expect(req.request.params.get('sort')).toBe('planName,asc');
    req.flush({ content: [], number: 0, size: 20, totalElements: 0, totalPages: 0 });
  });

  it('gets one contract by id', async () => {
    const one = firstValueFrom(service.get(7));
    http.expectOne('/api/v1/subscriptions/7').flush(MOCK_CONTRACTS[0]);
    expect(await one).toEqual(MOCK_CONTRACTS[0]);
  });

  it('lists all assets, or a contract\'s assets by subscriptionId', async () => {
    const all = firstValueFrom(service.assets());
    const allReq = http.expectOne((r) => r.url === '/api/v1/assets');
    expect(allReq.request.params.keys()).toEqual([]);
    allReq.flush(MOCK_ASSETS);
    expect(await all).toEqual(MOCK_ASSETS);

    const forContract = firstValueFrom(service.assets({ subscriptionId: 7 }));
    const req = http.expectOne((r) => r.url === '/api/v1/assets');
    expect(req.request.params.get('subscriptionId')).toBe('7');
    req.flush([]);
    expect(await forContract).toEqual([]);
  });

  it('posts subscription lifecycle transitions to activate, suspend, and cancel endpoints', async () => {
    const activatePromise = firstValueFrom(service.activate(7));
    const activateReq = http.expectOne('/api/v1/subscriptions/7/activate');
    expect(activateReq.request.method).toBe('POST');
    activateReq.flush({ ...MOCK_CONTRACTS[0], status: 'ACTIVE' });
    expect((await activatePromise).status).toBe('ACTIVE');

    const suspendPromise = firstValueFrom(service.suspend(7));
    const suspendReq = http.expectOne('/api/v1/subscriptions/7/suspend');
    expect(suspendReq.request.method).toBe('POST');
    suspendReq.flush({ ...MOCK_CONTRACTS[0], status: 'SUSPENDED' });
    expect((await suspendPromise).status).toBe('SUSPENDED');

    const cancelPromise = firstValueFrom(service.cancel(7));
    const cancelReq = http.expectOne('/api/v1/subscriptions/7/cancel');
    expect(cancelReq.request.method).toBe('POST');
    cancelReq.flush({ ...MOCK_CONTRACTS[0], status: 'CANCELLED' });
    expect((await cancelPromise).status).toBe('CANCELLED');
  });

  it('reads asset history and supersede-chain from the read-only CAM asset OHS endpoints', async () => {
    const historyPromise = firstValueFrom(service.assetHistory('a-31'));
    const historyReq = http.expectOne('/api/v1/assets/a-31/history');
    expect(historyReq.request.method).toBe('GET');
    historyReq.flush([{ assetId: 'a-31', accountId: 'ACME-001', eventType: 'CREATED', effectiveDate: '2026-12-01' }]);
    expect(await historyPromise).toHaveLength(1);

    const chainPromise = firstValueFrom(service.assetSupersedeChain('a-31', 'both'));
    const chainReq = http.expectOne((r) => r.url === '/api/v1/assets/a-31/supersede-chain');
    expect(chainReq.request.method).toBe('GET');
    expect(chainReq.request.params.get('direction')).toBe('both');
    chainReq.flush({ assetId: 'a-31', direction: 'both', predecessors: [], successors: [] });
    expect((await chainPromise).assetId).toBe('a-31');
  });
});

describe('isAccessDenied / isConflictError / extractLifecycleError', () => {
  it('detects 403 and 409 responses and formats clear lifecycle errors', () => {
    expect(isAccessDenied(new HttpErrorResponse({ status: 403 }))).toBe(true);
    expect(isAccessDenied(new HttpErrorResponse({ status: 404 }))).toBe(false);
    expect(isAccessDenied(new Error('boom'))).toBe(false);

    expect(isConflictError(new HttpErrorResponse({ status: 409 }))).toBe(true);
    expect(isConflictError(new HttpErrorResponse({ status: 400 }))).toBe(false);

    expect(extractLifecycleError(new HttpErrorResponse({ status: 403 }), 'suspend')).toContain('permission');
    expect(
      extractLifecycleError(
        new HttpErrorResponse({ status: 409, error: { message: 'Can only suspend ACTIVE subscriptions' } }),
        'suspend',
      ),
    ).toContain('Can only suspend ACTIVE subscriptions');
  });
});

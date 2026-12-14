import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import type { ApiResponse } from '@frontend/shared-models';
import { namedSeatPolicyTemplate } from './managed-policy.logic';
import {
  MANAGED_POLICIES_PATH,
  type ManagedCompareResponse,
  type ManagedPricingContext,
  type PolicyRevision,
} from './managed-policy.models';
import { ManagedPolicyService } from './managed-policy.service';

function revision(id: number, status: PolicyRevision['status'] = 'DRAFT'): PolicyRevision {
  return {
    id,
    version: id,
    status,
    definition: namedSeatPolicyTemplate('2026-01-01'),
    digest: `digest-${id}`,
    author: 'ada',
    approver: status === 'PUBLISHED' ? 'grace' : null,
    actions: status === 'DRAFT' ? ['submit', 'compare'] : ['compare'],
  };
}

function envelope<T>(data: T, extra: Partial<ApiResponse<T>> = {}): ApiResponse<T> {
  return {
    success: true,
    message: 'OK',
    data,
    timestamp: '2026-01-01T00:00:00Z',
    ...extra,
  };
}

describe('ManagedPolicyService', () => {
  let service: ManagedPolicyService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [ManagedPolicyService, provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(ManagedPolicyService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('lists history from the ApiResponse data array', async () => {
    const promise = firstValueFrom(service.list());
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    expect(req.request.method).toBe('GET');
    req.flush(envelope([revision(1), revision(2, 'PUBLISHED')]));

    await expect(promise).resolves.toEqual([revision(1), revision(2, 'PUBLISHED')]);
  });

  it('accepts an already unwrapped revision array', async () => {
    const promise = firstValueFrom(service.list());
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    req.flush([revision(4, 'SUPERSEDED')]);

    const rows = await promise;
    expect(rows).toHaveLength(1);
    expect(rows[0]?.status).toBe('SUPERSEDED');
  });

  it('reads Spring page content produced by the response interceptor', async () => {
    const promise = firstValueFrom(service.list());
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    req.flush({
      content: [revision(8, 'APPROVED')],
      number: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });

    await expect(promise).resolves.toEqual([revision(8, 'APPROVED')]);
  });

  it('reads a paginated envelope back down to the revision array', async () => {
    const promise = firstValueFrom(service.list());
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    req.flush(
      envelope([revision(3)], {
        pagination: {
          page: 0,
          size: 20,
          totalElements: 1,
          totalPages: 1,
          hasNext: false,
          hasPrevious: false,
        },
      }),
    );

    await expect(promise).resolves.toEqual([revision(3)]);
  });

  it('creates a draft from the policy definition and does not send an author', async () => {
    const definition = namedSeatPolicyTemplate('2026-01-01');
    const promise = firstValueFrom(service.create(definition));
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(definition);
    expect(req.request.body).not.toHaveProperty('author');
    expect(req.request.body).not.toHaveProperty('approver');
    req.flush(envelope(revision(9)));

    await expect(promise).resolves.toMatchObject({ id: 9, status: 'DRAFT' });
  });

  it('submits, approves, and publishes with the digest only', async () => {
    const actions = ['submit', 'approve', 'publish'] as const;
    for (const action of actions) {
      const promise = firstValueFrom(service[action](9, 'digest-9'));
      const req = httpMock.expectOne(`${MANAGED_POLICIES_PATH}/9/${action}`);
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({ digest: 'digest-9' });
      req.flush(envelope(revision(9, action === 'publish' ? 'PUBLISHED' : 'SUBMITTED')));
      await expect(promise).resolves.toMatchObject({ id: 9 });
    }
  });

  it('compares one or many pricing contexts without calling execute', async () => {
    const contexts = toTwoContexts();
    const promise = firstValueFrom(service.compare(9, 'digest-9', contexts));
    const req = httpMock.expectOne(`${MANAGED_POLICIES_PATH}/9/compare`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ digest: 'digest-9', contexts });
    expect(req.request.url).not.toContain('/pricing/execute');
    const body: ManagedCompareResponse = {
      results: [
        { currency: 'USD', delta: -12 },
        { currency: 'EUR', error: 'No published policy' },
      ],
      totals: { USD: -12 },
      liveEnabled: false,
    };
    req.flush(envelope(body));

    await expect(promise).resolves.toEqual(body);
    httpMock.expectNone('/api/v1/pricing/execute');
  });

  it('surfaces a failed envelope as message and error code', async () => {
    const promise = firstValueFrom(service.create(namedSeatPolicyTemplate('2026-01-01')));
    const req = httpMock.expectOne(MANAGED_POLICIES_PATH);
    req.flush(
      {
        success: false,
        message: 'Digest mismatch',
        errorCode: 'POLICY_DIGEST',
        errors: ['pending approval dropped'],
        timestamp: '2026-01-01T00:00:00Z',
      },
      { status: 409, statusText: 'Conflict' },
    );

    await expect(promise).rejects.toThrow('Digest mismatch [POLICY_DIGEST] pending approval dropped');
  });
});

function toTwoContexts(): ManagedPricingContext[] {
  return [
    {
      customerExternalId: 'cust-1',
      currency: 'USD',
      lineItems: [{ productExternalId: 'seat', quantity: 100 }],
    },
    {
      customerExternalId: 'cust-2',
      currency: 'EUR',
      lineItems: [{ productExternalId: 'seat', quantity: 10 }],
    },
  ];
}

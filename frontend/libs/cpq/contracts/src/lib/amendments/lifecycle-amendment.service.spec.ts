import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import {
  LifecycleAmendmentService,
  extractAmendmentError,
} from './lifecycle-amendment.service';
import {
  AmendmentViewDto,
  CreateAmendmentRequest,
  CreateLifecycleChangeRequest,
} from './lifecycle-amendment.models';

const SAMPLE_AMENDMENT: AmendmentViewDto = {
  id: '11111111-1111-4111-8111-111111111111',
  contractId: '22222222-2222-4222-8222-222222222222',
  provisionalNumber: 'P-AMEND-001',
  amendmentSeq: null,
  amendmentNumber: null,
  status: 'DRAFT',
  version: 0,
  contentDigest: 'a'.repeat(64),
  approvalRef: null,
  signatureEnvelopeRef: null,
  tcvDelta: '1200.00',
  arrDelta: '1200.00',
  oneTimeTotal: '0.00',
  creditTotal: '0.00',
  revisions: [],
  lines: [],
  signaturePolicy: 'CLICK_THROUGH',
  intent: 'AMEND',
};

describe('LifecycleAmendmentService', () => {
  let service: LifecycleAmendmentService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(LifecycleAmendmentService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
  });

  it('lists amendments by contract and unwraps paged ApiResponse envelope', () => {
    let result: unknown;
    service.listByContract('22222222-2222-4222-8222-222222222222', 1, 10).subscribe((res) => {
      result = res;
    });

    const req = http.expectOne(
      '/api/v1/contracts/22222222-2222-4222-8222-222222222222/amendments?page=1&size=10',
    );
    expect(req.request.method).toBe('GET');
    req.flush({
      success: true,
      data: {
        content: [
          {
            id: SAMPLE_AMENDMENT.id,
            contractId: SAMPLE_AMENDMENT.contractId,
            provisionalNumber: 'P-AMEND-001',
            amendmentNumber: null,
            status: 'DRAFT',
          },
        ],
        number: 1,
        size: 10,
        totalElements: 11,
        totalPages: 2,
      },
    });

    expect(result).toEqual({
      content: [
        {
          id: SAMPLE_AMENDMENT.id,
          contractId: SAMPLE_AMENDMENT.contractId,
          provisionalNumber: 'P-AMEND-001',
          amendmentNumber: null,
          status: 'DRAFT',
        },
      ],
      page: 1,
      size: 10,
      totalElements: 11,
      totalPages: 2,
    });
  });

  it('unwraps ApiResponse<List<AmendmentSummaryDto>> with pagination metadata cleanly', () => {
    let result: unknown;
    service.listByContract(SAMPLE_AMENDMENT.contractId, 0, 20).subscribe((res) => {
      result = res;
    });

    const req = http.expectOne(
      `/api/v1/contracts/${SAMPLE_AMENDMENT.contractId}/amendments?page=0&size=20`,
    );
    expect(req.request.method).toBe('GET');
    req.flush({
      success: true,
      data: [
        {
          id: SAMPLE_AMENDMENT.id,
          contractId: SAMPLE_AMENDMENT.contractId,
          provisionalNumber: 'P-AMEND-001',
          amendmentNumber: 'AMD-001',
          status: 'EXECUTED',
        },
      ],
      pagination: {
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        hasNext: false,
        hasPrevious: false,
      },
    });

    expect(result).toEqual({
      content: [
        {
          id: SAMPLE_AMENDMENT.id,
          contractId: SAMPLE_AMENDMENT.contractId,
          provisionalNumber: 'P-AMEND-001',
          amendmentNumber: 'AMD-001',
          status: 'EXECUTED',
        },
      ],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
  });

  it('handles empty array and null ApiResponse data cleanly without throwing', () => {
    let emptyListResult: unknown;
    service.listByContract(SAMPLE_AMENDMENT.contractId, 0, 20).subscribe((res) => {
      emptyListResult = res;
    });
    http
      .expectOne(`/api/v1/contracts/${SAMPLE_AMENDMENT.contractId}/amendments?page=0&size=20`)
      .flush({ success: true, data: [] });

    expect(emptyListResult).toEqual({
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
    });

    let nullDataResult: unknown;
    service.listByContract(SAMPLE_AMENDMENT.contractId, 2, 15).subscribe((res) => {
      nullDataResult = res;
    });
    http
      .expectOne(`/api/v1/contracts/${SAMPLE_AMENDMENT.contractId}/amendments?page=2&size=15`)
      .flush({ success: true, data: null });

    expect(nullDataResult).toEqual({
      content: [],
      page: 2,
      size: 15,
      totalElements: 0,
      totalPages: 0,
    });
  });

  it('creates an amendment with Idempotency-Key header and unwraps AmendmentView', () => {
    const body: CreateAmendmentRequest = {
      lifecycleChangeId: '33333333-3333-4333-8333-333333333333',
      lifecycleChangeRevision: 1,
      targetQuoteId: '44444444-4444-4444-8444-444444444444',
      inputsSnapshotRef: 'snap-1',
      signaturePolicy: 'CLICK_THROUGH',
      actionDate: '2026-12-08',
      contractEffectiveDate: '2026-12-08',
      backdatingReasonCode: null,
      currency: 'USD',
      intent: 'AMEND',
      lines: [],
    };
    let created: AmendmentViewDto | undefined;
    service.createAmendment(SAMPLE_AMENDMENT.contractId, body, 'idem-create-1').subscribe((res) => {
      created = res;
    });

    const req = http.expectOne(`/api/v1/contracts/${SAMPLE_AMENDMENT.contractId}/amendments`);
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-create-1');
    expect(req.request.body).toEqual(body);
    req.flush({ success: true, data: SAMPLE_AMENDMENT });

    expect(created).toEqual(SAMPLE_AMENDMENT);
  });

  it('loads a single amendment document via GET /api/v1/amendments/:id', () => {
    let doc: AmendmentViewDto | undefined;
    service.getAmendment(SAMPLE_AMENDMENT.id).subscribe((res) => {
      doc = res;
    });

    const req = http.expectOne(`/api/v1/amendments/${SAMPLE_AMENDMENT.id}`);
    expect(req.request.method).toBe('GET');
    req.flush({ success: true, data: SAMPLE_AMENDMENT });

    expect(doc?.provisionalNumber).toBe('P-AMEND-001');
  });

  it('calls submit, record-approval, accept, send-for-signature, execute, and withdraw with version and Idempotency-Key', () => {
    const id = SAMPLE_AMENDMENT.id;

    service.submitAmendment(id, 1, 'idem-sub').subscribe();
    const submitReq = http.expectOne(`/api/v1/amendments/${id}:submit`);
    expect(submitReq.request.method).toBe('POST');
    expect(submitReq.request.headers.get('Idempotency-Key')).toBe('idem-sub');
    expect(submitReq.request.body).toEqual({ version: 1 });
    submitReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'IN_REVIEW', version: 2 } });

    service.recordApproval(id, 2, 'APR-2026-42', 'idem-apr').subscribe();
    const aprReq = http.expectOne(`/api/v1/amendments/${id}:record-approval`);
    expect(aprReq.request.method).toBe('POST');
    expect(aprReq.request.headers.get('Idempotency-Key')).toBe('idem-apr');
    expect(aprReq.request.body).toEqual({ version: 2, approvalRef: 'APR-2026-42' });
    aprReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'APPROVED', version: 3 } });

    service.acceptAmendment(id, 3, 'idem-acc').subscribe();
    const accReq = http.expectOne(`/api/v1/amendments/${id}:accept`);
    expect(accReq.request.headers.get('Idempotency-Key')).toBe('idem-acc');
    expect(accReq.request.body).toEqual({ version: 3 });
    accReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'ACCEPTED', version: 4 } });

    service.sendForSignature(id, 3, 'idem-sig').subscribe();
    const sigReq = http.expectOne(`/api/v1/amendments/${id}:send-for-signature`);
    expect(sigReq.request.headers.get('Idempotency-Key')).toBe('idem-sig');
    expect(sigReq.request.body).toEqual({ version: 3 });
    sigReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'OUT_FOR_SIGNATURE', version: 4 } });

    service.executeAmendment(id, 4, 'idem-exec').subscribe();
    const execReq = http.expectOne(`/api/v1/amendments/${id}:execute`);
    expect(execReq.request.headers.get('Idempotency-Key')).toBe('idem-exec');
    expect(execReq.request.body).toEqual({ version: 4 });
    execReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'EXECUTED', version: 5 } });

    service.withdrawAmendment(id, 5, 'idem-wd').subscribe();
    const wdReq = http.expectOne(`/api/v1/amendments/${id}:withdraw`);
    expect(wdReq.request.headers.get('Idempotency-Key')).toBe('idem-wd');
    expect(wdReq.request.body).toEqual({ version: 5 });
    wdReq.flush({ success: true, data: { ...SAMPLE_AMENDMENT, status: 'WITHDRAWN', version: 6 } });
  });

  it('posts amend-first lifecycle change to /api/v1/lifecycle-changes with Idempotency-Key', () => {
    const body: CreateLifecycleChangeRequest = {
      intent: 'AMEND',
      initiationTrigger: 'MANUAL',
      actionDate: '2026-12-08',
      contractEffectiveDate: '2026-12-08',
      contractId: SAMPLE_AMENDMENT.contractId,
      currencyCode: 'USD',
      outputMode: 'AMENDMENT_DOCUMENT',
      lines: [
        {
          actionCode: 'UPDATE',
          quantitySemantics: 'DELTA',
          targetSubscriptionId: '55555555-5555-4555-8555-555555555555',
          sourceAcceptedLineUuid: 'src-line-1',
          observedCommercialRevision: 2,
          startQty: '10',
          deltaQty: '5',
          endQty: '15',
          effectiveFrom: '2026-12-08',
          effectiveTo: '2027-12-07',
          productExternalId: 'sku-seat',
        },
      ],
    };
    let responseId: string | undefined;
    service.createLifecycleChange(body, 'idem-lc-1').subscribe((res) => {
      responseId = res.id;
    });

    const req = http.expectOne('/api/v1/lifecycle-changes');
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('idem-lc-1');
    expect(req.request.body).toEqual(body);
    req.flush({
      success: true,
      data: {
        id: 'lc-1',
        intent: 'AMEND',
        initiationTrigger: 'MANUAL',
        status: 'DRAFT',
        revision: 1,
        version: 0,
        actionDate: '2026-12-08',
        contractEffectiveDate: '2026-12-08',
        contractId: SAMPLE_AMENDMENT.contractId,
        currencyCode: 'USD',
        outputMode: 'AMENDMENT_DOCUMENT',
        lines: [],
      },
    });
    expect(responseId).toBe('lc-1');
  });

  it('extracts structured HTTP errorCode and safe fallback messages', () => {
    const legal = extractAmendmentError(
      new HttpErrorResponse({
        status: 409,
        error: { errorCode: 'LEGAL_REVIEW_REQUIRED', message: 'Header currency changed' },
      }),
    );
    expect(legal).toEqual({
      status: 409,
      errorCode: 'LEGAL_REVIEW_REQUIRED',
      message: 'Header currency changed',
    });

    const unavailable = extractAmendmentError(new HttpErrorResponse({ status: 503 }));
    expect(unavailable.status).toBe(503);
    expect(unavailable.errorCode).toBeNull();
    expect(unavailable.message).toContain('unavailable');

    const conflict = extractAmendmentError(
      new HttpErrorResponse({ status: 409, error: { errorCode: 'IDEMPOTENCY_CONFLICT' } }),
    );
    expect(conflict.errorCode).toBe('IDEMPOTENCY_CONFLICT');
    expect(conflict.message).toContain('already used');
  });
});

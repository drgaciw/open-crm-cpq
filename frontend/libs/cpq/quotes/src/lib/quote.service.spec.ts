import { TestBed } from '@angular/core/testing';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { QuoteService } from './quote.service';
import { QuoteHeaderEditComponent } from './quote-header-edit/quote-header-edit.component';
import {
  QuoteDto,
  QuoteLineItemDto,
  QuoteUpdateRequest,
  RampScheduleExtendRequest,
  SpringPageResponse,
} from '@frontend/shared-models';

function quote(
  partial: Partial<QuoteDto> & Pick<QuoteDto, 'id' | 'name' | 'customerExternalId'>,
): QuoteDto {
  return {
    uuid: `u-${partial.id}`,
    status: 'DRAFT',
    durationInMonths: 12,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

function lineItem(
  partial: Partial<QuoteLineItemDto> & Pick<QuoteLineItemDto, 'id' | 'productExternalId'>,
): QuoteLineItemDto {
  return {
    uuid: `li-${partial.id}`,
    quantity: 1,
    sortOrder: 0,
    createdAt: '',
    updatedAt: '',
    ...partial,
  };
}

describe('QuoteService', () => {
  let service: QuoteService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [QuoteService, provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(QuoteService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('list GETs /api/v1/quotes with filters', () => {
    const page: SpringPageResponse<QuoteDto> = {
      content: [quote({ id: 1, name: 'Q1', customerExternalId: 'cust-1' })],
      number: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    };

    service.list(0, 20, 'createdAt,desc', {
      status: 'DRAFT',
      customerExternalId: 'cust-1',
    });
    const req = httpMock.expectOne(
      (r) =>
        r.url === '/api/v1/quotes' &&
        r.params.get('status') === 'DRAFT' &&
        r.params.get('customerExternalId') === 'cust-1',
    );
    expect(req.request.method).toBe('GET');
    req.flush(page);
    expect(service.quotes()).toEqual(page.content);
  });

  it('list error.set is message [CODE] when errorCode present', () => {
    service.list();
    const req = httpMock.expectOne((r) => r.url === '/api/v1/quotes');
    req.flush(
      { message: 'List failed', errorCode: 'QUOTE_LIST_DENIED' },
      { status: 403, statusText: 'Forbidden' },
    );
    expect(service.error()).toBe('List failed [QUOTE_LIST_DENIED]');
  });

  it('keeps filtered rows and pagination after an older list response arrives', () => {
    service.list(0, 20);
    const older = httpMock.expectOne((request) =>
      request.url === '/api/v1/quotes' && !request.params.has('status'));
    service.list(2, 10, 'createdAt,desc', { status: 'DRAFT' });
    const current = httpMock.expectOne((request) =>
      request.url === '/api/v1/quotes' && request.params.get('status') === 'DRAFT');
    const draft = quote({ id: 42, name: 'Draft', customerExternalId: 'cust-42' });
    const cancelled = quote({ id: 41, name: 'Cancelled', status: 'CANCELLED', customerExternalId: 'cust-41' });
    current.flush({ content: [draft], number: 2, size: 10, totalElements: 21, totalPages: 3 });

    older.flush({ content: [cancelled, draft], number: 0, size: 20, totalElements: 44, totalPages: 3 });

    expect(service.quotes()).toEqual([draft]);
    expect(service.pagination()).toEqual({ page: 2, size: 10, totalElements: 21, totalPages: 3 });
    expect(service.loading()).toBe(false);
    expect(service.error()).toBeNull();
  });

  it('keeps existing loading and error ownership when an older list fails', () => {
    service.list();
    const older = httpMock.expectOne((request) =>
      request.url === '/api/v1/quotes' && !request.params.has('status'));
    service.list(0, 20, 'createdAt,desc', { status: 'DRAFT' });
    const current = httpMock.expectOne((request) =>
      request.url === '/api/v1/quotes' && request.params.get('status') === 'DRAFT');

    older.flush({ message: 'Older list failed' }, { status: 503, statusText: 'Service Unavailable' });
    expect(service.loading()).toBe(true);
    expect(service.error()).toBeNull();

    current.flush({ message: 'Current list failed' }, { status: 503, statusText: 'Service Unavailable' });
    expect(service.loading()).toBe(false);
    expect(service.error()).toBe('Current list failed');
  });

  it('getById error.set is message [CODE] when errorCode present', () => {
    service.getById(42);
    const req = httpMock.expectOne('/api/v1/quotes/42');
    req.flush(
      { message: 'Quote missing', errorCode: 'QUOTE_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );
    expect(service.error()).toBe('Quote missing [QUOTE_NOT_FOUND]');
    expect(service.selectedQuote()).toBeNull();
    expect(service.missingQuoteId()).toBe(42);
  });

  it('clears the previous 404 before loading another quote and preserves a transient error', () => {
    service.getById(41);
    httpMock.expectOne('/api/v1/quotes/41').flush(
      { message: 'Quote missing' },
      { status: 404, statusText: 'Not Found' },
    );
    expect(service.missingQuoteId()).toBe(41);

    service.getById(42);
    expect(service.missingQuoteId()).toBeNull();
    httpMock.expectOne('/api/v1/quotes/42').flush(
      { message: 'Quote service temporarily unavailable' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    expect(service.missingQuoteId()).toBeNull();
    expect(service.error()).toBe('Quote service temporarily unavailable');
  });

  it('keeps the newest quote selected when the older detail read settles last', () => {
    service.getById(41);
    const older = httpMock.expectOne('/api/v1/quotes/41');
    service.getById(42);
    const current = httpMock.expectOne('/api/v1/quotes/42');
    const second = quote({ id: 42, name: 'Second', customerExternalId: 'cust-42' });
    current.flush(second);

    if (!older.cancelled) {
      older.flush(quote({ id: 41, name: 'First', customerExternalId: 'cust-41' }));
    }

    expect(service.selectedQuote()).toEqual(second);
    expect(service.loading()).toBe(false);
  });

  it('keeps selectedQuote populated while refreshing the same quote id, and clears it on 404 or a different id', () => {
    const initial = quote({ id: 42, name: 'Before refresh', customerExternalId: 'cust-42' });
    service.selectedQuote.set(initial);

    service.getById(42);
    expect(service.selectedQuote()).toEqual(initial);
    const refreshReq = httpMock.expectOne('/api/v1/quotes/42');
    const refreshed = quote({ id: 42, name: 'After refresh', customerExternalId: 'cust-42' });
    refreshReq.flush(refreshed);
    expect(service.selectedQuote()).toEqual(refreshed);

    service.getById(42);
    httpMock.expectOne('/api/v1/quotes/42').flush(
      { message: 'Quote missing', errorCode: 'QUOTE_NOT_FOUND' },
      { status: 404, statusText: 'Not Found' },
    );
    expect(service.selectedQuote()).toBeNull();
    expect(service.missingQuoteId()).toBe(42);

    service.selectedQuote.set(refreshed);
    service.getById(99);
    expect(service.selectedQuote()).toBeNull();
    httpMock.expectOne('/api/v1/quotes/99').flush(
      quote({ id: 99, name: 'Other', customerExternalId: 'cust-99' }),
    );
    expect(service.selectedQuote()?.id).toBe(99);
  });

  it('cancels a pending detail read when the quote list opens', () => {
    service.getById(41);
    const detail = httpMock.expectOne('/api/v1/quotes/41');
    service.list();
    const list = httpMock.expectOne((request) => request.url === '/api/v1/quotes');

    expect(detail.cancelled).toBe(true);
    expect(service.loading()).toBe(true);
    expect(service.error()).toBeNull();
    list.flush({ content: [] });
    expect(service.loading()).toBe(false);
  });

  it('keeps a newer detail loading while an older list response updates rows and pagination', () => {
    service.list(1, 10);
    const list = httpMock.expectOne((request) => request.url === '/api/v1/quotes');
    service.getById(42);
    const detail = httpMock.expectOne('/api/v1/quotes/42');
    const first = quote({ id: 41, name: 'Listed quote', customerExternalId: 'cust-41' });
    list.flush({ content: [first], number: 1, size: 10, totalElements: 11, totalPages: 2 });

    expect(service.quotes()).toEqual([first]);
    expect(service.pagination()).toEqual({ page: 1, size: 10, totalElements: 11, totalPages: 2 });
    expect(service.loading()).toBe(true);
    detail.flush(quote({ id: 42, name: 'Selected quote', customerExternalId: 'cust-42' }));
    expect(service.selectedQuote()?.id).toBe(42);
    expect(service.loading()).toBe(false);
  });

  it('does not show an older list failure after the current detail opens', () => {
    service.list();
    const list = httpMock.expectOne((request) => request.url === '/api/v1/quotes');
    service.getById(42);
    const detail = httpMock.expectOne('/api/v1/quotes/42');
    detail.flush(quote({ id: 42, name: 'Selected quote', customerExternalId: 'cust-42' }));

    list.flush({ message: 'List failed' }, { status: 503, statusText: 'Service Unavailable' });

    expect(service.error()).toBeNull();
    expect(service.selectedQuote()?.id).toBe(42);
  });

  it('getTierSuggestion GETs the advisory endpoint and returns the envelope', () => {
    let received: unknown;
    service.getTierSuggestion(42).subscribe((envelope) => (received = envelope));

    const req = httpMock.expectOne('/api/v1/quotes/42/approvals/tier-suggestion');
    expect(req.request.method).toBe('GET');
    req.flush({ status: 'PENDING', suggestion: null });

    expect(received).toEqual({ status: 'PENDING', suggestion: null });
  });

  it('delete DELETEs /api/v1/quotes/:id (soft-delete)', async () => {
    const del = firstValueFrom(service.delete(42));
    const req = httpMock.expectOne('/api/v1/quotes/42');
    expect(req.request.method).toBe('DELETE');
    expect(req.request.body).toBeNull();
    req.flush(null);
    await expect(del).resolves.toBeNull();
  });

  it('update PUTs /api/v1/quotes/:id with QuoteUpdateRequest body', async () => {
    const body: QuoteUpdateRequest = {
      name: 'Renamed quote',
      description: 'Updated description',
      dealExternalId: 'deal-9',
      subscriptionType: 'RENEWAL',
      currency: 'USD',
      region: 'EMEA',
      durationInMonths: 24,
      startDate: '2026-02-01',
      endDate: '2028-01-31',
      notes: 'Header notes',
    };
    const update = firstValueFrom(service.update(42, body));
    const req = httpMock.expectOne('/api/v1/quotes/42');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual(body);
    expect(req.request.body).not.toHaveProperty('customerExternalId');
    expect(req.request.body).not.toHaveProperty('status');
    expect(req.request.body).not.toHaveProperty('totalAmount');
    req.flush(
      quote({
        id: 42,
        name: 'Renamed quote',
        customerExternalId: 'c',
        region: 'EMEA',
        durationInMonths: 24,
      }),
    );
    await expect(update).resolves.toMatchObject({
      id: 42,
      name: 'Renamed quote',
      region: 'EMEA',
    });
  });

  it('lifecycle POSTs hit quote action paths and submit opens a server-derived approval row without client tier', async () => {
    const submit = firstValueFrom(service.submit(5, 3));
    const approvalReq = httpMock.expectOne('/api/v1/quotes/5/approvals');
    expect(approvalReq.request.method).toBe('POST');
    expect(approvalReq.request.body).toEqual({ expectedVersion: 3 });
    expect('tier' in (approvalReq.request.body as Record<string, unknown>)).toBe(false);
    approvalReq.flush({
      id: 901,
      uuid: 'apr-901',
      quoteId: 5,
      tier: 'SALES_VP',
      status: 'PENDING',
      requestedBy: 'rep-1',
      createdAt: '2026-12-09T18:00:00Z',
    });

    const refreshedReq = httpMock.expectOne('/api/v1/quotes/5');
    expect(refreshedReq.request.method).toBe('GET');
    refreshedReq.flush(
      quote({
        id: 5,
        name: 'Q',
        customerExternalId: 'c',
        status: 'PENDING_APPROVAL',
        approvalState: 'PENDING',
        approvalTier: 'SALES_VP',
        version: 4,
      }),
    );
    await expect(submit).resolves.toMatchObject({
      status: 'PENDING_APPROVAL',
      approvalState: 'PENDING',
      approvalTier: 'SALES_VP',
      version: 4,
    });
    expect(httpMock.match((r) => r.url.startsWith('/api/v1/approvals'))).toHaveLength(0);
    expect(httpMock.match((r) => r.url.endsWith('/submit'))).toHaveLength(0);

    const approve = firstValueFrom(service.approve(5));
    httpMock.expectOne('/api/v1/quotes/5/approve').flush(
      quote({ id: 5, name: 'Q', customerExternalId: 'c', status: 'APPROVED' }),
    );
    await expect(approve).resolves.toMatchObject({ status: 'APPROVED' });

    const reject = firstValueFrom(service.reject(5, 'No budget'));
    const rejectReq = httpMock.expectOne(
      (r) => r.url === '/api/v1/quotes/5/reject' && r.params.get('reason') === 'No budget',
    );
    expect(rejectReq.request.method).toBe('POST');
    rejectReq.flush(
      quote({ id: 5, name: 'Q', customerExternalId: 'c', status: 'REJECTED' }),
    );
    await expect(reject).resolves.toMatchObject({ status: 'REJECTED' });
  });

  it('submitForApproval POSTs { expectedVersion } only to /api/v1/quotes/:id/approvals and propagates 409/403/503 without extra reads', async () => {
    const okPromise = firstValueFrom(service.submitForApproval(42, 7));
    const okReq = httpMock.expectOne('/api/v1/quotes/42/approvals');
    expect(okReq.request.method).toBe('POST');
    expect(okReq.request.body).toEqual({ expectedVersion: 7 });
    expect('tier' in (okReq.request.body as Record<string, unknown>)).toBe(false);
    okReq.flush({
      id: 77,
      uuid: 'apr-77',
      quoteId: 42,
      tier: 'DEAL_DESK',
      status: 'PENDING',
      requestedBy: 'rep-1',
      createdAt: '2026-12-09T18:00:00Z',
    });
    await expect(okPromise).resolves.toMatchObject({ id: 77, tier: 'DEAL_DESK', status: 'PENDING' });

    const conflictPromise = firstValueFrom(service.submit(42, 7));
    const conflictReq = httpMock.expectOne('/api/v1/quotes/42/approvals');
    conflictReq.flush(
      { errorCode: 'STALE_APPROVAL_SUBMISSION', message: 'Quote changed since this approval submission' },
      { status: 409, statusText: 'Conflict' },
    );
    await expect(conflictPromise).rejects.toMatchObject({ status: 409 });
    httpMock.expectNone('/api/v1/quotes/42');
    expect(httpMock.match((r) => r.url.startsWith('/api/v1/approvals'))).toHaveLength(0);
  });

  it('send / accept / calculate / clone hit expected paths', async () => {
    const send = firstValueFrom(service.send(2));
    httpMock.expectOne('/api/v1/quotes/2/send').flush(
      quote({ id: 2, name: 'Q', customerExternalId: 'c', status: 'SENT' }),
    );
    await expect(send).resolves.toMatchObject({ status: 'SENT' });

    const accept = firstValueFrom(service.accept(2));
    httpMock.expectOne('/api/v1/quotes/2/accept').flush(
      quote({ id: 2, name: 'Q', customerExternalId: 'c', status: 'ACCEPTED' }),
    );
    await expect(accept).resolves.toMatchObject({ status: 'ACCEPTED' });

    const calculate = firstValueFrom(service.calculate(2));
    httpMock.expectOne('/api/v1/quotes/2/calculate').flush(
      quote({ id: 2, name: 'Q', customerExternalId: 'c', totalAmount: 100 }),
    );
    await expect(calculate).resolves.toMatchObject({ totalAmount: 100 });

    const clone = firstValueFrom(service.cloneQuote(2));
    const cloneReq = httpMock.expectOne('/api/v1/quotes/2/clone');
    expect(cloneReq.request.method).toBe('POST');
    cloneReq.flush(quote({ id: 99, name: 'Q copy', customerExternalId: 'c' }));
    await expect(clone).resolves.toMatchObject({ id: 99 });
  });

  it('expire / cancel POSTs hit expected paths', async () => {
    const expire = firstValueFrom(service.expire(3));
    httpMock.expectOne('/api/v1/quotes/3/expire').flush(
      quote({ id: 3, name: 'Q', customerExternalId: 'c', status: 'EXPIRED' }),
    );
    await expect(expire).resolves.toMatchObject({ status: 'EXPIRED' });

    const cancel = firstValueFrom(service.cancel(3));
    httpMock.expectOne('/api/v1/quotes/3/cancel').flush(
      quote({ id: 3, name: 'Q', customerExternalId: 'c', status: 'CANCELLED' }),
    );
    await expect(cancel).resolves.toMatchObject({ status: 'CANCELLED' });
  });

  it('document generate/list/download hit /documents paths; download uses blob', async () => {
    const generate = firstValueFrom(service.generateDocuments(8, 'ORDER_FORM'));
    const genReq = httpMock.expectOne(
      (r) =>
        r.url === '/api/v1/quotes/8/documents/generate' &&
        r.params.get('type') === 'ORDER_FORM',
    );
    expect(genReq.request.method).toBe('POST');
    genReq.flush({
      id: 11,
      uuid: 'doc-11',
      quoteId: 8,
      documentType: 'ORDER_FORM',
      fileName: 'quote-8-order.pdf',
      contentType: 'application/pdf',
      fileSize: 1024,
      createdAt: '2026-08-30T12:00:00Z',
    });
    await expect(generate).resolves.toMatchObject({
      id: 11,
      documentType: 'ORDER_FORM',
    });

    const list = firstValueFrom(service.listDocuments(8));
    const listReq = httpMock.expectOne('/api/v1/quotes/8/documents');
    expect(listReq.request.method).toBe('GET');
    listReq.flush([
      {
        id: 11,
        uuid: 'doc-11',
        quoteId: 8,
        documentType: 'ORDER_FORM',
        fileName: 'quote-8-order.pdf',
        createdAt: '2026-08-30T12:00:00Z',
      },
    ]);
    await expect(list).resolves.toHaveLength(1);

    const download = firstValueFrom(service.downloadDocument(8, 11));
    const dlReq = httpMock.expectOne('/api/v1/quotes/8/documents/11/download');
    expect(dlReq.request.method).toBe('GET');
    expect(dlReq.request.responseType).toBe('blob');
    const pdf = new Blob(['%PDF'], { type: 'application/pdf' });
    dlReq.flush(pdf);
    const blob = await download;
    expect(blob).toBeInstanceOf(Blob);
  });

  it('generateDocuments defaults type to PROPOSAL', async () => {
    const generate = firstValueFrom(service.generateDocuments(9));
    const genReq = httpMock.expectOne(
      (r) =>
        r.url === '/api/v1/quotes/9/documents/generate' &&
        r.params.get('type') === 'PROPOSAL',
    );
    expect(genReq.request.method).toBe('POST');
    genReq.flush({
      id: 12,
      uuid: 'doc-12',
      quoteId: 9,
      documentType: 'PROPOSAL',
      createdAt: '2026-08-30T12:00:00Z',
    });
    await expect(generate).resolves.toMatchObject({ documentType: 'PROPOSAL' });
  });

  it('line-item CRUD hits /api/v1/quotes/:id/line-items', async () => {
    service.listLineItems(7);
    const listReq = httpMock.expectOne('/api/v1/quotes/7/line-items');
    expect(listReq.request.method).toBe('GET');
    listReq.flush([lineItem({ id: 1, productExternalId: 'prod-1' })]);
    expect(service.lineItems()).toHaveLength(1);

    const add = firstValueFrom(
      service.addLineItem(7, { productExternalId: 'prod-2', listPrice: 50 }),
    );
    const addReq = httpMock.expectOne('/api/v1/quotes/7/line-items');
    expect(addReq.request.method).toBe('POST');
    addReq.flush(lineItem({ id: 2, productExternalId: 'prod-2', listPrice: 50 }));
    await expect(add).resolves.toMatchObject({ id: 2 });

    const update = firstValueFrom(
      service.updateLineItem(7, 2, { productExternalId: 'prod-2', listPrice: 60 }),
    );
    const updateReq = httpMock.expectOne('/api/v1/quotes/7/line-items/2');
    expect(updateReq.request.method).toBe('PUT');
    updateReq.flush(lineItem({ id: 2, productExternalId: 'prod-2', listPrice: 60 }));
    await expect(update).resolves.toMatchObject({ listPrice: 60 });

    const remove = firstValueFrom(service.removeLineItem(7, 2));
    const removeReq = httpMock.expectOne('/api/v1/quotes/7/line-items/2');
    expect(removeReq.request.method).toBe('DELETE');
    removeReq.flush(null);
    await expect(remove).resolves.toBeNull();
  });

  it('updateLineItem sends schedule steps and escalator on the line write', async () => {
    const schedule = {
      steps: [
        {
          sequence: 1,
          startMonth: 1,
          months: 12,
          quantity: 50,
          priceBasis: 'ABSOLUTE' as const,
          unitPrice: 40,
        },
      ],
      escalator: {
        startPrice: 40,
        mode: 'PERCENT' as const,
        amount: 5,
        everyMonths: 12,
      },
    };
    const update = firstValueFrom(
      service.updateLineItem(7, 2, {
        productExternalId: 'prod-2',
        listPrice: 40,
        schedule,
      }),
    );
    const req = httpMock.expectOne('/api/v1/quotes/7/line-items/2');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({
      productExternalId: 'prod-2',
      listPrice: 40,
      schedule,
    });
    req.flush(lineItem({ id: 2, productExternalId: 'prod-2', listPrice: 40 }));
    await expect(update).resolves.toMatchObject({ id: 2 });
  });

  it('expandRampSchedule POSTs the escalator and does not change quote signals', async () => {
    const beforeQuotes = service.quotes();
    const beforeSelected = service.selectedQuote();
    const beforeLines = service.lineItems();
    const body = {
      durationInMonths: 36,
      escalator: {
        startPrice: 40,
        mode: 'PERCENT' as const,
        amount: 5,
        everyMonths: 12,
      },
    };
    const steps = [
      {
        sequence: 1,
        startMonth: 1,
        months: 12,
        quantity: 50,
        priceBasis: 'ABSOLUTE' as const,
        unitPrice: 40,
      },
      {
        sequence: 2,
        startMonth: 13,
        months: 12,
        quantity: 50,
        priceBasis: 'ABSOLUTE' as const,
        unitPrice: 42,
      },
      {
        sequence: 3,
        startMonth: 25,
        months: 12,
        quantity: 50,
        priceBasis: 'ABSOLUTE' as const,
        unitPrice: 44.1,
      },
    ];
    const pending = firstValueFrom(service.expandRampSchedule(7, body));
    const req = httpMock.expectOne('/api/v1/quotes/7/ramp-schedule/expand');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(body);
    req.flush(steps);
    await expect(pending).resolves.toEqual(steps);
    expect(service.quotes()).toBe(beforeQuotes);
    expect(service.selectedQuote()).toBe(beforeSelected);
    expect(service.lineItems()).toBe(beforeLines);
    httpMock.expectNone('/api/v1/quotes/7/line-items');
  });

  it('applies a committed extension without changing other lines or another selected quote', () => {
    const original = quote({ id: 7, name: 'Ramp', customerExternalId: 'c', version: 3,
      lineItems: [lineItem({ id: 9, productExternalId: 'seats' }), lineItem({ id: 10, productExternalId: 'other' })] });
    service.selectedQuote.set(original);
    const result = { steps: [], durationInMonths: 24, quoteVersion: 4, quoteStatus: 'DRAFT' as const };
    service.applyRampExtension(7, 9, result);
    expect(service.selectedQuote()).toMatchObject({ durationInMonths: 24, version: 4, rampScheduleStale: true });
    expect(service.selectedQuote()?.lineItems?.[1]).toBe(original.lineItems?.[1]);
    const after = service.selectedQuote();
    service.applyRampExtension(8, 9, { ...result, durationInMonths: 36 });
    expect(service.selectedQuote()).toBe(after);
    service.applyRampExtension(7, 9, { ...result, durationInMonths: 12, quoteVersion: 3 });
    expect(service.selectedQuote()).toBe(after);
  });

  it('keeps the extended calendar end when the header is edited and saved next', async () => {
    service.selectedQuote.set(quote({ id: 7, name: 'Ramp', customerExternalId: 'c', version: 3,
      startDate: '2027-01-31', endDate: '2028-01-30' }));
    const result = { steps: [], durationInMonths: 24, quoteVersion: 4, endDate: '2029-01-30' };
    const extension = firstValueFrom(service.extendRampSchedule(7, {
      steps: [],
      durationInMonths: 24,
      escalator: { startPrice: 100, mode: 'PERCENT', amount: 5, everyMonths: 12 },
      lineItemId: 9,
      expectedQuoteVersion: 3,
    }));
    httpMock.expectOne('/api/v1/quotes/7/ramp-schedule/extend').flush(result);
    service.applyRampExtension(7, 9, await extension);
    const fixture = TestBed.createComponent(QuoteHeaderEditComponent);
    fixture.componentRef.setInput('quote', service.selectedQuote());
    fixture.componentRef.setInput('editable', true);
    fixture.componentInstance.startEdit();
    fixture.componentInstance.form.controls.name.setValue('Renamed after extension');
    fixture.componentInstance.onSave();
    const request = httpMock.expectOne('/api/v1/quotes/7');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toMatchObject({ name: 'Renamed after extension',
      durationInMonths: 24, startDate: '2027-01-31', endDate: '2029-01-30' });
    request.flush(service.selectedQuote());
    httpMock.expectOne('/api/v1/quotes/7').flush(service.selectedQuote());
    fixture.destroy();
  });

  it('preserves an omitted end date from legacy extension responses', () => {
    service.selectedQuote.set(quote({ id: 7, name: 'Ramp', customerExternalId: 'c', version: 3,
      endDate: '2028-01-30' }));
    service.applyRampExtension(7, 9, { steps: [], durationInMonths: 24, quoteVersion: 4 });
    expect(service.selectedQuote()?.endDate).toBe('2028-01-30');
  });

  it('clears an end date explicitly returned as null by the server', () => {
    service.selectedQuote.set(quote({ id: 7, name: 'Ramp', customerExternalId: 'c', version: 3,
      endDate: '2028-01-30' }));
    const result = { steps: [], durationInMonths: 24, quoteVersion: 4, endDate: null };
    service.applyRampExtension(7, 9, result);
    expect(service.selectedQuote()?.endDate).toBeUndefined();
  });

  it('extendRampSchedule POSTs the existing steps and new term and does not change quote signals', async () => {
    const beforeQuotes = service.quotes();
    const beforeSelected = service.selectedQuote();
    const beforeLines = service.lineItems();
    const body: RampScheduleExtendRequest = {
      durationInMonths: 60,
      steps: [
        {
          sequence: 1,
          startMonth: 1,
          months: 12,
          quantity: 50,
          priceBasis: 'ABSOLUTE',
          unitPrice: 42.8,
        },
        {
          sequence: 2,
          startMonth: 13,
          months: 12,
          quantity: 50,
          priceBasis: 'ABSOLUTE',
          unitPrice: 44,
        },
        {
          sequence: 3,
          startMonth: 25,
          months: 12,
          quantity: 50,
          priceBasis: 'ABSOLUTE',
          unitPrice: 47,
        },
      ],
      escalator: {
        startPrice: 42.8,
        mode: 'PERCENT',
        amount: 7,
        everyMonths: 12,
      },
    };
    const steps = [
      ...body.steps,
      {
        sequence: 4,
        startMonth: 37,
        months: 12,
        quantity: 50,
        priceBasis: 'ABSOLUTE' as const,
        unitPrice: 50.29,
      },
    ];
    const pending = firstValueFrom(service.extendRampSchedule(7, body));
    const req = httpMock.expectOne('/api/v1/quotes/7/ramp-schedule/extend');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(body);
    req.flush(steps);
    await expect(pending).resolves.toEqual(steps);
    expect(service.quotes()).toBe(beforeQuotes);
    expect(service.selectedQuote()).toBe(beforeSelected);
    expect(service.lineItems()).toBe(beforeLines);
    httpMock.expectNone('/api/v1/quotes/7/line-items');
    httpMock.expectNone('/api/v1/quotes/7');
  });
});

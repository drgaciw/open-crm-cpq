import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { QuoteWizardStateService } from './quote-wizard-state.service';

function line(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `P-${id}`,
    quantity: 1,
    sortOrder: id,
    createdAt: '',
    updatedAt: '',
  };
}

function quote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    name: 'Q',
    customerExternalId: 'C-1',
    status: 'DRAFT',
    approvalState: 'NONE',
    durationInMonths: 12,
    createdAt: '',
    updatedAt: '',
    version: 3,
    lineItems: [line(1), line(2)],
    totalAmount: 100,
    ...partial,
  };
}

function setup(): { service: QuoteWizardStateService; http: HttpTestingController } {
  TestBed.configureTestingModule({
    providers: [QuoteWizardStateService, provideHttpClient(), provideHttpClientTesting()],
  });
  return {
    service: TestBed.inject(QuoteWizardStateService),
    http: TestBed.inject(HttpTestingController),
  };
}

describe('QuoteWizardStateService', () => {
  let service: QuoteWizardStateService;
  let http: HttpTestingController;

  beforeEach(() => {
    ({ service, http } = setup());
  });

  afterEach(() => {
    http.verify();
    sessionStorage.clear();
    localStorage.clear();
  });

  function serve(body: QuoteDto, id = 42): void {
    const req = http.expectOne(`/api/v1/quotes/${id}`);
    expect(req.request.method).toBe('GET');
    req.flush(body);
  }

  it('starts at S1 with INVALID_CONTEXT before any quote is read', () => {
    expect(service.stage()).toBe('S1');
    expect(service.canAdvance()).toBe(false);
    expect(service.refusal()).toBe('INVALID_CONTEXT');
  });

  it('resume reads the quote from the server and derives the stage (AC1)', () => {
    service.resume(42);
    serve(quote());

    expect(service.stage()).toBe('S4');
    expect(service.canAdvance()).toBe(true);
    expect(service.refusal()).toBeNull();
    expect(service.quote()?.id).toBe(42);
  });

  it('resume falls back to S1 with INVALID_CONTEXT when the read fails (AC4)', () => {
    service.resume(42);
    http
      .expectOne('/api/v1/quotes/42')
      .flush({ message: 'not found' }, { status: 404, statusText: 'Not Found' });

    expect(service.stage()).toBe('S1');
    expect(service.refusal()).toBe('INVALID_CONTEXT');
    expect(service.quote()).toBeNull();
    expect(service.readFailed()).toBe(true);
  });

  describe('failed re-reads keep the last-good quote (AC4)', () => {
    function fail(id = 42): void {
      http
        .expectOne(`/api/v1/quotes/${id}`)
        .flush(null, { status: 503, statusText: 'Service Unavailable' });
    }

    beforeEach(() => {
      service.resume(42);
      serve(quote());
      expect(service.readFailed()).toBe(false);
    });

    it('refresh failure keeps quote and line ids, flags the error and refuses advance', () => {
      service.refresh();
      fail();

      expect(service.quote()?.id).toBe(42);
      expect(service.stage()).toBe('S4');
      expect(service.state().quoteUuid).toBe('quote-uuid-42');
      expect(service.state().lines).toEqual([
        { id: 1, uuid: 'line-uuid-1' },
        { id: 2, uuid: 'line-uuid-2' },
      ]);
      expect(service.readFailed()).toBe(true);
      expect(service.canAdvance()).toBe(false);
    });

    it('handleConflict read failure keeps the quote and the conflict refusal', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } });
      fail();

      expect(service.quote()?.id).toBe(42);
      expect(service.state().quoteId).toBe(42);
      expect(service.stage()).toBe('S4');
      expect(service.refusal()).toBe('VERSION_CHANGED');
      expect(service.readFailed()).toBe(true);
      expect(service.canAdvance()).toBe(false);
    });

    it('resume of the same quote failing keeps the last-good quote', () => {
      service.resume(42);
      fail();

      expect(service.quote()?.id).toBe(42);
      expect(service.stage()).toBe('S4');
      expect(service.readFailed()).toBe(true);
    });

    it('a later successful read clears the error', () => {
      service.refresh();
      fail();
      service.refresh();
      serve(quote());

      expect(service.readFailed()).toBe(false);
      expect(service.canAdvance()).toBe(true);
    });
  });

  describe('terminal refusals win over version and conflict refusals (AC2)', () => {
    beforeEach(() => {
      service.resume(42);
      serve(quote());
    });

    it('a closed quote with a changed version gives QUOTE_CLOSED', () => {
      service.refresh();
      serve(quote({ version: 4, status: 'EXPIRED' }));

      expect(service.stage()).toBe('TERMINAL');
      expect(service.refusal()).toBe('QUOTE_CLOSED');
      expect(service.canAdvance()).toBe(false);
    });

    it('a closed quote after a 409 conflict gives QUOTE_CLOSED', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } });
      serve(quote({ status: 'CANCELLED' }));

      expect(service.refusal()).toBe('QUOTE_CLOSED');
      expect(service.canAdvance()).toBe(false);
    });

    it('a rejected quote with a changed version gives APPROVAL_REJECTED', () => {
      service.refresh();
      serve(quote({ version: 4, status: 'REJECTED', approvalState: 'REJECTED' }));

      expect(service.refusal()).toBe('APPROVAL_REJECTED');
    });

    it('a stale-price 409 does not hide a pending approval', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'RAMP_SCHEDULE_STALE' } });
      serve(quote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING' }));

      expect(service.refusal()).toBe('APPROVAL_PENDING');
    });
  });

  it('resume falls back to S1 with INVALID_CONTEXT on a malformed payload (AC4)', () => {
    service.resume(42);
    serve({ ...quote(), status: 'ARCHIVED' } as unknown as QuoteDto);

    expect(service.stage()).toBe('S1');
    expect(service.canAdvance()).toBe(false);
    expect(service.refusal()).toBe('INVALID_CONTEXT');
  });

  it('ignores a superseded resume response', () => {
    service.resume(41);
    service.resume(42);
    const first = http.expectOne('/api/v1/quotes/41');
    serve(quote());
    expect(first.cancelled).toBe(true);
    expect(service.state().quoteId).toBe(42);
  });

  it('apply takes the result of a wizard action as the new baseline without VERSION_CHANGED', () => {
    service.resume(42);
    serve(quote({ lineItems: [] }));
    expect(service.stage()).toBe('S2');

    service.apply(quote({ version: 4, lineItems: [line(1)], totalAmount: undefined }));
    expect(service.stage()).toBe('S3');
    expect(service.refusal()).toBe('STALE_PRICE');

    service.apply(quote({ version: 5, lineItems: [line(1)], totalAmount: 10 }));
    expect(service.stage()).toBe('S4');
    expect(service.canAdvance()).toBe(true);
    expect(service.refusal()).toBeNull();
  });

  describe('VERSION_CHANGED (AC4)', () => {
    beforeEach(() => {
      service.resume(42);
      serve(quote());
    });

    it('refresh with a new server version re-derives the stage and refuses advance', () => {
      service.refresh();
      serve(quote({ version: 4, rampScheduleStale: true }));

      expect(service.stage()).toBe('S3');
      expect(service.canAdvance()).toBe(false);
      expect(service.refusal()).toBe('VERSION_CHANGED');
    });

    it('never auto-advances when the server moved the quote forward', () => {
      service.refresh();
      serve(quote({ version: 9, status: 'APPROVED', approvalState: 'APPROVED' }));

      expect(service.stage()).toBe('S6');
      expect(service.canAdvance()).toBe(false);
      expect(service.refusal()).toBe('VERSION_CHANGED');
    });

    it('acknowledge accepts the re-derived state', () => {
      service.refresh();
      serve(quote({ version: 9, status: 'APPROVED', approvalState: 'APPROVED' }));
      service.acknowledge();

      expect(service.stage()).toBe('S6');
      expect(service.canAdvance()).toBe(true);
      expect(service.refusal()).toBeNull();
    });

    it('refresh with the same version does not report VERSION_CHANGED', () => {
      service.refresh();
      serve(quote());

      expect(service.refusal()).toBeNull();
      expect(service.canAdvance()).toBe(true);
    });

    it('a version-conflict 409 re-reads the quote and reports VERSION_CHANGED', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } });
      serve(quote({ version: 4, lineItems: [line(1)] }));

      expect(service.stage()).toBe('S4');
      expect(service.canAdvance()).toBe(false);
      expect(service.refusal()).toBe('VERSION_CHANGED');
    });

    it('a stale-price 409 re-reads the quote and refuses with STALE_PRICE until acknowledged', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'RAMP_SCHEDULE_STALE' } });
      serve(quote());

      expect(service.canAdvance()).toBe(false);
      expect(service.refusal()).toBe('STALE_PRICE');

      service.acknowledge();
      expect(service.refusal()).toBeNull();
      expect(service.canAdvance()).toBe(true);
    });

    it('a version-conflict 409 with an unchanged server version still refuses advance', () => {
      service.handleConflict({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } });
      serve(quote());

      expect(service.canAdvance()).toBe(false);
      expect(service.refusal()).toBe('VERSION_CHANGED');
    });
  });

  it('handleConflict without a loaded quote makes no request and stays at S1', () => {
    service.handleConflict({ status: 409, error: { errorCode: 'QUOTE_VERSION_CONFLICT' } });
    http.expectNone('/api/v1/quotes/42');
    expect(service.stage()).toBe('S1');
  });

  describe('resume after reload (AC3)', () => {
    it('a fresh service resumes from the server ids and keeps quote and line identities', () => {
      const server = quote({
        version: 6,
        lineItems: [line(11), line(12)],
        status: 'APPROVED',
        approvalState: 'APPROVED',
      });
      service.resume(42);
      serve(server);
      const before = service.state();

      // Simulate a page reload: new injector, new service, same server state.
      TestBed.resetTestingModule();
      sessionStorage.setItem('quoteWizardStage', 'S2');
      localStorage.setItem('quoteWizardStage', 'S2');
      const getItem = vi.spyOn(Storage.prototype, 'getItem');
      ({ service, http } = setup());

      service.resume(42);
      serve(server);

      expect(service.state()).toEqual(before);
      expect(service.stage()).toBe('S6');
      expect(service.state().quoteId).toBe(42);
      expect(service.state().quoteUuid).toBe('quote-uuid-42');
      expect(service.state().version).toBe(6);
      expect(service.state().lines).toEqual([
        { id: 11, uuid: 'line-uuid-11' },
        { id: 12, uuid: 'line-uuid-12' },
      ]);
      expect(service.refusal()).toBeNull();
      expect(getItem).not.toHaveBeenCalled();
      getItem.mockRestore();
    });
  });
});

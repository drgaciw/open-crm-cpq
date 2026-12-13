import { HttpClient, HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { firstValueFrom } from 'rxjs';
import { ApiError, type QuoteDto } from '@frontend/shared-models';
import { apiResponseInterceptor } from './api-response.interceptor';
import { errorInterceptor } from './error.interceptor';
import { NotificationService } from './notification.service';

function fixture(name: string) {
  return JSON.parse(readFileSync(resolve(__dirname, '../../../../../../backend/contracts/' + name + '.fixture.json'), 'utf8'));
}

describe('Jackson envelopes through Angular interceptors', () => {
  let http: HttpClient;
  let requests: HttpTestingController;
  const error = vi.fn();
  const url = '/api/v1/quotes/17';

  beforeEach(() => {
    error.mockClear();
    TestBed.configureTestingModule({ providers: [
      provideHttpClient(withInterceptors([apiResponseInterceptor, errorInterceptor])),
      provideHttpClientTesting(),
      { provide: NotificationService, useValue: { error } },
    ] });
    http = TestBed.inject(HttpClient);
    requests = TestBed.inject(HttpTestingController);
  });

  afterEach(() => requests.verify());

  it('unwraps a success without message and preserves nested decimal and continuation values', async () => {
    const response = firstValueFrom(http.get<QuoteDto>(url));
    requests.expectOne(url).flush(fixture('quote-service.success'));
    const quote = await response;
    expect(quote.lineItems?.[0].listPrice).toBe(99.125);
    expect(quote.continuationOperation).toBe('EXTENSION');
    expect(quote.observedRevision).toBe(3);
  });

  it('retains the trace and business code on application failure', async () => {
    const response = firstValueFrom(http.get(url));
    requests.expectOne(url).flush(fixture('quote-service.failure'));
    await expect(response).rejects.toMatchObject({ errorCode: 'STALE_APPROVAL_SUBMISSION', traceId: 'fixture-17' });
  });

  it.each([400, 401, 403, 404, 409, 422, 429, 500, 503])('preserves HTTP %i and notifies once', async (status) => {
    const response = firstValueFrom(http.get(url));
    requests.expectOne(url).flush(fixture('quote-service.failure'), { status, statusText: 'test' });
    await expect(response).rejects.toBeInstanceOf(HttpErrorResponse);
    await expect(response).rejects.toMatchObject({ status, error: { traceId: 'fixture-17' } });
    expect(error).toHaveBeenCalledExactlyOnceWith(expect.stringContaining('fixture-17'));
  });

  it('rejects a string success discriminator instead of accepting false as truthy', async () => {
    const response = firstValueFrom(http.get(url));
    requests.expectOne(url).flush({ success: 'false', timestamp: '2026-01-01T00:00:00Z', data: { id: 17 } });
    await expect(response).rejects.toBeInstanceOf(ApiError);
  });
});

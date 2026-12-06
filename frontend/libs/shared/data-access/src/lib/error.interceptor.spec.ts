import { HttpClient, HttpContext, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { errorInterceptor, SKIP_NOT_FOUND_TOAST } from './error.interceptor';
import { NotificationService } from './notification.service';

describe('errorInterceptor not-found opt-out', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  const notify = vi.fn();

  beforeEach(() => {
    notify.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([errorInterceptor])),
        provideHttpClientTesting(),
        { provide: NotificationService, useValue: { error: notify } },
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  function fail(status: number, optOut: boolean): number[] {
    const seen: number[] = [];
    const context = new HttpContext();
    if (optOut) {
      context.set(SKIP_NOT_FOUND_TOAST, true);
    }
    http.get('/x', { context }).subscribe({ error: (err) => seen.push(err.status) });
    httpMock.expectOne('/x').flush({}, { status, statusText: 'x' });
    return seen;
  }

  it('shows no toast for an opted-out 404 and still passes the error on', () => {
    expect(fail(404, true)).toEqual([404]);
    expect(notify).not.toHaveBeenCalled();
  });

  it('still shows a toast for other errors on an opted-out request', () => {
    fail(503, true);
    expect(notify).toHaveBeenCalledTimes(1);
  });

  it('still shows a toast for a 404 without the opt-out', () => {
    fail(404, false);
    expect(notify).toHaveBeenCalledTimes(1);
  });
});

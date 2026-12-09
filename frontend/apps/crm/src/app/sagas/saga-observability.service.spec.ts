import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import { SagaObservabilityService } from './saga-observability.service';
import {
  SagaDashboardResponse,
  SagaDetailDto,
} from './saga-observability.models';

const SAMPLE_DASHBOARD: SagaDashboardResponse = {
  sagas: [
    {
      id: '11111111-1111-4111-8111-111111111111',
      sagaType: 'QUOTE_TO_REVENUE',
      correlationId: 'Q-100',
      quoteId: 'Q-100',
      tenantId: 'tenant-1',
      state: 'ON_HOLD',
      currentStep: 'SUBMIT_ORDER',
      currentAttempt: 1,
      compensationStep: null,
      compensationAttempt: 0,
      completedSteps: [],
      compensatedSteps: [],
      skippedSteps: ['CREATE_CONTRACT'],
      holdReason: 'MANUAL',
      lastError: null,
      deadlineAt: null,
      retryReadyAt: null,
      createdAt: '2026-12-09T12:00:00Z',
      updatedAt: '2026-12-09T12:05:00Z',
      completedAt: null,
      stuck: true,
      stuckDurationSeconds: 1200,
      stepLogCount: 2,
    },
  ],
  stuckCount: 1,
  inFlightCount: 1,
  compensatingCount: 0,
  stuckAlertThresholdSeconds: 900,
};

const SAMPLE_DETAIL: SagaDetailDto = {
  ...SAMPLE_DASHBOARD.sagas[0],
  preHoldState: 'RUNNING',
  stepLogs: [
    {
      id: 'log-1',
      step: 'SUBMIT_ORDER',
      stepClass: 'COMPENSATABLE',
      direction: 'LIFECYCLE',
      commandName: null,
      commandId: null,
      attempt: 1,
      outcome: 'HELD',
      correlationId: 'Q-100',
      causationId: null,
      errorMessage: null,
      actor: 'ops-alice',
      reason: 'MANUAL: Review pending',
      createdAt: '2026-12-09T12:05:00Z',
    },
  ],
};

describe('SagaObservabilityService', () => {
  let service: SagaObservabilityService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        SagaObservabilityService,
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    });
    service = TestBed.inject(SagaObservabilityService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('listSagas GETs /api/v1/sagas with optional state and stuckOnly params and unwraps ApiResponse', async () => {
    const promise = firstValueFrom(
      service.listSagas({ state: 'ON_HOLD', stuckOnly: true }),
    );
    const req = httpMock.expectOne(
      '/api/v1/sagas?state=ON_HOLD&stuckOnly=true',
    );
    expect(req.request.method).toBe('GET');
    req.flush({ success: true, data: SAMPLE_DASHBOARD });
    await expect(promise).resolves.toEqual(SAMPLE_DASHBOARD);
  });

  it('getSagaDetail GETs /api/v1/sagas/{id} and unwraps detail with stepLogs', async () => {
    const id = SAMPLE_DETAIL.id;
    const promise = firstValueFrom(service.getSagaDetail(id));
    const req = httpMock.expectOne(`/api/v1/sagas/${id}`);
    expect(req.request.method).toBe('GET');
    req.flush({ success: true, data: SAMPLE_DETAIL });
    await expect(promise).resolves.toEqual(SAMPLE_DETAIL);
  });

  it('manualResume POSTs /api/v1/sagas/{id}/resume with operator reason', async () => {
    const id = SAMPLE_DETAIL.id;
    const promise = firstValueFrom(
      service.manualResume(id, 'Legal hold cleared'),
    );
    const req = httpMock.expectOne(`/api/v1/sagas/${id}/resume`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ reason: 'Legal hold cleared' });
    req.flush({ success: true, data: { ...SAMPLE_DETAIL, state: 'RUNNING' } });
    await expect(promise).resolves.toMatchObject({ state: 'RUNNING' });
  });

  it('manualCompensate POSTs /api/v1/sagas/{id}/compensate with operator reason', async () => {
    const id = SAMPLE_DETAIL.id;
    const promise = firstValueFrom(
      service.manualCompensate(id, 'Customer cancelled order pre-billing'),
    );
    const req = httpMock.expectOne(`/api/v1/sagas/${id}/compensate`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      reason: 'Customer cancelled order pre-billing',
    });
    req.flush({
      success: true,
      data: { ...SAMPLE_DETAIL, state: 'COMPENSATING' },
    });
    await expect(promise).resolves.toMatchObject({ state: 'COMPENSATING' });
  });
});

import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { of, throwError } from 'rxjs';
import { SagaObservabilityComponent } from './saga-observability.component';
import { SagaObservabilityService } from './saga-observability.service';
import {
  SagaDashboardResponse,
  SagaDetailDto,
} from './saga-observability.models';

const STUCK_SAGA_ID = '11111111-1111-4111-8111-111111111111';

const MOCK_DASHBOARD: SagaDashboardResponse = {
  sagas: [
    {
      id: STUCK_SAGA_ID,
      sagaType: 'QUOTE_TO_REVENUE',
      correlationId: 'Q-200',
      quoteId: 'Q-200',
      tenantId: 'tenant-1',
      state: 'ON_HOLD',
      currentStep: 'SUBMIT_ORDER',
      currentAttempt: 1,
      compensationStep: null,
      compensationAttempt: 0,
      completedSteps: ['CREATE_CONTRACT'],
      compensatedSteps: [],
      skippedSteps: [],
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

const MOCK_DETAIL: SagaDetailDto = {
  ...MOCK_DASHBOARD.sagas[0],
  preHoldState: 'RUNNING',
  stepLogs: [
    {
      id: 'log-1',
      step: 'CREATE_CONTRACT',
      stepClass: 'COMPENSATABLE',
      direction: 'FORWARD',
      commandName: 'CREATE_CONTRACT',
      commandId: 'cmd-1',
      attempt: 1,
      outcome: 'SUCCEEDED',
      correlationId: 'Q-200',
      causationId: 'evt-1',
      errorMessage: null,
      actor: null,
      reason: null,
      createdAt: '2026-12-09T12:01:00Z',
    },
    {
      id: 'log-2',
      step: 'SUBMIT_ORDER',
      stepClass: 'COMPENSATABLE',
      direction: 'LIFECYCLE',
      commandName: null,
      commandId: null,
      attempt: 1,
      outcome: 'HELD',
      correlationId: 'Q-200',
      causationId: null,
      errorMessage: null,
      actor: 'ops-alice',
      reason: 'MANUAL: Credit check',
      createdAt: '2026-12-09T12:05:00Z',
    },
  ],
};

describe('SagaObservabilityComponent', () => {
  let fixture: ComponentFixture<SagaObservabilityComponent>;
  let component: SagaObservabilityComponent;
  let listSagas: ReturnType<typeof vi.fn>;
  let getSagaDetail: ReturnType<typeof vi.fn>;
  let manualResume: ReturnType<typeof vi.fn>;
  let manualCompensate: ReturnType<typeof vi.fn>;

  async function render(
    listImpl: () => ReturnType<SagaObservabilityService['listSagas']> = () =>
      of(MOCK_DASHBOARD),
  ) {
    listSagas = vi.fn(listImpl);
    getSagaDetail = vi.fn().mockReturnValue(of(MOCK_DETAIL));
    manualResume = vi.fn().mockReturnValue(
      of({
        ...MOCK_DETAIL,
        state: 'RUNNING',
        stuck: false,
        stuckDurationSeconds: 0,
      }),
    );
    manualCompensate = vi.fn().mockReturnValue(
      of({
        ...MOCK_DETAIL,
        state: 'COMPENSATING',
        compensationStep: 'SUBMIT_ORDER',
        compensationAttempt: 1,
      }),
    );

    await TestBed.configureTestingModule({
      imports: [SagaObservabilityComponent],
      providers: [
        provideNoopAnimations(),
        {
          provide: SagaObservabilityService,
          useValue: {
            listSagas,
            getSagaDetail,
            manualResume,
            manualCompensate,
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(SagaObservabilityComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;

  it('loads KPI summary, renders DataTable rows, and highlights stuck-saga alerts', async () => {
    await render();

    expect(listSagas).toHaveBeenCalledWith({ state: null, stuckOnly: false });
    expect(el().querySelector('[data-testid="saga-kpi-in-flight"]')?.textContent).toContain('1');
    expect(el().querySelector('[data-testid="saga-kpi-stuck"]')?.textContent).toContain('1');
    expect(el().querySelector('[data-testid="saga-kpi-threshold"]')?.textContent).toContain('15m');
    expect(el().querySelector('app-data-table')).toBeTruthy();
    expect(el().querySelector('[data-testid="saga-stuck-badge"]')?.textContent?.trim()).toBe('Stuck (20m)');
  });

  it('inspects a saga, displays step log timeline, requires operator reason, and invokes manualResume / manualCompensate', async () => {
    await render();

    const inspectBtn = el().querySelector<HTMLButtonElement>('[data-testid="saga-inspect-btn"]');
    inspectBtn?.click();
    fixture.detectChanges();

    expect(getSagaDetail).toHaveBeenCalledWith(STUCK_SAGA_ID);
    expect(el().querySelector('[data-testid="saga-detail-panel"]')).toBeTruthy();
    expect(el().querySelectorAll('[data-testid="saga-step-log-item"]')).toHaveLength(2);

    // Reason is required before manual interventions can submit
    const resumeBtn = el().querySelector<HTMLButtonElement>('[data-testid="saga-resume-btn"]');
    const compensateBtn = el().querySelector<HTMLButtonElement>('[data-testid="saga-compensate-btn"]');
    expect(resumeBtn?.disabled).toBe(true);
    expect(compensateBtn?.disabled).toBe(true);

    // Supply operator reason and resume
    component.actionReason.set('Credit check cleared by finance');
    fixture.detectChanges();
    expect(resumeBtn?.disabled).toBe(false);
    resumeBtn?.click();
    fixture.detectChanges();

    expect(manualResume).toHaveBeenCalledWith(
      STUCK_SAGA_ID,
      'Credit check cleared by finance',
    );
    expect(component.selectedDetail()?.state).toBe('RUNNING');
    expect(component.actionReason()).toBe('');

    // Supply operator reason and compensate
    component.actionReason.set('Ops rollback requested');
    fixture.detectChanges();
    compensateBtn?.click();
    fixture.detectChanges();

    expect(manualCompensate).toHaveBeenCalledWith(
      STUCK_SAGA_ID,
      'Ops rollback requested',
    );
    expect(component.selectedDetail()?.state).toBe('COMPENSATING');
  });

  it('handles 404/503 disabled-flag responses gracefully without crashing (opencrm.saga.enabled=false)', async () => {
    await render(() =>
      throwError(() => new HttpErrorResponse({ status: 404, statusText: 'Not Found' })),
    );

    expect(component.featureDisabled()).toBe(true);
    expect(el().querySelector('[data-testid="saga-disabled-banner"]')?.textContent).toContain(
      'opencrm.saga.enabled=false',
    );
    expect(el().querySelector('app-data-table')).toBeNull();
  });

  it('handles 503 service unavailable as disabled/unavailable banner gracefully', async () => {
    await render(() =>
      throwError(
        () => new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' }),
      ),
    );

    expect(component.featureDisabled()).toBe(true);
    expect(el().querySelector('[data-testid="saga-disabled-banner"]')).toBeTruthy();
  });
});

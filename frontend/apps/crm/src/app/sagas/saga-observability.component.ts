import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import {
  DataTableCellDefDirective,
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  CRM_STATUS_TONES,
  CrmStatusTone,
  CrmStatusToneName,
} from '@frontend/shared-models';
import {
  SAGA_STATES,
  SagaDashboardResponse,
  SagaDetailDto,
  SagaState,
  SagaSummaryDto,
} from './saga-observability.models';
import { SagaObservabilityService } from './saga-observability.service';

const STATE_TONES: Record<SagaState, CrmStatusToneName> = {
  RUNNING: 'info',
  ON_HOLD: 'warning',
  COMPENSATING: 'warning',
  NEEDS_ATTENTION: 'danger',
  COMPLETED: 'success',
  COMPENSATED: 'neutral',
};

interface SagaTableRow {
  id: string;
  quoteId: string;
  state: SagaState;
  stateTone: CrmStatusTone;
  activeStep: string;
  attempts: number;
  updatedAt: string;
  stuck: boolean;
  stuckLabel: string;
  actions: string;
  summary: SagaSummaryDto;
}

function formatDurationMinutes(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds <= 0) {
    return '0m';
  }
  const mins = Math.floor(seconds / 60);
  if (mins < 60) {
    return `${mins}m`;
  }
  const hours = Math.floor(mins / 60);
  const remMins = mins % 60;
  return remMins > 0 ? `${hours}h ${remMins}m` : `${hours}h`;
}

function extractErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof HttpErrorResponse) {
    const body = err.error as { message?: string; errorCode?: string } | null;
    const msg = body?.message || err.message || fallback;
    return body?.errorCode ? `${msg} [${body.errorCode}]` : msg;
  }
  const e = err as { message?: string } | null;
  return e?.message || fallback;
}

function isDisabledOrUnavailable(err: unknown): boolean {
  if (err instanceof HttpErrorResponse) {
    return err.status === 404 || err.status === 503 || err.status === 0;
  }
  const status = (err as { status?: number } | null)?.status;
  return status === 404 || status === 503 || status === 0;
}

/**
 * Standalone DRG-507 (`SAGA-03`) Quote-to-Revenue Saga Observability Dashboard.
 * Uses Angular signals + shared `DataTableComponent` (zero NgRx) and handles disabled
 * `opencrm.saga.enabled=false` (`404`/`503`) gracefully.
 */
@Component({
  selector: 'app-saga-observability',
  standalone: true,
  imports: [
    DatePipe,
    FormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    DataTableCellDefDirective,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="quote" tone="info" icon="monitoring" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Saga Observability"
        subtitle="Quote-to-Revenue orchestration monitor and audited ops interventions"
      >
        <div actions>
          <button
            mat-stroked-button
            type="button"
            data-testid="saga-refresh-btn"
            (click)="loadDashboard()"
            [disabled]="loading() || actionBusy()"
          >
            <mat-icon>refresh</mat-icon>
            Refresh
          </button>
        </div>
      </app-page-header>

      @if (featureDisabled()) {
        <div
          class="disabled-banner"
          role="status"
          data-testid="saga-disabled-banner"
        >
          <mat-icon aria-hidden="true">info</mat-icon>
          <div class="disabled-copy">
            <strong>Saga observability is disabled</strong>
            <p>
              The order-service saga observability API returned unavailable/not found
              (<code>opencrm.saga.enabled=false</code> by default). Enable the saga orchestration
              flag in order-service once outbox relay prerequisites hold.
            </p>
          </div>
          <button mat-stroked-button type="button" (click)="loadDashboard()">
            Retry
          </button>
        </div>
      } @else {
        @if (error(); as err) {
          <div class="error-banner" role="alert" data-testid="saga-error-banner">
            <mat-icon>error_outline</mat-icon>
            <span>{{ err }}</span>
            <button mat-button type="button" (click)="loadDashboard()">Retry</button>
          </div>
        }

        <section class="kpi-grid" aria-label="Saga observability summary">
          <article class="kpi-card" data-testid="saga-kpi-in-flight">
            <span class="kpi-label">In-Flight</span>
            <strong class="kpi-value">{{ dashboard()?.inFlightCount ?? 0 }}</strong>
          </article>
          <article
            class="kpi-card"
            [class.kpi-alert]="(dashboard()?.stuckCount ?? 0) > 0"
            data-testid="saga-kpi-stuck"
          >
            <span class="kpi-label">Stuck Alerts</span>
            <strong class="kpi-value">{{ dashboard()?.stuckCount ?? 0 }}</strong>
          </article>
          <article class="kpi-card" data-testid="saga-kpi-compensating">
            <span class="kpi-label">Compensating</span>
            <strong class="kpi-value">{{ dashboard()?.compensatingCount ?? 0 }}</strong>
          </article>
          <article class="kpi-card" data-testid="saga-kpi-threshold">
            <span class="kpi-label">Stuck Alert Threshold</span>
            <strong class="kpi-value">{{ thresholdLabel() }}</strong>
          </article>
        </section>

        <section class="filter-bar" aria-label="Saga filters">
          <mat-form-field appearance="outline" class="state-filter">
            <mat-label>State</mat-label>
            <mat-select
              data-testid="saga-state-filter"
              [value]="selectedState()"
              (selectionChange)="onStateChange($event.value)"
            >
              <mat-option [value]="null">All states</mat-option>
              @for (st of sagaStates; track st) {
                <mat-option [value]="st">{{ st }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <mat-checkbox
            data-testid="saga-stuck-only-toggle"
            [checked]="stuckOnly()"
            (change)="onStuckOnlyChange($event.checked)"
          >
            Stuck alerts only
          </mat-checkbox>
        </section>

        @if (loading() && tableRows().length === 0) {
          <div class="loading" role="status" aria-live="polite">
            <mat-spinner diameter="40" aria-label="Loading sagas" />
          </div>
        } @else if (!loading() && readConfirmed() && tableRows().length === 0) {
          <app-empty-state
            icon="monitoring"
            title="No matching sagas"
            message="Quote-to-Revenue saga instances matching the current filters will appear here."
          />
        } @else if (tableRows().length > 0) {
          <app-data-table
            [columns]="columns"
            [data]="tableRows()"
            [loading]="loading()"
            [clickable]="false"
            tableLabel="Quote-to-Revenue sagas"
          >
            <ng-template appDataTableCell="state" let-row>
              <span
                class="status-pill"
                [style.--pill-fill]="row.stateTone.container"
                [style.--pill-tone]="row.stateTone.ink"
              >
                {{ row.state }}
              </span>
            </ng-template>

            <ng-template appDataTableCell="updatedAt" let-row>
              {{ row.updatedAt | date: 'short' }}
            </ng-template>

            <ng-template appDataTableCell="stuckLabel" let-row>
              @if (row.stuck) {
                <span class="stuck-badge" data-testid="saga-stuck-badge">
                  {{ row.stuckLabel }}
                </span>
              } @else {
                <span class="healthy-label">Healthy</span>
              }
            </ng-template>

            <ng-template appDataTableCell="actions" let-row>
              <button
                mat-stroked-button
                type="button"
                data-testid="saga-inspect-btn"
                (click)="inspectSaga(row.id)"
                [disabled]="detailLoading() && selectedSagaId() === row.id"
              >
                <mat-icon>visibility</mat-icon>
                Inspect
              </button>
            </ng-template>
          </app-data-table>
        }

        @if (selectedDetail(); as detail) {
          <section
            class="detail-panel"
            data-testid="saga-detail-panel"
            aria-label="Saga detail and step log timeline"
          >
            <div class="detail-header">
              <div>
                <h2 class="detail-title">
                  Saga {{ detail.id }} · Quote {{ detail.quoteId }} ({{ detail.state }})
                </h2>
                <p class="detail-subtitle">
                  Step: {{ detail.compensationStep || detail.currentStep || '—' }} ·
                  Attempt: {{ detail.compensationStep ? detail.compensationAttempt : detail.currentAttempt }}
                  @if (detail.holdReason) {
                    · Hold: {{ detail.holdReason }}
                  }
                  @if (detail.lastError) {
                    · Last error: {{ detail.lastError }}
                  }
                </p>
              </div>
              <button
                mat-button
                type="button"
                data-testid="saga-close-detail-btn"
                (click)="closeDetail()"
              >
                <mat-icon>close</mat-icon>
                Close
              </button>
            </div>

            @if (detailError(); as dErr) {
              <div class="error-banner" role="alert" data-testid="saga-detail-error">
                <mat-icon>error_outline</mat-icon>
                <span>{{ dErr }}</span>
              </div>
            }

            <h3 class="section-heading">Step Log Timeline ({{ detail.stepLogs.length }})</h3>
            @if (detail.stepLogs.length === 0) {
              <p class="empty-copy">No step log entries recorded yet.</p>
            } @else {
              <ol class="timeline" data-testid="saga-step-log-list">
                @for (entry of detail.stepLogs; track entry.id) {
                  <li class="timeline-item" data-testid="saga-step-log-item">
                    <div class="timeline-head">
                      <strong>{{ entry.step }}</strong>
                      <span class="timeline-chip">{{ entry.direction }}</span>
                      <span class="timeline-chip">{{ entry.outcome }}</span>
                      <span>Attempt #{{ entry.attempt }}</span>
                      <span>{{ entry.createdAt | date: 'medium' }}</span>
                    </div>
                    @if (entry.actor || entry.reason || entry.errorMessage) {
                      <div class="timeline-meta">
                        @if (entry.actor) {
                          <span>Actor: {{ entry.actor }}</span>
                        }
                        @if (entry.reason) {
                          <span>Reason: {{ entry.reason }}</span>
                        }
                        @if (entry.errorMessage) {
                          <span class="error-text">Error: {{ entry.errorMessage }}</span>
                        }
                      </div>
                    }
                  </li>
                }
              </ol>
            }

            @if (canManuallyIntervene(detail)) {
              <div class="manual-actions" data-testid="saga-manual-actions">
                <h3 class="section-heading">Audited Manual Intervention (BC-20)</h3>
                <mat-form-field appearance="outline" class="reason-field">
                  <mat-label>Operator reason (required)</mat-label>
                  <textarea
                    matInput
                    rows="2"
                    name="sagaActionReason"
                    data-testid="saga-action-reason"
                    [ngModel]="actionReason()"
                    (ngModelChange)="actionReason.set($event)"
                    placeholder="Document why manual resume or compensation is required…"
                    [disabled]="actionBusy()"
                  ></textarea>
                </mat-form-field>

                @if (actionError(); as aErr) {
                  <div class="error-banner" role="alert" data-testid="saga-action-error">
                    <mat-icon>error_outline</mat-icon>
                    <span>{{ aErr }}</span>
                  </div>
                }

                <div class="action-buttons">
                  <button
                    mat-flat-button
                    color="primary"
                    type="button"
                    data-testid="saga-resume-btn"
                    [disabled]="actionBusy() || !actionReason().trim()"
                    (click)="onManualResume()"
                  >
                    <mat-icon>play_arrow</mat-icon>
                    Resume saga
                  </button>
                  <button
                    mat-flat-button
                    color="warn"
                    type="button"
                    data-testid="saga-compensate-btn"
                    [disabled]="actionBusy() || !actionReason().trim() || !canCompensate(detail)"
                    (click)="onManualCompensate()"
                  >
                    <mat-icon>undo</mat-icon>
                    Compensate saga
                  </button>
                </div>
              </div>
            }
          </section>
        }
      }
    </app-list-view>
  `,
  styles: [
    `
      .disabled-banner {
        display: flex;
        align-items: flex-start;
        gap: var(--crm-space-md, 12px);
        margin: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-info-container, #e8f1ff);
        color: var(--crm-color-ink, #181818);
      }

      .disabled-copy {
        flex: 1;
      }

      .disabled-copy p {
        margin: var(--crm-space-xs, 4px) 0 0;
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .kpi-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
        gap: var(--crm-space-md, 12px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
      }

      .kpi-card {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-xs, 4px);
        padding: var(--crm-space-md, 12px);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-surface, #ffffff);
      }

      .kpi-card.kpi-alert {
        border-color: var(--crm-color-danger, #ba0517);
        background: var(--crm-color-danger-container, #feded8);
      }

      .kpi-label {
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .kpi-value {
        font-size: 1.25rem;
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .filter-bar {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-md, 12px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-sm, 8px);
      }

      .state-filter {
        min-width: 200px;
      }

      .loading {
        display: flex;
        justify-content: center;
        padding: var(--crm-space-xxl, 32px);
      }

      .status-pill {
        display: inline-flex;
        align-items: center;
        height: 22px;
        padding: 0 var(--crm-space-sm, 8px);
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--pill-fill);
        box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--pill-tone) 35%, transparent);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        white-space: nowrap;
      }

      .stuck-badge {
        display: inline-flex;
        align-items: center;
        padding: 2px var(--crm-space-sm, 8px);
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        white-space: nowrap;
      }

      .healthy-label {
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .detail-panel {
        margin: var(--crm-space-md, 12px) var(--crm-space-lg, 16px) var(--crm-space-lg, 16px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-surface, #ffffff);
      }

      .detail-header {
        display: flex;
        justify-content: space-between;
        align-items: flex-start;
        gap: var(--crm-space-md, 12px);
      }

      .detail-title {
        margin: 0;
        font-size: var(--crm-font-size-md, 1rem);
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .detail-subtitle {
        margin: var(--crm-space-xs, 4px) 0 0;
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .section-heading {
        margin: var(--crm-space-md, 12px) 0 var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-sm, 0.875rem);
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .timeline {
        list-style: none;
        padding: 0;
        margin: 0;
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-sm, 8px);
      }

      .timeline-item {
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-sm, 4px);
        background: var(--crm-color-surface-subtle, #f7f8fa);
      }

      .timeline-head {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-xs, 0.75rem);
      }

      .timeline-chip {
        padding: 1px 6px;
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--crm-color-line, #e5e5e5);
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .timeline-meta {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
        margin-top: var(--crm-space-xs, 4px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .error-text {
        color: var(--crm-color-danger, #ba0517);
      }

      .manual-actions {
        margin-top: var(--crm-space-md, 12px);
        padding-top: var(--crm-space-md, 12px);
        border-top: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .reason-field {
        width: 100%;
      }

      .action-buttons {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        justify-content: flex-end;
      }

      .empty-copy {
        color: var(--crm-color-ink-muted, #5c5c5c);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }
    `,
  ],
})
export class SagaObservabilityComponent implements OnInit {
  private readonly service = inject(SagaObservabilityService);

  readonly sagaStates = SAGA_STATES;
  readonly columns: TableColumn[] = [
    { key: 'quoteId', header: 'Quote', sortable: false },
    { key: 'state', header: 'State', sortable: false },
    { key: 'activeStep', header: 'Step', sortable: false },
    { key: 'attempts', header: 'Attempts', sortable: false },
    { key: 'updatedAt', header: 'Updated', sortable: false },
    { key: 'stuckLabel', header: 'Alert', sortable: false },
    { key: 'actions', header: 'Actions', sortable: false },
  ];

  readonly dashboard = signal<SagaDashboardResponse | null>(null);
  readonly loading = signal(false);
  readonly readConfirmed = signal(false);
  readonly featureDisabled = signal(false);
  readonly error = signal<string | null>(null);

  readonly selectedState = signal<SagaState | null>(null);
  readonly stuckOnly = signal(false);

  readonly selectedSagaId = signal<string | null>(null);
  readonly selectedDetail = signal<SagaDetailDto | null>(null);
  readonly detailLoading = signal(false);
  readonly detailError = signal<string | null>(null);

  readonly actionReason = signal('');
  readonly actionBusy = signal(false);
  readonly actionError = signal<string | null>(null);

  readonly tableRows = computed<SagaTableRow[]>(() =>
    (this.dashboard()?.sagas ?? []).map((summary) => ({
      id: summary.id,
      quoteId: summary.quoteId,
      state: summary.state,
      stateTone: CRM_STATUS_TONES[STATE_TONES[summary.state] ?? 'neutral'],
      activeStep: summary.compensationStep || summary.currentStep || '—',
      attempts: summary.compensationStep
        ? summary.compensationAttempt
        : summary.currentAttempt,
      updatedAt: summary.updatedAt,
      stuck: summary.stuck,
      stuckLabel: summary.stuck
        ? `Stuck (${formatDurationMinutes(summary.stuckDurationSeconds)})`
        : 'Healthy',
      actions: '',
      summary,
    })),
  );

  readonly listMeta = computed(() =>
    listViewMeta(this.dashboard()?.sagas.length ?? 0),
  );

  readonly thresholdLabel = computed(() => {
    const secs = this.dashboard()?.stuckAlertThresholdSeconds ?? 900;
    return formatDurationMinutes(secs);
  });

  ngOnInit(): void {
    this.loadDashboard();
  }

  loadDashboard(): void {
    this.loading.set(true);
    this.error.set(null);
    this.featureDisabled.set(false);
    this.service
      .listSagas({
        state: this.selectedState(),
        stuckOnly: this.stuckOnly(),
      })
      .subscribe({
        next: (response) => {
          this.loading.set(false);
          this.readConfirmed.set(true);
          this.dashboard.set(response);
        },
        error: (err) => {
          this.loading.set(false);
          if (isDisabledOrUnavailable(err)) {
            this.featureDisabled.set(true);
            this.dashboard.set(null);
            return;
          }
          this.error.set(
            extractErrorMessage(err, 'Saga observability dashboard could not be loaded.'),
          );
        },
      });
  }

  onStateChange(state: SagaState | null): void {
    this.selectedState.set(state);
    this.loadDashboard();
  }

  onStuckOnlyChange(checked: boolean): void {
    this.stuckOnly.set(checked);
    this.loadDashboard();
  }

  inspectSaga(sagaId: string): void {
    this.selectedSagaId.set(sagaId);
    this.detailLoading.set(true);
    this.detailError.set(null);
    this.actionError.set(null);
    this.actionReason.set('');
    this.service.getSagaDetail(sagaId).subscribe({
      next: (detail) => {
        this.detailLoading.set(false);
        this.selectedDetail.set(detail);
      },
      error: (err) => {
        this.detailLoading.set(false);
        this.detailError.set(
          extractErrorMessage(err, 'Saga detail could not be loaded.'),
        );
      },
    });
  }

  closeDetail(): void {
    this.selectedSagaId.set(null);
    this.selectedDetail.set(null);
    this.detailError.set(null);
    this.actionError.set(null);
    this.actionReason.set('');
  }

  canManuallyIntervene(detail: SagaDetailDto): boolean {
    return detail.state !== 'COMPLETED' && detail.state !== 'COMPENSATED';
  }

  canCompensate(detail: SagaDetailDto): boolean {
    if (!this.canManuallyIntervene(detail) || detail.state === 'COMPENSATING') {
      return false;
    }
    return !detail.completedSteps.includes('CREATE_BILLING_SCHEDULE');
  }

  onManualResume(): void {
    const detail = this.selectedDetail();
    const reason = this.actionReason().trim();
    if (!detail || !reason || this.actionBusy()) {
      return;
    }
    this.actionError.set(null);
    this.actionBusy.set(true);
    this.service.manualResume(detail.id, reason).subscribe({
      next: (updated) => {
        this.actionBusy.set(false);
        this.actionReason.set('');
        this.selectedDetail.set(updated);
        this.loadDashboard();
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(
          extractErrorMessage(err, 'Manual saga resume failed.'),
        );
      },
    });
  }

  onManualCompensate(): void {
    const detail = this.selectedDetail();
    const reason = this.actionReason().trim();
    if (!detail || !reason || this.actionBusy() || !this.canCompensate(detail)) {
      return;
    }
    this.actionError.set(null);
    this.actionBusy.set(true);
    this.service.manualCompensate(detail.id, reason).subscribe({
      next: (updated) => {
        this.actionBusy.set(false);
        this.actionReason.set('');
        this.selectedDetail.set(updated);
        this.loadDashboard();
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(
          extractErrorMessage(err, 'Manual saga compensation failed.'),
        );
      },
    });
  }
}

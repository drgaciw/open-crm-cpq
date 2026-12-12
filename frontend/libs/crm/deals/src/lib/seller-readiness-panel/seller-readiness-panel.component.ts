import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Subscription, finalize } from 'rxjs';
import {
  ContributingFactDto,
  SellerReadinessAssessmentDto,
  SellerReadinessResponseDto,
} from '@frontend/shared-models';
import { DealService } from '../deal.service';
import {
  OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE,
  dealActionErrorMessage,
} from '../deal-action-error';

interface ResolvedReadinessView {
  readinessScore: number;
  readinessLabel: string;
  targetType: string;
  targetName: string | null;
  horizon: string;
  evidenceAgeDays: number | null;
  calibratedOutcomeModelApproved: boolean;
  forecastProbabilityUnchanged: boolean;
  closeWonGuard: string;
  acceptedQuoteLinked: boolean | null;
  contributingFacts: ContributingFactDto[];
  missingItems: string[];
  nextPlaybookQuestion: string | null;
}

@Component({
  selector: 'app-seller-readiness-panel',
  standalone: true,
  imports: [
    DatePipe,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatChipsModule,
    MatProgressSpinnerModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="readiness-card" data-testid="seller-readiness-panel">
      <mat-card-header class="readiness-header">
        <div class="readiness-title-group">
          <mat-icon class="readiness-header-icon" aria-hidden="true">fact_check</mat-icon>
          <div>
            <mat-card-title data-testid="readiness-title">
              {{ view()?.readinessLabel || 'Qualification Readiness' }}
            </mat-card-title>
            <mat-card-subtitle>
              Actionable opportunity qualification signals — separate from forecast probability and weighted pipeline
            </mat-card-subtitle>
          </div>
        </div>
        <button
          mat-stroked-button
          type="button"
          class="readiness-refresh-btn"
          data-testid="readiness-refresh"
          [disabled]="loading()"
          (click)="reload()"
        >
          <mat-icon>refresh</mat-icon>
          Refresh
        </button>
      </mat-card-header>

      <mat-card-content class="readiness-content">
        @if (loading()) {
          <div class="readiness-state" role="status" aria-live="polite" data-testid="readiness-loading">
            <mat-spinner diameter="28" aria-label="Loading seller readiness"></mat-spinner>
            <span>Loading qualification readiness…</span>
          </div>
        } @else if (forbidden()) {
          <div class="readiness-alert readiness-alert--forbidden" role="alert" data-testid="readiness-forbidden">
            <mat-icon aria-hidden="true">lock</mat-icon>
            <span>You do not have permission to view seller qualification readiness for this opportunity.</span>
          </div>
        } @else if (error(); as errorMsg) {
          <div class="readiness-alert readiness-alert--error" role="alert" data-testid="readiness-error">
            <mat-icon aria-hidden="true">error_outline</mat-icon>
            <span>{{ errorMsg }}</span>
            <button mat-button type="button" data-testid="readiness-retry" (click)="reload()">Retry</button>
          </div>
        } @else if (view(); as data) {
          <div class="readiness-summary-row">
            <div class="readiness-score-block" data-testid="readiness-score-block">
              <span class="readiness-score-value" data-testid="readiness-score">
                {{ data.readinessScore }} / 100
              </span>
              <span class="readiness-score-caption" data-testid="readiness-label">
                {{ data.readinessLabel }} (not a win probability)
              </span>
            </div>

            <div class="readiness-meta-grid">
              <div class="readiness-meta-item" data-testid="readiness-target">
                <span class="readiness-meta-label">Target</span>
                <span class="readiness-meta-value">
                  {{ formatTarget(data.targetType, data.targetName) }}
                </span>
              </div>
              <div class="readiness-meta-item" data-testid="readiness-horizon">
                <span class="readiness-meta-label">Time horizon</span>
                <span class="readiness-meta-value">{{ data.horizon }}</span>
              </div>
              <div class="readiness-meta-item" data-testid="readiness-evidence-age">
                <span class="readiness-meta-label">Evidence age</span>
                <span class="readiness-meta-value">{{ formatEvidenceAge(data.evidenceAgeDays) }}</span>
              </div>
            </div>
          </div>

          @if (!data.calibratedOutcomeModelApproved) {
            <div
              class="readiness-separation-badge"
              role="note"
              data-testid="readiness-uncalibrated-badge"
            >
              <mat-icon aria-hidden="true">info</mat-icon>
              <span>
                Qualification readiness only (calibrated outcome model not approved): opportunity forecast
                probability and weighted pipeline totals remain unchanged.
              </span>
            </div>
          }

          @if (data.nextPlaybookQuestion) {
            <div class="readiness-playbook" data-testid="readiness-playbook-question">
              <div class="readiness-section-heading">
                <mat-icon aria-hidden="true">help_outline</mat-icon>
                <span>Next playbook question</span>
              </div>
              <p class="readiness-playbook-text">{{ data.nextPlaybookQuestion }}</p>
            </div>
          }

          <div class="readiness-columns">
            <section class="readiness-section" aria-label="Contributing qualification facts" data-testid="readiness-facts">
              <h3 class="readiness-section-title">Contributing facts</h3>
              @if (data.contributingFacts.length > 0) {
                <ul class="readiness-fact-list">
                  @for (fact of data.contributingFacts; track fact.code) {
                    <li class="readiness-fact-item" [attr.data-fact-code]="fact.code">
                      <div class="readiness-fact-main">
                        <span class="readiness-fact-summary">{{ fact.summary }}</span>
                        <span class="readiness-fact-points">+{{ fact.pointsAwarded }} pts</span>
                      </div>
                      @if (fact.observedAt) {
                        <span class="readiness-fact-meta">
                          Observed {{ fact.observedAt | date: 'mediumDate' }}
                        </span>
                      }
                    </li>
                  }
                </ul>
              } @else {
                <p class="readiness-muted">No verified qualification facts recorded yet.</p>
              }
            </section>

            <section class="readiness-section" aria-label="Missing qualification items" data-testid="readiness-missing-items">
              <h3 class="readiness-section-title">Missing evidence (unverified, not negative)</h3>
              @if (data.missingItems.length > 0) {
                <ul class="readiness-missing-list">
                  @for (item of data.missingItems; track item) {
                    <li class="readiness-missing-item">
                      <mat-icon aria-hidden="true">radio_button_unchecked</mat-icon>
                      <span>{{ item }}</span>
                    </li>
                  }
                </ul>
              } @else {
                <p class="readiness-muted">All tracked qualification inputs are present.</p>
              }
            </section>
          </div>

          <div class="readiness-close-guard" data-testid="readiness-close-won-guard">
            <mat-icon aria-hidden="true">verified_user</mat-icon>
            <span>
              Close-won guard: <code>{{ data.closeWonGuard }}</code> —
              @if (data.acceptedQuoteLinked === true) {
                an accepted quote is on file for this opportunity.
              } @else {
                an accepted quote is required before this opportunity can be marked Won.
              }
            </span>
          </div>
        } @else {
          <div class="readiness-state readiness-state--empty" role="status" data-testid="readiness-empty">
            <mat-icon aria-hidden="true">pending_actions</mat-icon>
            <span>No qualification readiness evidence is available yet for this opportunity.</span>
          </div>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    :host {
      display: block;
    }
    .readiness-card {
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
    }
    .readiness-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--crm-space-md, 12px);
      flex-wrap: wrap;
    }
    .readiness-title-group {
      display: flex;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
    }
    .readiness-header-icon {
      color: var(--crm-color-brand, #066afe);
    }
    .readiness-content {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-md, 12px);
      padding-top: var(--crm-space-sm, 8px);
    }
    .readiness-state {
      display: flex;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      padding: var(--crm-space-md, 12px);
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-alert {
      display: flex;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
      border-radius: var(--crm-radius-md, 8px);
      font-size: 0.875rem;
    }
    .readiness-alert--forbidden {
      background: var(--crm-color-warning-container, #fff4ce);
      color: var(--crm-color-warning-ink, #7a4f01);
    }
    .readiness-alert--error {
      background: var(--crm-color-danger-container, #feded8);
      color: var(--crm-color-danger, #ba0517);
    }
    .readiness-summary-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--crm-space-lg, 16px);
      padding: var(--crm-space-md, 12px);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-surface-subtle, #f7f9fc);
      border: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .readiness-score-block {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
    .readiness-score-value {
      font-size: 1.5rem;
      font-weight: 700;
      color: var(--crm-color-ink, #181818);
    }
    .readiness-score-caption {
      font-size: 0.75rem;
      font-weight: 600;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-meta-grid {
      display: flex;
      flex-wrap: wrap;
      gap: var(--crm-space-lg, 16px);
    }
    .readiness-meta-item {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
    .readiness-meta-label {
      font-size: 0.75rem;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-meta-value {
      font-size: 0.875rem;
      font-weight: 600;
      color: var(--crm-color-ink, #181818);
    }
    .readiness-separation-badge {
      display: flex;
      align-items: flex-start;
      gap: var(--crm-space-sm, 8px);
      padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-info-container, #e8f3ff);
      color: var(--crm-color-ink, #181818);
      font-size: 0.8125rem;
    }
    .readiness-playbook {
      padding: var(--crm-space-md, 12px);
      border-radius: var(--crm-radius-md, 8px);
      border-left: 4px solid var(--crm-color-brand, #066afe);
      background: var(--crm-color-surface-subtle, #f7f9fc);
    }
    .readiness-section-heading {
      display: flex;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
      font-size: 0.75rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.03em;
      color: var(--crm-color-brand, #066afe);
      margin-bottom: var(--crm-space-xs, 4px);
    }
    .readiness-playbook-text {
      margin: 0;
      font-size: 0.9375rem;
      font-weight: 600;
      color: var(--crm-color-ink, #181818);
    }
    .readiness-columns {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
      gap: var(--crm-space-lg, 16px);
    }
    .readiness-section-title {
      margin: 0 0 var(--crm-space-sm, 8px);
      font-size: 0.8125rem;
      font-weight: 600;
      color: var(--crm-color-ink, #181818);
    }
    .readiness-fact-list,
    .readiness-missing-list {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xs, 6px);
    }
    .readiness-fact-item {
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: var(--crm-space-xs, 6px) var(--crm-space-sm, 8px);
      border-radius: var(--crm-radius-sm, 6px);
      border: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .readiness-fact-main {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      font-size: 0.8125rem;
    }
    .readiness-fact-points {
      font-weight: 600;
      color: var(--crm-color-success, #2e844a);
      white-space: nowrap;
    }
    .readiness-fact-meta {
      font-size: 0.75rem;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-missing-item {
      display: flex;
      align-items: center;
      gap: var(--crm-space-xs, 6px);
      padding: var(--crm-space-xs, 6px) var(--crm-space-sm, 8px);
      border-radius: var(--crm-radius-sm, 6px);
      border: 1px dashed var(--crm-color-line, #c9c9c9);
      font-size: 0.8125rem;
      color: var(--crm-color-ink, #181818);
    }
    .readiness-missing-item mat-icon {
      font-size: 16px;
      width: 16px;
      height: 16px;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-muted {
      margin: 0;
      font-size: 0.8125rem;
      font-style: italic;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-close-guard {
      display: flex;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      padding-top: var(--crm-space-sm, 8px);
      border-top: 1px solid var(--crm-color-line, #e5e5e5);
      font-size: 0.8125rem;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .readiness-close-guard mat-icon {
      font-size: 18px;
      width: 18px;
      height: 18px;
      color: var(--crm-color-brand, #066afe);
    }
  `,
})
export class SellerReadinessPanelComponent {
  private readonly dealService = inject(DealService);
  private readonly destroyRef = inject(DestroyRef);

  readonly dealId = input<number | null | undefined>(undefined);
  readonly leadId = input<number | null | undefined>(undefined);
  readonly horizon = input<string | null | undefined>(undefined);
  readonly autoLoad = input<boolean>(true);

  readonly loading = signal(false);
  readonly forbidden = signal(false);
  readonly error = signal<string | null>(null);
  readonly response = signal<SellerReadinessResponseDto | null>(null);

  readonly view = computed<ResolvedReadinessView | null>(() => {
    const res = this.response();
    if (!res) {
      return null;
    }
    const primary: SellerReadinessAssessmentDto | undefined =
      Array.isArray(res.assessments) && res.assessments.length > 0 ? res.assessments[0] : undefined;
    const score = res.readinessScore ?? primary?.readinessScore ?? null;
    if (score === null || score === undefined) {
      return null;
    }
    return {
      readinessScore: score,
      readinessLabel: res.readinessLabel || primary?.readinessLabel || 'Qualification Readiness',
      targetType: primary?.targetType || res.targetType || 'OPPORTUNITY',
      targetName: primary?.targetName ?? null,
      horizon: primary?.horizon || res.horizon || 'CURRENT_QUARTER',
      evidenceAgeDays: res.evidenceAgeDays ?? primary?.evidenceAgeDays ?? null,
      calibratedOutcomeModelApproved:
        res.calibratedOutcomeModelApproved ?? primary?.calibratedOutcomeModelApproved ?? false,
      forecastProbabilityUnchanged:
        res.forecastProbabilityUnchanged ?? primary?.forecastProbabilityUnchanged ?? true,
      closeWonGuard:
        res.closeWonGuard || primary?.closeWonGuard || OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE,
      acceptedQuoteLinked: primary ? primary.acceptedQuoteLinked : null,
      contributingFacts:
        res.contributingFacts && res.contributingFacts.length > 0
          ? res.contributingFacts
          : (primary?.contributingFacts ?? []),
      missingItems:
        res.missingItems && res.missingItems.length > 0
          ? res.missingItems
          : (primary?.missingItems ?? []),
      nextPlaybookQuestion: res.nextPlaybookQuestion ?? primary?.nextPlaybookQuestion ?? null,
    };
  });

  private activeRequest?: Subscription;
  private requestSeq = 0;

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.activeRequest?.unsubscribe();
    });

    effect(() => {
      const shouldLoad = this.autoLoad();
      const dealId = this.dealId();
      const leadId = this.leadId();
      const horizon = this.horizon();
      if (!shouldLoad) {
        return;
      }
      untracked(() => this.fetchReadiness(dealId, leadId, horizon));
    });
  }

  reload(): void {
    this.fetchReadiness(this.dealId(), this.leadId(), this.horizon());
  }

  formatTarget(targetType: string, targetName: string | null): string {
    const label = targetType === 'DEAL' || targetType === 'OPPORTUNITY' ? 'Opportunity' : targetType;
    return targetName ? `${label} — ${targetName}` : label;
  }

  formatEvidenceAge(days: number | null): string {
    if (days === null || days === undefined) {
      return '—';
    }
    if (days === 0) {
      return '0 days (today)';
    }
    return days === 1 ? '1 day' : `${days} days`;
  }

  private fetchReadiness(
    dealId: number | null | undefined,
    leadId: number | null | undefined,
    horizon: string | null | undefined,
  ): void {
    if (typeof this.dealService.getSellerReadiness !== 'function') {
      return;
    }
    const seq = ++this.requestSeq;
    this.activeRequest?.unsubscribe();
    this.loading.set(true);
    this.forbidden.set(false);
    this.error.set(null);

    this.activeRequest = this.dealService
      .getSellerReadiness({ dealId, leadId, horizon })
      .pipe(
        finalize(() => {
          if (this.requestSeq === seq) {
            this.loading.set(false);
          }
        }),
      )
      .subscribe({
        next: (raw) => {
          if (this.requestSeq !== seq) {
            return;
          }
          const unwrapped = unwrapReadinessEnvelope(raw);
          this.response.set(unwrapped);
        },
        error: (err: unknown) => {
          if (this.requestSeq !== seq) {
            return;
          }
          this.response.set(null);
          const status = readHttpStatus(err);
          if (status === 403) {
            this.forbidden.set(true);
            return;
          }
          this.error.set(
            dealActionErrorMessage(err, 'Unable to load seller qualification readiness'),
          );
        },
      });
  }
}

function readHttpStatus(err: unknown): number | null {
  if (err != null && typeof err === 'object' && 'status' in err) {
    const status = (err as { status?: unknown }).status;
    return typeof status === 'number' ? status : null;
  }
  return null;
}

function unwrapReadinessEnvelope(raw: unknown): SellerReadinessResponseDto | null {
  if (raw == null || typeof raw !== 'object') {
    return null;
  }
  if ('data' in raw && (raw as { data?: unknown }).data && typeof (raw as { data?: unknown }).data === 'object') {
    return (raw as { data: SellerReadinessResponseDto }).data;
  }
  return raw as SellerReadinessResponseDto;
}

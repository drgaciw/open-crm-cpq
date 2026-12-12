import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  output,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatChipsModule } from '@angular/material/chips';
import { MatDividerModule } from '@angular/material/divider';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import {
  APPROVED_DECISION_ACTION_LABELS,
  DISMISSAL_QUALITY_REASON_LABELS,
  DecisionInboxAction,
  DecisionReviewCardView,
  DismissalQualityReason,
  StaleRevisionConflictView,
  SubmitDecisionInboxActionRequest,
  approvedDecisionActionLabel,
} from './decision-inbox.models';

/**
 * Embeddable DRG-1074 (N6.1..N6.3) Angular Material + Signals Decision Review Card.
 *
 * - Strictly separates Business Rule Result from Model Advice.
 * - Maps action-ID-only model output to static approved labels (zero synthesized rationale text).
 * - Renders only permitted actions for the caller's authority (never auto-invokes actions).
 * - Displays authorized evidence only and notices redacted count without leaking restricted metadata.
 * - Blocks submission when stale or conflicted and surfaces exact revision diffs.
 * - Captures separate dismissal evaluation-quality reasons on DISMISS.
 */
@Component({
  selector: 'cpq-decision-review-card',
  standalone: true,
  imports: [
    DatePipe,
    FormsModule,
    MatButtonModule,
    MatCardModule,
    MatChipsModule,
    MatDividerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="decision-review-card" data-testid="decision-review-card">
      <mat-card-header>
        <mat-card-title data-testid="decision-question">
          {{ card().decisionQuestion }}
        </mat-card-title>
        <mat-card-subtitle>
          {{ card().subjectType }} #{{ card().subjectId }} · Rev {{ card().subjectRevision }}
          · Status: <strong data-testid="card-status">{{ effectiveStatus() }}</strong>
          · Expires: <span data-testid="card-expiry">{{ card().expiresAt | date: 'medium' }}</span>
        </mat-card-subtitle>
      </mat-card-header>

      <mat-card-content>
        @if (isStaleOrConflicted()) {
          <div class="stale-banner" role="alert" data-testid="stale-revision-banner">
            <mat-icon aria-hidden="true">warning</mat-icon>
            <div>
              <strong>Stale revision — actions blocked.</strong>
              @if (staleConflict(); as conflict) {
                <span>
                  Expected rev {{ conflict.expectedSubjectRevision }}, current rev
                  {{ conflict.currentSubjectRevision }}.
                </span>
              }
            </div>
          </div>
        }

        <div class="verdict-grid">
          <section class="panel business-rule-panel" data-testid="business-rule-panel">
            <h4>Business Rule Result</h4>
            <p class="verdict-value" data-testid="business-rule-verdict">
              {{ card().businessRuleResult.verdict }}
              @if (card().businessRuleResult.requiredTier) {
                <span>({{ card().businessRuleResult.requiredTier }})</span>
              }
            </p>
            <div class="reason-chips" data-testid="business-rule-reasons">
              @for (code of card().businessRuleResult.reasonCodes; track code) {
                <mat-chip>{{ code }}</mat-chip>
              }
            </div>
          </section>

          <section class="panel model-advice-panel" data-testid="model-advice-panel">
            <h4>Model Advice (Advisory Only · Never Auto-Invoked)</h4>
            <p class="advice-label" data-testid="model-advice-label">
              {{ resolvedModelActionLabel() }}
            </p>
            <p class="advice-meta" data-testid="model-advice-meta">
              Action ID: <code>{{ card().modelAdvice.recommendedActionId ?? 'NONE' }}</code>
              @if (card().modelAdvice.modelId) {
                · Model: {{ card().modelAdvice.modelId }}
              }
            </p>
          </section>
        </div>

        <mat-divider />

        @if (activeRevisionDiff().length > 0) {
          <section class="section" data-testid="revision-diff-section">
            <h4>Changes Since Previous Revision</h4>
            <ul>
              @for (diff of activeRevisionDiff(); track diff.field) {
                <li>
                  <strong>{{ diff.field }}</strong>:
                  <span>{{ diff.previousValue ?? '—' }}</span> →
                  <span>{{ diff.currentValue ?? '—' }}</span>
                </li>
              }
            </ul>
          </section>
        }

        <section class="section" data-testid="evidence-section">
          <h4>Authorized Source Evidence</h4>
          @if (card().authorizedEvidence.length === 0) {
            <p class="muted">No authorized citations available for your role.</p>
          } @else {
            <ul>
              @for (cit of card().authorizedEvidence; track cit.citationId) {
                <li data-testid="evidence-citation">
                  <strong>{{ cit.title }}</strong> (<code>{{ cit.documentRef }}</code>)
                  @if (cit.excerpt) {
                    <span> — {{ cit.excerpt }}</span>
                  }
                </li>
              }
            </ul>
          }
          @if (card().redactedEvidenceCount > 0) {
            <p class="muted" data-testid="redacted-evidence-notice">
              {{ card().redactedEvidenceCount }} restricted source citation(s) hidden due to access permissions.
            </p>
          }
        </section>

        @if (card().missingInformation.length > 0) {
          <section class="section" data-testid="missing-info-section">
            <h4>Missing Information</h4>
            <ul>
              @for (item of card().missingInformation; track item) {
                <li>{{ item }}</li>
              }
            </ul>
          </section>
        }

        @if (card().alternatives.length > 0) {
          <section class="section" data-testid="alternatives-section">
            <h4>Alternatives</h4>
            <ul>
              @for (alt of card().alternatives; track alt) {
                <li>{{ alt }}</li>
              }
            </ul>
          </section>
        }

        @if (dismissPanelOpen()) {
          <section class="dismiss-panel" data-testid="dismiss-quality-panel">
            <h4>Dismissal Reason (Evaluation Quality Telemetry)</h4>
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Select quality reason</mat-label>
              <mat-select
                [ngModel]="selectedDismissalReason()"
                (ngModelChange)="selectedDismissalReason.set($event)"
                data-testid="dismissal-reason-select"
              >
                @for (entry of dismissalReasonEntries; track entry.code) {
                  <mat-option [value]="entry.code">{{ entry.label }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Optional note</mat-label>
              <input
                matInput
                [ngModel]="comment()"
                (ngModelChange)="comment.set($event)"
                data-testid="dismissal-note-input"
              />
            </mat-form-field>
            <div class="dismiss-actions">
              <button
                mat-stroked-button
                type="button"
                (click)="dismissPanelOpen.set(false)"
              >
                Cancel
              </button>
              <button
                mat-flat-button
                color="warn"
                type="button"
                data-testid="confirm-dismiss-btn"
                [disabled]="!selectedDismissalReason() || !canSubmit()"
                (click)="emitAction('DISMISS')"
              >
                Confirm Dismiss
              </button>
            </div>
          </section>
        }
      </mat-card-content>

      <mat-card-actions data-testid="permitted-actions-bar">
        @for (action of card().permittedActions; track action) {
          @if (action === 'DISMISS') {
            <button
              mat-stroked-button
              type="button"
              [attr.data-testid]="'action-btn-' + action"
              [disabled]="!canSubmit()"
              (click)="dismissPanelOpen.set(true)"
            >
              {{ labelFor(action) }}
            </button>
          } @else {
            <button
              mat-flat-button
              color="primary"
              type="button"
              [attr.data-testid]="'action-btn-' + action"
              [disabled]="!canSubmit()"
              (click)="emitAction(action)"
            >
              {{ labelFor(action) }}
            </button>
          }
        }
      </mat-card-actions>
    </mat-card>
  `,
  styles: [
    `
      .decision-review-card {
        margin-bottom: 1rem;
      }
      .verdict-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
        gap: 1rem;
        margin: 0.75rem 0;
      }
      .panel {
        padding: 0.75rem;
        border-radius: 8px;
        border: 1px solid rgba(0, 0, 0, 0.12);
      }
      .stale-banner {
        display: flex;
        align-items: center;
        gap: 0.5rem;
        padding: 0.75rem;
        border-radius: 6px;
        background: #fff3cd;
        color: #664d03;
        margin-bottom: 0.75rem;
      }
      .section {
        margin-top: 0.75rem;
      }
      .muted {
        opacity: 0.75;
        font-size: 0.875rem;
      }
      .full-width {
        width: 100%;
      }
      .dismiss-actions {
        display: flex;
        gap: 0.5rem;
        justify-content: flex-end;
      }
    `,
  ],
})
export class DecisionReviewCardComponent {
  readonly card = input.required<DecisionReviewCardView>();
  readonly submitting = input<boolean>(false);
  readonly staleConflict = input<StaleRevisionConflictView | null>(null);

  readonly actionSubmitted = output<SubmitDecisionInboxActionRequest>();

  readonly dismissPanelOpen = signal(false);
  readonly selectedDismissalReason = signal<DismissalQualityReason | null>(null);
  readonly comment = signal('');

  /** Cached per (cardId, subjectRevision, action) so duplicate clicks replay the exact same idempotencyKey (N6.2). */
  private readonly idempotencyKeys = new Map<string, string>();

  readonly dismissalReasonEntries = (
    Object.entries(DISMISSAL_QUALITY_REASON_LABELS) as [
      DismissalQualityReason,
      string,
    ][]
  ).map(([code, label]) => ({ code, label }));

  readonly effectiveStatus = computed(() =>
    this.staleConflict() ? 'STALE' : this.card().status,
  );

  readonly isStaleOrConflicted = computed(
    () => this.effectiveStatus() === 'STALE' || this.staleConflict() !== null,
  );

  readonly canSubmit = computed(
    () =>
      !this.submitting() &&
      !this.isStaleOrConflicted() &&
      this.card().status === 'OPEN',
  );

  readonly resolvedModelActionLabel = computed(() => {
    const advice = this.card().modelAdvice;
    return (
      advice.approvedActionLabel ||
      approvedDecisionActionLabel(advice.recommendedActionId)
    );
  });

  readonly activeRevisionDiff = computed(() => {
    const conflictDiff = this.staleConflict()?.revisionDiff;
    return conflictDiff && conflictDiff.length > 0
      ? conflictDiff
      : this.card().revisionDiff;
  });

  labelFor(action: DecisionInboxAction): string {
    return APPROVED_DECISION_ACTION_LABELS[action] ?? action;
  }

  emitAction(action: DecisionInboxAction): void {
    if (!this.canSubmit()) {
      return;
    }
    if (action === 'DISMISS' && !this.selectedDismissalReason()) {
      return;
    }
    const c = this.card();
    const cacheKey = `${c.cardId}:${c.subjectRevision}:${action}`;
    let idemKey = this.idempotencyKeys.get(cacheKey);
    if (!idemKey) {
      idemKey = `inbox-${c.cardId}-rev${c.subjectRevision}-${action}`;
      this.idempotencyKeys.set(cacheKey, idemKey);
    }

    this.actionSubmitted.emit({
      action,
      expectedSubjectRevision: c.subjectRevision,
      idempotencyKey: idemKey,
      dismissalReasonCode:
        action === 'DISMISS' ? this.selectedDismissalReason() : null,
      comment: this.comment().trim() || null,
    });
  }
}

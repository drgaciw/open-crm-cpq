import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { PercentPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import type { Subscription } from 'rxjs';
import {
  APPROVAL_TIER_LABELS,
  type ApprovalTier,
  type JevSuggestionEnvelope,
  QUOTE_APPROVAL_STATE_LABELS,
  QUOTE_STATUS_LABELS,
  type QuoteDto,
  isApprovalTier,
} from '@frontend/shared-models';
import type { WizardRefusal, WizardState } from '../../wizard-state';
import {
  type WizardApprovalAction,
  WizardApprovalAdapter,
  classifyConflict,
  formatStageError,
  isConflictError,
} from './wizard-approval.adapter';

const BLOCKING_REFUSAL_MESSAGES: Record<WizardRefusal, string> = {
  STALE_PRICE: 'Pricing is stale or not yet calculated. Recalculate pricing before approval or acceptance.',
  VERSION_CHANGED: 'Quote version changed on the server. Reload the quote before taking action.',
  APPROVAL_PENDING: 'Approval is pending in the Approvals inbox. Wait for an approval decision before continuing.',
  APPROVAL_REJECTED: 'Approval was rejected. Review and revise the quote before resubmitting.',
  QUOTE_CLOSED: 'This quote is closed and read-only. Return to Opportunities or start a new quote.',
  INVALID_CONTEXT: 'Quote context is invalid. Reload or select a valid quote before continuing.',
};

/**
 * DRG-709 ([UI-CPQ-01.5]) Quote Wizard Approval & Acceptance stage.
 * Wraps QuoteService BFF lifecycle mutations only (zero direct `/api/v1/approvals/**` writes),
 * enforces strict status/refusal/staleness guards, surfaces explicit Pending/Ready/Rejected panels,
 * handles 409/403/503 conflicts and errors inline, and renders fail-open ADR-015 advisory suggestions.
 */
@Component({
  selector: 'cpq-wizard-approval-stage',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    PercentPipe,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
  ],
  template: `
    <section class="approval-stage" data-testid="wizard-approval-stage">
      <mat-card class="stage-card">
        <mat-card-content>
          <header class="stage-header">
            <div>
              <span class="stage-eyebrow">Approval &amp; Acceptance</span>
              <h2 class="stage-title" data-testid="approval-quote-heading">
                {{ quoteIdentifier() }}
              </h2>
            </div>
            <div class="status-chips">
              <span class="status-chip" data-testid="approval-status-label">
                {{ statusLabel() }}
              </span>
              @if (approvalStateLabel(); as stateText) {
                <span class="status-chip status-chip-muted" data-testid="approval-state-label">
                  Approval: {{ stateText }}
                </span>
              }
              @if (approvalTierLabel(); as tierText) {
                <span class="status-chip status-chip-muted" data-testid="approval-tier-label">
                  Tier: {{ tierText }}
                </span>
              }
            </div>
          </header>

          @if (conflictRefusal(); as conflict) {
            <div
              class="banner banner-conflict"
              role="alert"
              aria-live="assertive"
              data-testid="approval-conflict-banner"
            >
              <mat-icon aria-hidden="true">sync_problem</mat-icon>
              <div class="banner-body">
                <strong>Conflict detected ({{ conflict }})</strong>
                <span>{{ conflictCopy(conflict) }}</span>
              </div>
              <button
                mat-stroked-button
                type="button"
                (click)="onReload()"
                [disabled]="busy() || actionPending()"
                data-testid="approval-reload-btn"
              >
                <mat-icon>refresh</mat-icon>
                Reload quote
              </button>
            </div>
          }

          @if (errorMessage(); as errorText) {
            <div
              class="banner banner-error"
              role="alert"
              aria-live="assertive"
              data-testid="approval-error-banner"
            >
              <mat-icon aria-hidden="true">error_outline</mat-icon>
              <div class="banner-body">
                <span>{{ errorText }}</span>
                <div class="inline-links">
                  <a [routerLink]="['/approvals']">Open Approvals</a>
                  <a [routerLink]="['/quotes', quote().id]">View Quote</a>
                </div>
              </div>
            </div>
          }

          @if (hasBlockingNotice()) {
            <div
              class="banner banner-warning"
              role="status"
              aria-live="polite"
              data-testid="approval-blocking-notice"
            >
              <mat-icon aria-hidden="true">warning_amber</mat-icon>
              <div class="banner-body">
                <strong>Actions blocked</strong>
                <span>{{ blockingNoticeMessage() }}</span>
              </div>
            </div>
          }

          @if (isPendingPanelVisible()) {
            <div
              class="status-panel panel-pending"
              role="status"
              aria-live="polite"
              data-testid="approval-pending-panel"
            >
              <mat-icon aria-hidden="true">hourglass_top</mat-icon>
              <div class="panel-body">
                <h3>Approval pending in Approvals inbox</h3>
                <p>
                  This quote is awaiting a decision in the Approvals inbox. Pending approvals are
                  decided in Approvals rather than inline on the wizard.
                </p>
                <div class="inline-links">
                  <a [routerLink]="['/approvals']">Review in Approvals</a>
                  <a [routerLink]="['/quotes', quote().id]">Open Quote Workspace</a>
                </div>
              </div>
            </div>
          }

          @if (isReadyPanelVisible()) {
            <div
              class="status-panel panel-ready"
              role="status"
              aria-live="polite"
              data-testid="approval-ready-panel"
            >
              <mat-icon aria-hidden="true">verified</mat-icon>
              <div class="panel-body">
                <h3>Approved and ready for customer handoff</h3>
                <p>
                  @if (quote().status === 'APPROVED') {
                    Send the approved quote to the customer or record customer acceptance directly.
                  } @else {
                    This quote has been sent to the customer and is ready to be marked Accepted.
                  }
                </p>
              </div>
            </div>
          }

          @if (isRejectedPanelVisible()) {
            <div
              class="status-panel panel-rejected"
              role="status"
              aria-live="polite"
              data-testid="approval-rejected-panel"
            >
              <mat-icon aria-hidden="true">gpp_bad</mat-icon>
              <div class="panel-body">
                <h3>Approval rejected</h3>
                <p>
                  This quote was rejected during approval. Review feedback in Approvals or open the
                  quote workspace to revise pricing and resubmit.
                </p>
                <div class="inline-links">
                  <a [routerLink]="['/quotes', quote().id]">Review Quote</a>
                  <a [routerLink]="['/approvals']">View Approvals</a>
                </div>
              </div>
            </div>
          }

          @if (canShowAdvisoryControls()) {
            <div class="advisory-row" data-testid="approval-advisory-section">
              <button
                mat-stroked-button
                type="button"
                (click)="onLoadTierSuggestion()"
                [disabled]="tierSuggestionLoading() || busy()"
                data-testid="approval-advisory-btn"
              >
                <mat-icon>tips_and_updates</mat-icon>
                @if (tierSuggestionLoading()) {
                  Checking advisory tier…
                } @else {
                  Check advisory tier
                }
              </button>

              @if (readySuggestion(); as suggestion) {
                <div
                  class="advisory-badge"
                  role="note"
                  data-testid="approval-advisory-badge"
                >
                  <span class="advisory-pill">Advisory</span>
                  <span>
                    Suggested tier:
                    <strong>{{ formatTierLabel(suggestion.value) }}</strong>
                    ({{ suggestion.confidence | percent: '1.0-0' }} confidence — advisory only, never a decision)
                  </span>
                </div>
              }
            </div>
          }

          @if (showRejectReasonField()) {
            <div class="reject-reason-box">
              <mat-form-field appearance="outline" class="reject-reason-field">
                <mat-label>Rejection reason (optional)</mat-label>
                <input
                  matInput
                  type="text"
                  [value]="rejectReason()"
                  [disabled]="!canApproveReject()"
                  (input)="onRejectReasonInput($event)"
                  placeholder="Add optional context for rejection"
                  data-testid="approval-reject-reason-input"
                />
              </mat-form-field>
            </div>
          }

          <div class="action-bar" data-testid="approval-actions">
            <button
              mat-flat-button
              color="primary"
              type="button"
              [disabled]="!canSubmit()"
              (click)="onSubmit()"
              data-testid="approval-submit-btn"
            >
              <mat-icon>send</mat-icon>
              Submit for Approval
            </button>

            <button
              mat-stroked-button
              color="primary"
              type="button"
              [disabled]="!canApproveReject()"
              (click)="onApprove()"
              data-testid="approval-approve-btn"
            >
              <mat-icon>check_circle</mat-icon>
              Approve
            </button>

            <button
              mat-stroked-button
              color="warn"
              type="button"
              [disabled]="!canApproveReject()"
              (click)="onReject()"
              data-testid="approval-reject-btn"
            >
              <mat-icon>cancel</mat-icon>
              Reject
            </button>

            <button
              mat-flat-button
              color="primary"
              type="button"
              [disabled]="!canSend()"
              (click)="onSend()"
              data-testid="approval-send-btn"
            >
              <mat-icon>outgoing_mail</mat-icon>
              Send Quote
            </button>

            <button
              mat-flat-button
              color="primary"
              type="button"
              [disabled]="!canAccept()"
              (click)="onAccept()"
              data-testid="approval-accept-btn"
            >
              <mat-icon>done_all</mat-icon>
              Accept Quote
            </button>

            @if (actionPending()) {
              <span class="pending-indicator" role="status" aria-live="polite">
                <mat-spinner diameter="18" aria-label="Updating quote status"></mat-spinner>
                <span>Updating…</span>
              </span>
            }
          </div>

          <footer class="stage-links">
            <a
              mat-stroked-button
              [routerLink]="['/approvals']"
              data-testid="approval-link-approvals"
            >
              <mat-icon>fact_check</mat-icon>
              Approvals Inbox
            </a>
            <a
              mat-stroked-button
              [routerLink]="['/quotes', quote().id]"
              data-testid="approval-link-quote"
            >
              <mat-icon>open_in_new</mat-icon>
              View Quote
            </a>
          </footer>
        </mat-card-content>
      </mat-card>
    </section>
  `,
  styles: [
    `
      .approval-stage { display: flex; flex-direction: column; gap: var(--crm-space-4, 1rem); }
      .stage-header { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: var(--crm-space-3, 0.75rem); margin-bottom: var(--crm-space-3, 0.75rem); }
      .stage-eyebrow { font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--crm-color-text-muted, #475569); }
      .stage-title { margin: 0.125rem 0 0; font-size: 1.15rem; color: var(--crm-color-text, #0f172a); }
      .status-chips, .action-bar, .stage-links { display: flex; flex-wrap: wrap; align-items: center; gap: var(--crm-space-2, 0.5rem); }
      .status-chip { padding: 0.25rem 0.65rem; border-radius: 999px; background: var(--crm-color-surface-muted, #e2e8f0); color: var(--crm-color-text, #0f172a); font-size: 0.8rem; font-weight: 600; }
      .status-chip-muted { background: var(--crm-color-surface-subtle, #f1f5f9); color: var(--crm-color-text-muted, #334155); }
      .banner, .status-panel { display: flex; align-items: flex-start; gap: var(--crm-space-3, 0.75rem); padding: 0.75rem 1rem; border-radius: var(--crm-radius-md, 0.5rem); margin-bottom: var(--crm-space-3, 0.75rem); }
      .banner-body, .panel-body { display: flex; flex-direction: column; gap: 0.25rem; flex: 1; }
      .panel-body h3, .panel-body p { margin: 0; }
      .panel-body h3 { font-size: 0.95rem; }
      .banner-conflict, .banner-warning, .panel-pending { background: var(--crm-color-warning-bg, #fef3c7); border: 1px solid var(--crm-color-warning-border, #f59e0b); color: var(--crm-color-warning-ink, #78350f); }
      .banner-error, .panel-rejected { background: var(--crm-color-danger-bg, #fef2f2); border: 1px solid var(--crm-color-danger-border, #ef4444); color: var(--crm-color-danger-ink, #991b1b); }
      .panel-ready { background: var(--crm-color-success-bg, #ecfdf5); border: 1px solid var(--crm-color-success-border, #10b981); color: var(--crm-color-success-ink, #065f46); }
      .inline-links { display: flex; flex-wrap: wrap; gap: var(--crm-space-3, 0.75rem); margin-top: 0.25rem; }
      .inline-links a { color: inherit; font-weight: 600; text-decoration: underline; }
      .advisory-row { display: flex; flex-wrap: wrap; align-items: center; gap: var(--crm-space-3, 0.75rem); margin-bottom: var(--crm-space-3, 0.75rem); }
      .advisory-badge { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 0.5rem; padding: 0.375rem 0.75rem; border-radius: var(--crm-radius-sm, 0.375rem); background: var(--crm-color-info-bg, #eff6ff); border: 1px solid var(--crm-color-info-border, #93c5fd); color: var(--crm-color-info-ink, #1e3a8a); font-size: 0.85rem; }
      .advisory-pill { padding: 0.1rem 0.45rem; border-radius: 999px; background: var(--crm-color-primary, #0176d3); color: #fff; font-size: 0.7rem; font-weight: 700; text-transform: uppercase; }
      .reject-reason-box { margin-bottom: var(--crm-space-2, 0.5rem); }
      .reject-reason-field { width: 100%; max-width: 28rem; }
      .stage-links { margin-top: var(--crm-space-3, 0.75rem); padding-top: var(--crm-space-3, 0.75rem); border-top: 1px solid var(--crm-color-border, #e2e8f0); }
      .pending-indicator { display: inline-flex; align-items: center; gap: 0.5rem; color: var(--crm-color-text-muted, #475569); font-size: 0.85rem; }
    `,
  ],
})
export class WizardApprovalStageComponent {
  private readonly adapter = inject(WizardApprovalAdapter);
  private readonly destroyRef = inject(DestroyRef);

  readonly quote = input.required<QuoteDto>();
  readonly wizardState = input.required<WizardState>();
  readonly busy = input<boolean>(false);

  readonly quoteUpdated = output<QuoteDto>();
  readonly reloadRequested = output<void>();
  readonly conflictDetected = output<unknown>();
  readonly stageError = output<string>();

  readonly actionPending = signal<boolean>(false);
  readonly activeAction = signal<WizardApprovalAction | null>(null);
  readonly rejectReason = signal<string>('');
  readonly conflictRefusal = signal<WizardRefusal | null>(null);
  readonly errorMessage = signal<string | null>(null);
  readonly tierSuggestion = signal<JevSuggestionEnvelope | null>(null);
  readonly tierSuggestionLoading = signal<boolean>(false);

  private activeSubscription?: Subscription;
  private suggestionSubscription?: Subscription;
  private lastQuoteId: number | null = null;

  readonly isLocked = computed<boolean>(
    () =>
      this.busy() ||
      this.actionPending() ||
      this.wizardState().stage === 'TERMINAL' ||
      this.wizardState().refusal === 'QUOTE_CLOSED',
  );

  readonly canSubmit = computed<boolean>(() => {
    const q = this.quote();
    const state = this.wizardState();
    return (
      !this.isLocked() &&
      q.status === 'DRAFT' &&
      state.refusal === null &&
      !q.rampScheduleStale &&
      (q.lineItems?.length ?? 0) > 0 &&
      q.totalAmount != null
    );
  });

  readonly canApproveReject = computed<boolean>(() => {
    const q = this.quote();
    const state = this.wizardState();
    return (
      !this.isLocked() &&
      q.status === 'IN_REVIEW' &&
      state.refusal === null &&
      !q.rampScheduleStale
    );
  });

  readonly canSend = computed<boolean>(() => {
    const q = this.quote();
    const state = this.wizardState();
    return (
      !this.isLocked() &&
      q.status === 'APPROVED' &&
      state.refusal === null &&
      !q.rampScheduleStale
    );
  });

  readonly canAccept = computed<boolean>(() => {
    const q = this.quote();
    const state = this.wizardState();
    return (
      !this.isLocked() &&
      (q.status === 'APPROVED' || q.status === 'SENT') &&
      state.refusal === null &&
      !q.rampScheduleStale
    );
  });

  readonly quoteIdentifier = computed<string>(() => {
    const q = this.quote();
    return q.quoteNumber ?? `#${q.id}`;
  });

  readonly statusLabel = computed<string>(() => {
    const status = this.quote().status;
    return QUOTE_STATUS_LABELS[status] ?? status;
  });

  readonly approvalStateLabel = computed<string | null>(() => {
    const state = this.quote().approvalState;
    if (!state) {
      return null;
    }
    return QUOTE_APPROVAL_STATE_LABELS[state] ?? state;
  });

  readonly approvalTierLabel = computed<string | null>(() => {
    const tier = this.quote().approvalTier;
    return tier ? this.formatTierLabel(tier) : null;
  });

  readonly isPendingPanelVisible = computed<boolean>(() => {
    const q = this.quote();
    return (
      q.status === 'PENDING_APPROVAL' ||
      q.approvalState === 'PENDING' ||
      this.wizardState().refusal === 'APPROVAL_PENDING'
    );
  });

  readonly isReadyPanelVisible = computed<boolean>(() => {
    const status = this.quote().status;
    return status === 'APPROVED' || status === 'SENT';
  });

  readonly isRejectedPanelVisible = computed<boolean>(() => {
    const q = this.quote();
    return (
      q.status === 'REJECTED' ||
      q.approvalState === 'REJECTED' ||
      this.wizardState().refusal === 'APPROVAL_REJECTED'
    );
  });

  readonly hasBlockingNotice = computed<boolean>(
    () => this.wizardState().refusal !== null || this.quote().rampScheduleStale === true,
  );

  readonly blockingNoticeMessage = computed<string>(() => {
    const refusal = this.wizardState().refusal;
    if (this.quote().rampScheduleStale === true) {
      return 'Ramp schedule pricing is stale. Recalculate pricing before submitting, sending, or accepting this quote.';
    }
    return refusal ? BLOCKING_REFUSAL_MESSAGES[refusal] : '';
  });

  readonly showRejectReasonField = computed<boolean>(() => this.quote().status === 'IN_REVIEW');

  readonly canShowAdvisoryControls = computed<boolean>(
    () => this.wizardState().stage !== 'TERMINAL' && this.wizardState().refusal !== 'QUOTE_CLOSED',
  );

  readonly readySuggestion = computed(() => {
    const envelope = this.tierSuggestion();
    return envelope?.status === 'READY' && envelope.suggestion ? envelope.suggestion : null;
  });

  constructor() {
    effect(() => {
      const currentId = this.quote().id;
      if (this.lastQuoteId !== null && this.lastQuoteId !== currentId) {
        untracked(() => {
          this.tierSuggestion.set(null);
          this.rejectReason.set('');
          this.errorMessage.set(null);
          this.conflictRefusal.set(null);
        });
      }
      this.lastQuoteId = currentId;
    });

    this.destroyRef.onDestroy(() => {
      this.activeSubscription?.unsubscribe();
      this.suggestionSubscription?.unsubscribe();
    });
  }

  formatTierLabel(tier: string): string {
    return isApprovalTier(tier) ? APPROVAL_TIER_LABELS[tier as ApprovalTier] : tier;
  }

  conflictCopy(refusal: WizardRefusal): string {
    if (refusal === 'STALE_PRICE') {
      return 'Pricing or ramp schedules changed since this quote was calculated. Reload the quote and recalculate before continuing.';
    }
    return 'This quote was modified on the server (version changed). Reload the quote to see the latest server state.';
  }

  onRejectReasonInput(event: Event): void {
    const target = event.target as HTMLInputElement | null;
    this.rejectReason.set(target?.value ?? '');
  }

  onSubmit(): void {
    if (!this.canSubmit()) {
      return;
    }
    const currentQuote = this.quote();
    this.executeAction('submit', () =>
      this.adapter.submit(currentQuote.id, currentQuote.version ?? 0),
    );
  }

  onApprove(): void {
    if (!this.canApproveReject()) {
      return;
    }
    const quoteId = this.quote().id;
    this.executeAction('approve', () => this.adapter.approve(quoteId));
  }

  onReject(): void {
    if (!this.canApproveReject()) {
      return;
    }
    const quoteId = this.quote().id;
    const reason = this.rejectReason().trim();
    this.executeAction('reject', () =>
      this.adapter.reject(quoteId, reason.length > 0 ? reason : undefined),
    );
  }

  onSend(): void {
    if (!this.canSend()) {
      return;
    }
    const quoteId = this.quote().id;
    this.executeAction('send', () => this.adapter.send(quoteId));
  }

  onAccept(): void {
    if (!this.canAccept()) {
      return;
    }
    const quoteId = this.quote().id;
    this.executeAction('accept', () => this.adapter.accept(quoteId));
  }

  onReload(): void {
    this.reloadRequested.emit();
  }

  onLoadTierSuggestion(): void {
    if (this.tierSuggestionLoading() || this.busy()) {
      return;
    }
    this.suggestionSubscription?.unsubscribe();
    this.tierSuggestionLoading.set(true);
    const quoteId = this.quote().id;
    this.suggestionSubscription = this.adapter.getTierSuggestion(quoteId).subscribe({
      next: (envelope) => {
        this.tierSuggestionLoading.set(false);
        this.tierSuggestion.set(envelope);
      },
      error: () => {
        this.tierSuggestionLoading.set(false);
        this.tierSuggestion.set(null);
      },
    });
  }

  private executeAction(
    action: WizardApprovalAction,
    run: () => ReturnType<WizardApprovalAdapter['submit']>,
  ): void {
    if (this.actionPending() || this.busy()) {
      return;
    }
    this.activeSubscription?.unsubscribe();
    this.actionPending.set(true);
    this.activeAction.set(action);
    this.errorMessage.set(null);
    this.conflictRefusal.set(null);

    this.activeSubscription = run().subscribe({
      next: (updatedQuote) => {
        this.actionPending.set(false);
        this.activeAction.set(null);
        this.errorMessage.set(null);
        this.conflictRefusal.set(null);
        if (action === 'reject') {
          this.rejectReason.set('');
        }
        this.quoteUpdated.emit(updatedQuote);
      },
      error: (err: unknown) => {
        this.actionPending.set(false);
        this.activeAction.set(null);
        if (isConflictError(err)) {
          this.conflictRefusal.set(classifyConflict(err));
          this.conflictDetected.emit(err);
          return;
        }
        const formatted = formatStageError(err);
        this.errorMessage.set(formatted);
        this.stageError.emit(formatted);
      },
    });
  }
}

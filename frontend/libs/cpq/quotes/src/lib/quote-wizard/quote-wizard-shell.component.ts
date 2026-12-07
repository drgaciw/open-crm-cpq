import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  inject,
  signal,
  viewChildren,
} from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import type { QuoteCreateRequest, QuoteDto } from '@frontend/shared-models';
import { PageHeaderComponent } from '@frontend/shared-ui';
import { QuoteService } from '../quote.service';
import { QuoteWizardStateService } from './quote-wizard-state.service';
import type { WizardRefusal, WizardStage } from './wizard-state';
import {
  WizardEntryContext,
  parseEntryContext,
  parseQuoteIdParam,
} from './wizard-entry-context';
import { WizardConfigureStageComponent } from './stages/configure/wizard-configure-stage.component';
import { WizardPricingStageComponent } from './stages/pricing/wizard-pricing-stage.component';
import { WizardApprovalStageComponent } from './stages/approval/wizard-approval-stage.component';
import { WizardHandoffStageComponent } from './stages/handoff/wizard-handoff-stage.component';

export interface WizardStageMeta {
  readonly id: Exclude<WizardStage, 'TERMINAL'>;
  readonly stepNumber: number;
  readonly label: string;
  readonly summary: string;
}

export const WIZARD_STAGES: readonly WizardStageMeta[] = Object.freeze([
  { id: 'S1', stepNumber: 1, label: 'Context', summary: 'Confirm customer and source context before configuring lines.' },
  { id: 'S2', stepNumber: 2, label: 'Configure', summary: 'Add at least one line item in the quote workspace.' },
  { id: 'S3', stepNumber: 3, label: 'Price', summary: 'Calculate pricing so totals and schedules are current.' },
  { id: 'S4', stepNumber: 4, label: 'Review', summary: 'Review priced lines and submit when ready.' },
  { id: 'S5', stepNumber: 5, label: 'Approval', summary: 'Track approval routing until approved.' },
  { id: 'S6', stepNumber: 6, label: 'Accept & Handoff', summary: 'Send or accept the approved quote.' },
]);

const REFUSAL_COPY: Record<WizardRefusal, string> = {
  INVALID_CONTEXT: 'Quote context is missing or invalid. Choose a valid quote, opportunity, or lead before advancing.',
  VERSION_CHANGED: 'This quote changed on the server. Review the updated stage and acknowledge before advancing.',
  STALE_PRICE: 'Pricing is stale or not yet calculated. Recalculate pricing before advancing.',
  APPROVAL_PENDING: 'Approval is pending. Wait for approval decision before advancing.',
  APPROVAL_REJECTED: 'Approval was rejected. Reopen or revise the quote from the quote workspace.',
  QUOTE_CLOSED: 'This quote is closed and read-only. Start a new quote or return to Opportunities.',
};

function formatShellHttpError(err: unknown, fallback = 'Unable to create draft quote'): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.error?.errorCode || e?.errorCode;
  const message = e?.error?.message || e?.message || fallback;
  return code ? `${message} [${code}]` : message;
}

/**
 * DRG-706 / DRG-685 ([UI-CPQ-01]) guided quote wizard shell.
 * Wraps landed DRG-705 {@link QuoteWizardStateService} and mounts all 4 interactive stage components
 * (Configure, Pricing, Approval, Handoff) plus inline S1 draft quote creation under a single shell owner.
 */
@Component({
  selector: 'cpq-quote-wizard-shell',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [QuoteWizardStateService],
  imports: [
    CurrencyPipe,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatIconModule,
    MatProgressSpinnerModule,
    PageHeaderComponent,
    WizardConfigureStageComponent,
    WizardPricingStageComponent,
    WizardApprovalStageComponent,
    WizardHandoffStageComponent,
  ],
  template: `
    <div class="wizard-shell" data-testid="quote-wizard-shell">
      <app-page-header
        class="wizard-header"
        variant="record"
        objectLabel="Quote Wizard"
        icon="auto_fix_high"
        iconTone="info"
        [title]="headerTitle()"
      >
        <div actions class="header-actions">
          <a mat-stroked-button [routerLink]="['/quotes']" data-testid="wizard-back-quotes">
            <mat-icon>arrow_back</mat-icon>
            Back to Quotes
          </a>
          @if (activeQuoteId(); as qid) {
            <button
              mat-stroked-button
              type="button"
              (click)="onRefresh()"
              [disabled]="wizard.loading()"
              data-testid="wizard-refresh"
            >
              <mat-icon>refresh</mat-icon>
              Refresh
            </button>
            <a
              mat-stroked-button
              [routerLink]="['/quotes', qid]"
              data-testid="wizard-open-quote-detail"
            >
              <mat-icon>open_in_new</mat-icon>
              Open Quote
            </a>
          }
        </div>
      </app-page-header>

      <nav class="wizard-progress" aria-label="Quote wizard progress" data-testid="wizard-progress-nav">
        <ol class="wizard-steps">
          @for (step of stages; track step.id; let idx = $index) {
            <li class="wizard-step-item">
              <button
                #stepButton
                type="button"
                class="wizard-step-btn"
                [class.is-current]="isCurrentStage(step.id)"
                [class.is-complete]="isCompletedStage(idx)"
                [class.is-disabled]="isStepDisabled(idx)"
                [attr.aria-current]="isCurrentStage(step.id) ? 'step' : null"
                [attr.aria-disabled]="isStepDisabled(idx) ? 'true' : null"
                [attr.tabindex]="focusedStepIndex() === idx ? 0 : -1"
                [attr.data-testid]="'wizard-step-' + step.id"
                (focus)="focusedStepIndex.set(idx)"
                (keydown)="onStepKeydown($event, idx)"
                (click)="onSelectStep(step.id, idx)"
              >
                <span class="step-index" aria-hidden="true">{{ step.stepNumber }}</span>
                <span class="step-label">{{ step.label }}</span>
              </button>
            </li>
          }
        </ol>
      </nav>

      @if (navigationNotice(); as notice) {
        <div class="notice-banner" role="status" aria-live="polite" data-testid="wizard-nav-notice">
          <mat-icon aria-hidden="true">info</mat-icon>
          <span>{{ notice }}</span>
        </div>
      }

      @if (stageErrorMessage(); as stageErr) {
        <div
          class="stage-error-banner"
          role="alert"
          aria-live="polite"
          data-testid="wizard-stage-error-banner"
        >
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <span class="banner-copy">{{ stageErr }}</span>
          <button
            mat-stroked-button
            type="button"
            (click)="dismissStageError()"
            data-testid="wizard-stage-error-dismiss"
          >
            Dismiss
          </button>
        </div>
      }

      @if (wizard.loading() && wizard.quote() === null) {
        <mat-card class="state-card" role="status" aria-live="polite" data-testid="wizard-loading">
          <mat-card-content class="loading-body">
            <mat-spinner diameter="36" aria-label="Loading quote wizard state"></mat-spinner>
            <p>Loading server quote state…</p>
          </mat-card-content>
        </mat-card>
      } @else if (isUnavailable()) {
        <mat-card class="state-card state-unavailable" role="alert" aria-live="assertive" data-testid="wizard-unavailable">
          <mat-card-content>
            <div class="alert-heading">
              <mat-icon aria-hidden="true">cloud_off</mat-icon>
              <h2>Quote service is temporarily unavailable</h2>
            </div>
            <p>Unable to reach the quote service to verify wizard state. No changes have been applied.</p>
            <div class="recovery-actions">
              <button mat-flat-button color="primary" type="button" (click)="onRetry()" data-testid="wizard-retry">
                <mat-icon>refresh</mat-icon>
                Retry
              </button>
              <a mat-stroked-button [routerLink]="['/quotes']">Quotes</a>
              <a mat-stroked-button [routerLink]="['/deals']">Opportunities</a>
              <a mat-stroked-button [routerLink]="['/leads']">Leads</a>
            </div>
          </mat-card-content>
        </mat-card>
      } @else if (hasBlockingErrorState()) {
        <mat-card class="state-card state-error" role="alert" aria-live="polite" data-testid="wizard-error">
          <mat-card-content>
            <div class="alert-heading">
              <mat-icon aria-hidden="true">error_outline</mat-icon>
              <h2>{{ errorHeading() }}</h2>
            </div>
            <p>{{ errorMessage() }}</p>
            <div class="recovery-actions">
              @if (activeQuoteId() !== null) {
                <button mat-flat-button color="primary" type="button" (click)="onRetry()" data-testid="wizard-retry">
                  <mat-icon>refresh</mat-icon>
                  Retry
                </button>
              }
              <a mat-flat-button color="primary" [routerLink]="['/quotes', 'new']" data-testid="wizard-recovery-new-quote">
                Create Quote
              </a>
              <a mat-stroked-button [routerLink]="['/quotes']">Browse Quotes</a>
              <a mat-stroked-button [routerLink]="['/deals']">Browse Opportunities</a>
              <a mat-stroked-button [routerLink]="['/leads']">Browse Leads</a>
            </div>
          </mat-card-content>
        </mat-card>
      } @else {
        @if (showRefusalBanner()) {
          <div class="refusal-banner" role="alert" aria-live="polite" data-testid="wizard-refusal-banner">
            <mat-icon aria-hidden="true">warning_amber</mat-icon>
            <div class="refusal-copy">
              <strong data-testid="wizard-refusal-code">{{ effectiveRefusal() }}</strong>
              <span>{{ refusalMessage() }}</span>
            </div>
            @if (canAcknowledgeRefusal()) {
              <button
                mat-stroked-button
                type="button"
                (click)="onAcknowledge()"
                data-testid="wizard-acknowledge"
              >
                Acknowledge
              </button>
            }
          </div>
        }

        @if (wizard.stage() === 'TERMINAL') {
          <mat-card class="state-card state-terminal" data-testid="wizard-terminal-banner">
            <mat-card-content>
              <div class="alert-heading">
                <mat-icon aria-hidden="true">lock</mat-icon>
                <h2>Quote is in a terminal state ({{ wizard.quote()?.status }})</h2>
              </div>
              <p>{{ refusalMessage() }}</p>
              <div class="recovery-actions">
                @if (activeQuoteId(); as qid) {
                  <a mat-flat-button color="primary" [routerLink]="['/quotes', qid]">View Quote</a>
                }
                <a mat-stroked-button [routerLink]="['/quotes']">Quotes</a>
                <a mat-stroked-button [routerLink]="['/deals']">Opportunities</a>
              </div>
            </mat-card-content>
          </mat-card>

          @if (wizard.quote(); as terminalQuote) {
            <cpq-wizard-handoff-stage
              [quote]="terminalQuote"
              [wizardState]="wizard.state()"
              [busy]="wizard.loading()"
              (quoteUpdated)="onStageQuoteUpdated($event)"
              (reloadRequested)="onStageReloadRequested()"
              (conflictDetected)="onStageConflict($event)"
              (stageError)="onStageError($event)"
            />
          }
        } @else if (wizard.quote(); as quote) {
          <mat-card class="stage-card" data-testid="wizard-stage-panel">
            <mat-card-content>
              <div class="stage-header">
                <div>
                  <span class="stage-eyebrow">Stage {{ displayedStageMeta().stepNumber }} of {{ stages.length }}</span>
                  <h2 data-testid="wizard-stage-title">
                    {{ displayedStageMeta().id }} — {{ displayedStageMeta().label }}
                  </h2>
                </div>
                <span class="stage-status-chip" data-testid="wizard-quote-status">{{ quote.status }}</span>
              </div>
              <p class="stage-summary">{{ displayedStageMeta().summary }}</p>

              <dl class="quote-facts">
                <div>
                  <dt>Quote ID</dt>
                  <dd data-testid="wizard-quote-id">{{ quote.id }}</dd>
                </div>
                <div>
                  <dt>Version</dt>
                  <dd data-testid="wizard-quote-version">{{ wizard.state().version ?? '—' }}</dd>
                </div>
                <div>
                  <dt>Line Items</dt>
                  <dd data-testid="wizard-line-count">{{ wizard.state().lines.length }}</dd>
                </div>
                <div>
                  <dt>Total</dt>
                  <dd>
                    @if (quote.totalAmount !== undefined && quote.totalAmount !== null) {
                      {{ quote.totalAmount | currency:(quote.currency || 'USD') }}
                    } @else {
                      Not calculated
                    }
                  </dd>
                </div>
              </dl>

              <div class="stage-actions">
                <a
                  mat-stroked-button
                  [routerLink]="['/quotes', quote.id]"
                  data-testid="wizard-open-workspace"
                >
                  Open Quote Workspace
                </a>
                @if (viewedStage() !== null) {
                  <button
                    mat-stroked-button
                    type="button"
                    (click)="viewedStage.set(null)"
                    data-testid="wizard-return-current-stage"
                  >
                    Return to {{ currentStageMeta().id }} — {{ currentStageMeta().label }}
                  </button>
                }
                <button
                  mat-flat-button
                  color="primary"
                  type="button"
                  [disabled]="!canAdvance()"
                  (click)="onAdvance()"
                  data-testid="wizard-advance-btn"
                >
                  Continue
                </button>
              </div>
            </mat-card-content>
          </mat-card>

          @if (activeViewStage() === 'S2') {
            <cpq-wizard-configure-stage
              [quote]="quote"
              [wizardState]="wizard.state()"
              [busy]="wizard.loading()"
              (quoteUpdated)="onStageQuoteUpdated($event)"
              (reloadRequested)="onStageReloadRequested()"
              (conflictDetected)="onStageConflict($event)"
              (stageError)="onStageError($event)"
            />
          } @else if (activeViewStage() === 'S3' || (activeViewStage() === 'S4' && quote.status !== 'IN_REVIEW')) {
            <cpq-wizard-pricing-stage
              [quote]="quote"
              [wizardState]="wizard.state()"
              [busy]="wizard.loading()"
              (quoteUpdated)="onStageQuoteUpdated($event)"
              (reloadRequested)="onStageReloadRequested()"
              (conflictDetected)="onStageConflict($event)"
              (stageError)="onStageError($event)"
            />
          } @else if (
            (activeViewStage() === 'S4' && quote.status === 'IN_REVIEW') ||
            activeViewStage() === 'S5' ||
            activeViewStage() === 'S6'
          ) {
            <cpq-wizard-approval-stage
              [quote]="quote"
              [wizardState]="wizard.state()"
              [busy]="wizard.loading()"
              (quoteUpdated)="onStageQuoteUpdated($event)"
              (reloadRequested)="onStageReloadRequested()"
              (conflictDetected)="onStageConflict($event)"
              (stageError)="onStageError($event)"
            />
          }
        } @else {
          <mat-card class="stage-card" data-testid="wizard-empty-context">
            <mat-card-content>
              <div class="stage-header">
                <div>
                  <span class="stage-eyebrow">Stage 1 of {{ stages.length }}</span>
                  <h2 data-testid="wizard-stage-title">S1 — Context</h2>
                </div>
              </div>
              @if (entryContext().valid) {
                <p class="context-summary" data-testid="wizard-entry-summary">
                  {{ entrySummaryText() }}
                </p>
                <p class="stage-summary">
                  Create a server-backed draft quote from this validated context to enter Stage 2 (Configure).
                </p>
              } @else {
                <p class="stage-summary">
                  No quote is selected yet. Start a draft quote below or pick an existing Opportunity, Lead, or Quote.
                </p>
              }

              <form
                class="s1-create-form"
                (submit)="onCreateDraftQuote($event)"
                data-testid="wizard-s1-create-form"
              >
                <div class="s1-field-grid">
                  <label class="s1-field">
                    <span>Quote Name</span>
                    <input
                      type="text"
                      required
                      [value]="s1Name()"
                      [disabled]="creatingDraft()"
                      placeholder="e.g. Acme Annual Renewal"
                      data-testid="wizard-s1-name-input"
                      (input)="onS1NameInput($event)"
                    />
                  </label>
                  <label class="s1-field">
                    <span>Customer External ID</span>
                    <input
                      type="text"
                      required
                      [value]="s1CustomerExternalId()"
                      [disabled]="creatingDraft()"
                      placeholder="e.g. CUST-100"
                      data-testid="wizard-s1-customer-input"
                      (input)="onS1CustomerInput($event)"
                    />
                  </label>
                  <label class="s1-field">
                    <span>Currency</span>
                    <input
                      type="text"
                      maxlength="3"
                      [value]="s1Currency()"
                      [disabled]="creatingDraft()"
                      data-testid="wizard-s1-currency-input"
                      (input)="onS1CurrencyInput($event)"
                    />
                  </label>
                  <label class="s1-field">
                    <span>Duration (Months)</span>
                    <input
                      type="number"
                      min="1"
                      step="1"
                      [value]="s1DurationMonths()"
                      [disabled]="creatingDraft()"
                      data-testid="wizard-s1-duration-input"
                      (input)="onS1DurationInput($event)"
                    />
                  </label>
                </div>
                <div class="recovery-actions">
                  <button
                    mat-flat-button
                    color="primary"
                    type="submit"
                    [disabled]="!canCreateDraft()"
                    data-testid="wizard-s1-create-btn"
                  >
                    <mat-icon>add</mat-icon>
                    Create Draft Quote
                  </button>
                  <a
                    mat-stroked-button
                    [routerLink]="['/quotes', 'new']"
                    [queryParams]="createQuoteQueryParams()"
                    data-testid="wizard-create-quote"
                  >
                    Create Quote
                  </a>
                  <a mat-stroked-button [routerLink]="['/deals']" data-testid="wizard-link-opportunities">
                    Browse Opportunities
                  </a>
                  <a mat-stroked-button [routerLink]="['/leads']" data-testid="wizard-link-leads">
                    Browse Leads
                  </a>
                  <a mat-stroked-button [routerLink]="['/quotes']" data-testid="wizard-link-quotes">
                    Browse Quotes
                  </a>
                  <button
                    mat-stroked-button
                    type="button"
                    [disabled]="!canAdvance()"
                    (click)="onAdvance()"
                    data-testid="wizard-advance-btn"
                  >
                    Continue
                  </button>
                </div>
              </form>
            </mat-card-content>
          </mat-card>
        }
      }
    </div>
  `,
  styles: [`
    .wizard-shell { display: flex; flex-direction: column; gap: var(--crm-space-4, 1rem); padding: var(--crm-space-4, 1rem); }
    .header-actions, .recovery-actions, .stage-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--crm-space-2, 0.5rem); }
    .wizard-progress { background: var(--crm-color-surface, #fff); border: 1px solid var(--crm-color-border, #e2e8f0); border-radius: var(--crm-radius-md, 0.5rem); padding: var(--crm-space-3, 0.75rem); }
    .wizard-steps { display: grid; grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); gap: var(--crm-space-2, 0.5rem); list-style: none; margin: 0; padding: 0; }
    .wizard-step-btn { width: 100%; display: flex; align-items: center; gap: 0.5rem; padding: 0.5rem 0.75rem; border-radius: var(--crm-radius-sm, 0.375rem); border: 1px solid var(--crm-color-border, #cbd5e1); background: transparent; color: var(--crm-color-text, #0f172a); cursor: pointer; font: inherit; text-align: left; }
    .wizard-step-btn:focus-visible { outline: 2px solid var(--crm-color-primary, #0176d3); outline-offset: 2px; }
    .wizard-step-btn.is-current { border-color: var(--crm-color-primary, #0176d3); background: var(--crm-color-primary-subtle, rgba(1, 118, 211, 0.08)); font-weight: 600; }
    .wizard-step-btn.is-complete { border-color: var(--crm-color-success, #2e844a); }
    .wizard-step-btn.is-disabled { opacity: 0.55; cursor: not-allowed; }
    .step-index { display: inline-flex; align-items: center; justify-content: center; width: 1.5rem; height: 1.5rem; border-radius: 999px; background: var(--crm-color-surface-muted, #f1f5f9); font-size: 0.8rem; font-weight: 600; flex-shrink: 0; }
    .wizard-step-btn.is-current .step-index { background: var(--crm-color-primary, #0176d3); color: var(--crm-color-on-primary, #fff); }
    .refusal-banner, .notice-banner, .stage-error-banner { display: flex; align-items: center; gap: 0.75rem; padding: 0.75rem 1rem; border-radius: var(--crm-radius-md, 0.5rem); }
    .refusal-banner { background: var(--crm-status-warning-bg, #fef3c7); border: 1px solid var(--crm-status-warning-border, #f59e0b); color: var(--crm-status-warning-ink, #78350f); }
    .notice-banner { background: var(--crm-status-info-bg, #eff6ff); border: 1px solid var(--crm-status-info-border, #93c5fd); color: var(--crm-status-info-ink, #1e3a8a); }
    .stage-error-banner { background: var(--crm-status-danger-bg, #fef2f2); border: 1px solid var(--crm-status-danger-border, #f5b7b1); color: var(--crm-status-danger-ink, #991b1b); }
    .refusal-copy, .banner-copy { display: flex; flex-direction: column; gap: 0.125rem; flex: 1; }
    .loading-body { display: flex; align-items: center; gap: 1rem; padding: 1rem 0; }
    .alert-heading { display: flex; align-items: center; gap: 0.5rem; margin-bottom: 0.5rem; }
    .alert-heading h2 { margin: 0; font-size: 1.1rem; }
    .stage-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 1rem; margin-bottom: 0.5rem; }
    .stage-header h2 { margin: 0.125rem 0 0; font-size: 1.2rem; }
    .stage-eyebrow { font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--crm-color-text-muted, #475569); }
    .stage-status-chip { padding: 0.25rem 0.6rem; border-radius: 999px; background: var(--crm-color-surface-muted, #f1f5f9); font-size: 0.8rem; font-weight: 600; }
    .quote-facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 0.75rem; margin: 1rem 0; }
    .quote-facts dt { font-size: 0.75rem; color: var(--crm-color-text-muted, #475569); }
    .quote-facts dd { margin: 0.125rem 0 0; font-weight: 600; }
    .context-summary { font-weight: 600; margin-bottom: 0.25rem; }
    .s1-create-form { display: flex; flex-direction: column; gap: 0.85rem; margin-top: 0.75rem; }
    .s1-field-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 0.75rem; }
    .s1-field { display: flex; flex-direction: column; gap: 0.25rem; font-size: 0.85rem; color: var(--crm-color-text-muted, #475569); }
    .s1-field input { padding: 0.45rem 0.6rem; border: 1px solid var(--crm-color-border, #cbd5e1); border-radius: var(--crm-radius-sm, 0.375rem); background: var(--crm-color-surface, #fff); color: var(--crm-color-text, #0f172a); font: inherit; }
  `],
})
export class QuoteWizardShellComponent {
  readonly wizard = inject(QuoteWizardStateService);
  private readonly quoteService = inject(QuoteService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly stages = WIZARD_STAGES;
  private readonly stepButtons = viewChildren<ElementRef<HTMLButtonElement>>('stepButton');

  readonly activeQuoteId = signal<number | null>(null);
  readonly routeIdInvalid = signal(false);
  readonly entryContext = signal<WizardEntryContext>(parseEntryContext({}));
  readonly focusedStepIndex = signal(0);
  readonly navigationNotice = signal<string | null>(null);
  readonly viewedStage = signal<WizardStage | null>(null);
  readonly stageErrorMessage = signal<string | null>(null);

  readonly s1Name = signal('');
  readonly s1CustomerExternalId = signal('');
  readonly s1Currency = signal('USD');
  readonly s1DurationMonths = signal(12);
  readonly creatingDraft = signal(false);

  readonly canCreateDraft = computed<boolean>(
    () =>
      !this.creatingDraft() &&
      this.s1Name().trim().length > 0 &&
      this.s1CustomerExternalId().trim().length > 0,
  );

  readonly effectiveRefusal = computed<WizardRefusal | null>(() => {
    if (this.routeIdInvalid()) {
      return 'INVALID_CONTEXT';
    }
    const ctx = this.entryContext();
    if (this.activeQuoteId() === null && ctx.hasParams && !ctx.valid) {
      return 'INVALID_CONTEXT';
    }
    return this.wizard.refusal();
  });

  readonly canAdvance = computed<boolean>(() => {
    if (this.routeIdInvalid()) {
      return false;
    }
    if (this.activeQuoteId() === null) {
      return false;
    }
    return this.wizard.canAdvance();
  });

  readonly isUnavailable = computed<boolean>(() => {
    if (!this.wizard.readFailed()) {
      return false;
    }
    const status = this.wizard.lastErrorStatus();
    return status === 0 || status === 503;
  });

  readonly hasBlockingErrorState = computed<boolean>(() => {
    if (this.routeIdInvalid()) {
      return true;
    }
    const ctx = this.entryContext();
    if (this.activeQuoteId() === null && ctx.hasParams && !ctx.valid) {
      return true;
    }
    return this.wizard.readFailed() && this.wizard.quote() === null;
  });

  readonly currentStageIndex = computed<number>(() => {
    const stage = this.wizard.stage();
    if (stage === 'TERMINAL') {
      return this.stages.length - 1;
    }
    const idx = this.stages.findIndex((s) => s.id === stage);
    return idx >= 0 ? idx : 0;
  });

  readonly activeViewStage = computed<WizardStage>(() => {
    if (this.wizard.quote() === null) {
      return 'S1';
    }
    const derived = this.wizard.stage();
    if (derived === 'TERMINAL') {
      return 'TERMINAL';
    }
    const viewed = this.viewedStage();
    if (viewed !== null && viewed !== 'TERMINAL') {
      const viewedIdx = this.stages.findIndex((s) => s.id === viewed);
      if (viewedIdx >= 0 && viewedIdx <= this.currentStageIndex()) {
        return viewed;
      }
    }
    return derived;
  });

  readonly currentStageMeta = computed<WizardStageMeta>(
    () => this.stages[this.currentStageIndex()] ?? this.stages[0],
  );

  readonly displayedStageMeta = computed<WizardStageMeta>(() => {
    const active = this.activeViewStage();
    if (active === 'TERMINAL') {
      return this.stages[this.stages.length - 1];
    }
    return this.stages.find((s) => s.id === active) ?? this.currentStageMeta();
  });

  readonly headerTitle = computed<string>(() => {
    const quote = this.wizard.quote();
    if (quote?.name) {
      return quote.name;
    }
    const ctx = this.entryContext();
    if (ctx.valid && ctx.customerName) {
      return `Guided Quote Wizard — ${ctx.customerName}`;
    }
    return 'Guided Quote Wizard';
  });

  readonly errorHeading = computed<string>(() => {
    if (this.routeIdInvalid()) {
      return 'Invalid quote reference';
    }
    if (this.activeQuoteId() === null && this.entryContext().hasParams && !this.entryContext().valid) {
      return 'Invalid wizard entry context';
    }
    if (this.wizard.lastErrorStatus() === 404) {
      return 'Quote not found';
    }
    return 'Unable to load quote';
  });

  readonly errorMessage = computed<string>(() => {
    if (this.routeIdInvalid()) {
      return 'The quote identifier in the URL is invalid. Select an existing quote or start from Opportunities, Leads, or Quotes.';
    }
    const ctx = this.entryContext();
    if (this.activeQuoteId() === null && ctx.hasParams && !ctx.valid && ctx.reason) {
      return ctx.reason;
    }
    if (this.wizard.lastErrorStatus() === 404) {
      return 'The requested quote could not be found or you do not have access to it.';
    }
    return 'Reading the quote from the server failed. Retry or return to Quotes.';
  });

  readonly showRefusalBanner = computed<boolean>(() => {
    const refusal = this.effectiveRefusal();
    if (refusal === null) {
      return false;
    }
    if (this.wizard.quote() === null && refusal === 'INVALID_CONTEXT') {
      return false;
    }
    if (this.wizard.stage() === 'TERMINAL') {
      return false;
    }
    return true;
  });

  readonly refusalMessage = computed<string>(() => {
    const refusal = this.effectiveRefusal();
    return refusal ? REFUSAL_COPY[refusal] : '';
  });

  readonly canAcknowledgeRefusal = computed<boolean>(() => {
    const refusal = this.effectiveRefusal();
    return refusal === 'VERSION_CHANGED' || refusal === 'STALE_PRICE';
  });

  readonly entrySummaryText = computed<string>(() => {
    const ctx = this.entryContext();
    if (!ctx.valid) {
      return '';
    }
    const suffix = ctx.customerName ? ` — ${ctx.customerName}` : '';
    if (ctx.source === 'lead' && ctx.leadId !== null) {
      return `Starting from Lead #${ctx.leadId}${suffix}`;
    }
    if (ctx.source === 'opportunity' && ctx.dealId !== null) {
      return `Starting from Opportunity #${ctx.dealId}${suffix}`;
    }
    return 'Starting a new guided quote from Quotes';
  });

  readonly createQuoteQueryParams = computed<Record<string, string>>(() => {
    const ctx = this.entryContext();
    const out: Record<string, string> = {};
    if (!ctx.valid) {
      return out;
    }
    if (ctx.source) {
      out['source'] = ctx.source;
    }
    if (ctx.leadId !== null) {
      out['leadId'] = String(ctx.leadId);
    }
    if (ctx.dealId !== null) {
      out['dealId'] = String(ctx.dealId);
    }
    if (ctx.dealUuid) {
      out['dealUuid'] = ctx.dealUuid;
    }
    if (ctx.organizationId !== null) {
      out['organizationId'] = String(ctx.organizationId);
    }
    if (ctx.customerName) {
      out['customerName'] = ctx.customerName;
    }
    return out;
  });

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      this.navigationNotice.set(null);
      this.viewedStage.set(null);
      this.stageErrorMessage.set(null);
      if (!params.has('id')) {
        this.routeIdInvalid.set(false);
        this.activeQuoteId.set(null);
        this.wizard.reset();
        this.focusedStepIndex.set(0);
        return;
      }
      const parsedId = parseQuoteIdParam(params.get('id'));
      if (parsedId === null) {
        this.routeIdInvalid.set(true);
        this.activeQuoteId.set(null);
        this.wizard.reset();
        this.focusedStepIndex.set(0);
        return;
      }
      this.routeIdInvalid.set(false);
      this.activeQuoteId.set(parsedId);
      this.wizard.resume(parsedId);
    });

    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((queryParams) => {
      const ctx = parseEntryContext(queryParams);
      this.entryContext.set(ctx);
      if (ctx.valid) {
        if (ctx.customerName && this.s1Name().trim().length === 0) {
          this.s1Name.set(`Quote — ${ctx.customerName}`);
        }
        if (this.s1CustomerExternalId().trim().length === 0) {
          const customer =
            ctx.organizationId !== null ? String(ctx.organizationId) : (ctx.customerName ?? '');
          if (customer) {
            this.s1CustomerExternalId.set(customer);
          }
        }
      }
    });
  }

  isCurrentStage(stageId: WizardStageMeta['id']): boolean {
    return this.activeViewStage() === stageId;
  }

  isCompletedStage(index: number): boolean {
    if (this.wizard.stage() === 'TERMINAL') {
      return true;
    }
    return this.wizard.quote() !== null && index < this.currentStageIndex();
  }

  isStepDisabled(index: number): boolean {
    if (this.routeIdInvalid() || this.hasBlockingErrorState() || this.isUnavailable()) {
      return index > 0;
    }
    const current = this.currentStageIndex();
    if (index <= current) {
      return false;
    }
    return !this.canAdvance() || index > current + 1;
  }

  onStepKeydown(event: KeyboardEvent, index: number): void {
    const last = this.stages.length - 1;
    let nextIndex: number | null = null;
    if (event.key === 'ArrowRight') {
      nextIndex = index < last ? index + 1 : 0;
    } else if (event.key === 'ArrowLeft') {
      nextIndex = index > 0 ? index - 1 : last;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = last;
    }
    if (nextIndex === null) {
      return;
    }
    event.preventDefault();
    this.focusedStepIndex.set(nextIndex);
    this.stepButtons()[nextIndex]?.nativeElement.focus();
  }

  onSelectStep(stageId: WizardStageMeta['id'], index: number): void {
    this.focusedStepIndex.set(index);
    if (this.isStepDisabled(index)) {
      const refusal = this.effectiveRefusal();
      this.navigationNotice.set(
        refusal
          ? `Cannot advance to ${stageId}: ${REFUSAL_COPY[refusal]}`
          : `Complete ${this.currentStageMeta().label} before moving to ${stageId}.`,
      );
      return;
    }
    this.navigationNotice.set(null);
    if (this.wizard.quote() !== null && this.wizard.stage() !== 'TERMINAL') {
      if (index <= this.currentStageIndex()) {
        this.viewedStage.set(stageId === this.wizard.stage() ? null : stageId);
      }
    }
  }

  onAdvance(): void {
    if (!this.canAdvance()) {
      const refusal = this.effectiveRefusal();
      this.navigationNotice.set(
        refusal ? REFUSAL_COPY[refusal] : 'Complete the current stage requirements before advancing.',
      );
      return;
    }
    const qid = this.activeQuoteId();
    if (qid !== null) {
      void this.router.navigate(['/quotes', qid]);
    }
  }

  onRefresh(): void {
    this.navigationNotice.set(null);
    this.viewedStage.set(null);
    this.stageErrorMessage.set(null);
    this.wizard.refresh();
  }

  onRetry(): void {
    this.navigationNotice.set(null);
    this.viewedStage.set(null);
    this.stageErrorMessage.set(null);
    const qid = this.activeQuoteId();
    if (qid !== null) {
      this.wizard.resume(qid);
    }
  }

  onAcknowledge(): void {
    this.navigationNotice.set(null);
    this.wizard.acknowledge();
  }

  onStageQuoteUpdated(updatedQuote: QuoteDto): void {
    this.stageErrorMessage.set(null);
    this.viewedStage.set(null);
    this.navigationNotice.set(null);
    this.wizard.apply(updatedQuote);
  }

  onStageReloadRequested(): void {
    this.stageErrorMessage.set(null);
    this.viewedStage.set(null);
    this.navigationNotice.set(null);
    const qid = this.activeQuoteId();
    if (qid !== null) {
      this.wizard.resume(qid);
    }
  }

  onStageConflict(err: unknown): void {
    this.navigationNotice.set(null);
    this.wizard.handleConflict(err);
  }

  onStageError(message: string): void {
    this.stageErrorMessage.set(message);
  }

  dismissStageError(): void {
    this.stageErrorMessage.set(null);
  }

  onS1NameInput(event: Event): void {
    this.s1Name.set((event.target as HTMLInputElement | null)?.value ?? '');
  }

  onS1CustomerInput(event: Event): void {
    this.s1CustomerExternalId.set((event.target as HTMLInputElement | null)?.value ?? '');
  }

  onS1CurrencyInput(event: Event): void {
    this.s1Currency.set((event.target as HTMLInputElement | null)?.value ?? 'USD');
  }

  onS1DurationInput(event: Event): void {
    const raw = Number((event.target as HTMLInputElement | null)?.value);
    this.s1DurationMonths.set(Number.isFinite(raw) && raw >= 1 ? Math.floor(raw) : 12);
  }

  onCreateDraftQuote(event: Event): void {
    event.preventDefault();
    if (!this.canCreateDraft()) {
      return;
    }
    const ctx = this.entryContext();
    const request: QuoteCreateRequest = {
      name: this.s1Name().trim(),
      customerExternalId: this.s1CustomerExternalId().trim(),
      currency: this.s1Currency().trim().toUpperCase() || 'USD',
      durationInMonths: Math.max(1, Math.floor(this.s1DurationMonths() || 12)),
      ...(ctx.valid && ctx.dealUuid ? { dealExternalId: ctx.dealUuid } : {}),
    };
    this.creatingDraft.set(true);
    this.stageErrorMessage.set(null);
    this.quoteService
      .create(request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (created) => {
          this.creatingDraft.set(false);
          this.activeQuoteId.set(created.id);
          this.viewedStage.set(null);
          this.wizard.apply(created);
          void this.router.navigate(['/quotes', created.id, 'wizard']);
        },
        error: (err: unknown) => {
          this.creatingDraft.set(false);
          this.stageErrorMessage.set(formatShellHttpError(err));
        },
      });
  }
}

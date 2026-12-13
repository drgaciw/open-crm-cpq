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
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import type { QuoteCreateRequest, QuoteDto } from '@frontend/shared-models';
import { PageHeaderComponent, WizardProgressComponent, type WizardProgress } from '@frontend/shared-ui';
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
    MatChipsModule,
    MatFormFieldModule,
    MatInputModule,
    MatIconModule,
    MatProgressSpinnerModule,
    PageHeaderComponent,
    WizardProgressComponent,
    WizardConfigureStageComponent,
    WizardPricingStageComponent,
    WizardApprovalStageComponent,
    WizardHandoffStageComponent,
  ],
  template: `
    <div class="wizard-shell" data-testid="quote-wizard-shell">
      <app-page-header
        title="CPQ Wizard"
        icon="auto_awesome"
        [subtitle]="wizard.quote()?.name || 'Configure products, calculate prices and guide a quote through approval and handoff'"
      >
        <div actions class="header-actions">
          @if (!activeQuoteId()) {
            <button mat-stroked-button type="button" (click)="onReset()"
              [disabled]="creatingDraft()" data-testid="wizard-reset">
              <mat-icon>restart_alt</mat-icon>
              Reset
            </button>
          } @else {
            <a mat-stroked-button routerLink="/quotes" data-testid="wizard-back-quotes">
              <mat-icon>arrow_back</mat-icon>
              Quotes
            </a>
          }
          @if (activeQuoteId()) {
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
            <a mat-stroked-button routerLink="/cpq-wizard">
              <mat-icon>add</mat-icon>
              New Quote
            </a>
          }
        </div>
      </app-page-header>

      @if (progress(); as currentProgress) {
        <app-wizard-progress [progress]="currentProgress" />
      }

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
                <mat-icon aria-hidden="true">
                  {{ isCurrentStage(step.id) ? 'radio_button_checked' : isCompletedStage(idx) ? 'check_circle' : 'radio_button_unchecked' }}
                </mat-icon>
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
          <div [class]="isGuidance() ? 'notice-banner' : 'refusal-banner'"
            [attr.role]="isGuidance() ? 'status' : 'alert'" data-testid="wizard-refusal-banner">
            <mat-icon aria-hidden="true">{{ isGuidance() ? 'info_outline' : 'warning_amber' }}</mat-icon>
            <div class="refusal-copy">
              <strong data-testid="wizard-refusal-code" [attr.data-refusal-code]="effectiveRefusal()">
                {{ isGuidance() ? 'Next step' : 'Cannot advance from ' + currentStageMeta().label }}
              </strong>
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
            <mat-card-header>
              <mat-card-title data-testid="wizard-stage-title">
                {{ viewedStage() ? 'Viewing Stage' : 'Current Stage' }}: {{ displayedStageMeta().label }}
              </mat-card-title>
              <mat-card-subtitle>
                <div class="stage-subtitle">
                  <mat-chip disableRipple data-testid="wizard-quote-status">{{ quote.status }}</mat-chip>
                  {{ displayedStageMeta().summary }}
                </div>
              </mat-card-subtitle>
            </mat-card-header>
            <mat-card-content>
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
                @if (canAdvance() && !viewedStage()) {
                  <button mat-flat-button type="button" (click)="onAdvance()" data-testid="wizard-advance-btn">
                    Continue in Quote Workspace
                  </button>
                } @else {
                  <a mat-stroked-button [routerLink]="['/quotes', quote.id]" data-testid="wizard-open-workspace">
                    Open Quote Workspace
                  </a>
                }
                @if (viewedStage() !== null) {
                  <button
                    mat-stroked-button
                    type="button"
                    (click)="viewedStage.set(null)"
                    data-testid="wizard-return-current-stage"
                  >
                    Return to {{ currentStageMeta().label }}
                  </button>
                }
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
          @if (hasDraftInput() && draftGuidance(); as guidance) {
            <div class="notice-banner" role="status" data-testid="wizard-guidance">
              <mat-icon>info_outline</mat-icon>
              <div class="refusal-copy">
                <strong>Next step to configure products</strong>
                <span>{{ guidance }}</span>
              </div>
            </div>
          }

          <mat-card class="stage-card" data-testid="wizard-empty-context">
            <mat-card-header>
              <mat-card-title data-testid="wizard-stage-title">Current Stage: Context</mat-card-title>
              <mat-card-subtitle>
                <div class="stage-subtitle">
                  <mat-chip disableRipple>Context</mat-chip>
                  @if (entryContext().valid) {
                    <span data-testid="wizard-entry-summary">{{ entrySummaryText() }}</span>
                  } @else if (!hasDraftInput()) {
                    <span data-testid="wizard-start-hint">
                      Enter a quote name and customer external ID to begin.
                    </span>
                  }
                </div>
              </mat-card-subtitle>
            </mat-card-header>
            <form (submit)="onCreateDraftQuote($event)" data-testid="wizard-s1-create-form">
              <mat-card-content>
                <div class="s1-field-grid">
                  <mat-form-field appearance="outline">
                    <mat-label>Quote Name</mat-label>
                    <input matInput
                      type="text"
                      required
                      [value]="s1Name()"
                      [disabled]="creatingDraft()"
                      placeholder="e.g. Acme Annual Renewal"
                      data-testid="wizard-s1-name-input"
                      (input)="onS1NameInput($event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Customer External ID</mat-label>
                    <input matInput
                      type="text"
                      required
                      [value]="s1CustomerExternalId()"
                      [disabled]="creatingDraft()"
                      placeholder="e.g. CUST-100"
                      data-testid="wizard-s1-customer-input"
                      (input)="onS1CustomerInput($event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Currency</mat-label>
                    <input matInput
                      type="text"
                      required
                      maxlength="3"
                      pattern="[a-zA-Z]{3}"
                      [value]="s1Currency()"
                      [disabled]="creatingDraft()"
                      data-testid="wizard-s1-currency-input"
                      (input)="onS1CurrencyInput($event)"
                    />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Duration (Months)</mat-label>
                    <input matInput
                      type="number"
                      required
                      min="1"
                      step="1"
                      [value]="s1DurationMonths()"
                      [disabled]="creatingDraft()"
                      data-testid="wizard-s1-duration-input"
                      (input)="onS1DurationInput($event)"
                    />
                  </mat-form-field>
                </div>
              </mat-card-content>
              <mat-card-actions class="draft-actions">
                <button
                  mat-flat-button
                  color="primary"
                  type="submit"
                  [disabled]="!canCreateDraft()"
                  data-testid="wizard-s1-create-btn"
                >
                  {{ creatingDraft() ? 'Creating draft…' : 'Create Draft & Configure' }}
                </button>
                <div class="recovery-actions">
                  <a mat-stroked-button [routerLink]="['/quotes', 'new']"
                    [queryParams]="createQuoteQueryParams()" data-testid="wizard-create-quote">
                    Full Quote Form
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
                </div>
              </mat-card-actions>
            </form>
          </mat-card>
        }
      }
    </div>
  `,
  styles: [`
    .wizard-shell { display: flex; flex-direction: column; gap: 1rem; padding: 1rem 1.5rem 2rem; container-type: inline-size; }
    .header-actions, .recovery-actions, .stage-actions, .draft-actions, .stage-subtitle {
      display: flex; flex-wrap: wrap; align-items: center; gap: 0.5rem;
    }
    .wizard-steps {
      display: grid; grid-template-columns: repeat(6, minmax(0, 1fr));
      gap: 0.5rem; list-style: none; margin: 0; padding: 0;
    }
    @container (max-width: 58rem) {
      .wizard-steps { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    }
    @container (max-width: 32rem) {
      .wizard-steps { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .wizard-step-btn { overflow-wrap: anywhere; }
    }
    .wizard-step-btn {
      width: 100%; height: 100%; display: flex; align-items: center; gap: 0.5rem;
      padding: 0.625rem 0.75rem; border-radius: var(--crm-radius-md, 0.5rem);
      border: 1px solid var(--crm-border-subtle, #d8dde6);
      background: var(--crm-surface, #fff); color: var(--crm-text-muted, #5c6a7a);
      cursor: pointer; font: inherit; font-weight: 500; text-align: left;
    }
    .wizard-step-btn mat-icon { flex-shrink: 0; font-size: 1.125rem; width: 1.125rem; height: 1.125rem; }
    .wizard-step-btn:focus-visible { outline: 2px solid var(--crm-brand, #0176d3); outline-offset: 2px; }
    .wizard-step-btn.is-complete {
      border-color: var(--crm-success, #2e844a); background: var(--crm-success-subtle, #edf7f0);
      color: var(--crm-success-strong, #194e31);
    }
    .wizard-step-btn.is-current {
      border-color: var(--crm-brand, #0176d3); background: var(--crm-brand-subtle, #eef4ff);
      color: var(--crm-brand-strong, #014486); font-weight: 600;
    }
    .wizard-step-btn.is-disabled { cursor: not-allowed; }
    .refusal-banner, .notice-banner, .stage-error-banner { display: flex; align-items: center; gap: 0.75rem; padding: 0.75rem 1rem; border-radius: var(--crm-radius-md, 0.5rem); }
    .refusal-banner { background: var(--crm-status-warning-bg, #fef3c7); border: 1px solid var(--crm-status-warning-border, #f59e0b); color: var(--crm-status-warning-ink, #78350f); }
    .notice-banner { background: var(--crm-status-info-bg, #eff6ff); border: 1px solid var(--crm-status-info-border, #93c5fd); color: var(--crm-status-info-ink, #1e3a8a); }
    .stage-error-banner { background: var(--crm-status-danger-bg, #fef2f2); border: 1px solid var(--crm-status-danger-border, #f5b7b1); color: var(--crm-status-danger-ink, #991b1b); }
    .refusal-copy, .banner-copy { display: flex; flex-direction: column; gap: 0.125rem; flex: 1; }
    .loading-body { display: flex; align-items: center; gap: 1rem; padding: 1rem 0; }
    .alert-heading { display: flex; align-items: center; gap: 0.5rem; margin-bottom: 0.5rem; }
    .alert-heading h2 { margin: 0; font-size: 1.1rem; }
    .stage-subtitle { gap: 0.75rem; margin-top: 0.25rem; color: var(--crm-text-muted, #5c6a7a); font-size: 0.875rem; }
    .quote-facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 0.75rem; margin: 1rem 0; }
    .quote-facts dt { font-size: 0.75rem; color: var(--crm-color-text-muted, #475569); }
    .quote-facts dd { margin: 0.125rem 0 0; font-weight: 600; }
    .draft-actions { justify-content: space-between; gap: 0.75rem; padding: 0.75rem 1rem 1rem; }
    .s1-field-grid {
      display: grid; grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
      gap: 0.75rem 1rem; margin-top: 0.75rem;
    }
    .s1-field-grid mat-form-field { min-width: 0; }
    @media (max-width: 600px) { .wizard-shell { padding: 0.75rem; } }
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

  readonly hasDraftInput = computed(() =>
    !!this.s1Name() || !!this.s1CustomerExternalId() ||
    this.s1Currency() !== 'USD' || this.s1DurationMonths() !== 12,
  );

  readonly draftGuidance = computed(() => {
    if (!this.s1Name().trim()) return 'Enter a quote name.';
    if (!this.s1CustomerExternalId().trim()) return 'Enter the customer external ID.';
    if (!/^[a-zA-Z]{3}$/.test(this.s1Currency())) return 'Enter a three-letter currency code, such as USD.';
    const months = this.s1DurationMonths();
    if (!Number.isSafeInteger(months) || months < 1) return 'Enter a whole number of months greater than zero.';
    return null;
  });

  readonly canCreateDraft = computed(() =>
    !this.creatingDraft() && !this.hasBlockingErrorState() && !this.activeQuoteId() && !this.draftGuidance(),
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

  readonly progress = computed<WizardProgress | null>(() => {
    const quote = this.wizard.quote();
    if (this.hasBlockingErrorState() || this.isUnavailable() ||
        (this.activeQuoteId() !== null && this.wizard.state().quoteId !== this.activeQuoteId())) {
      return null;
    }

    const terminal = this.wizard.stage() === 'TERMINAL';
    if (terminal && quote && quote.status !== 'ACCEPTED') {
      // The server doesn't report which step an unsuccessful quote reached.
      return { closed: `Quote ${quote.status.toLowerCase()}` };
    }

    // Browsing an earlier panel must never change the quote's actual progress.
    const { stepNumber, label } = this.currentStageMeta();
    const total = this.stages.length;
    return {
      step: stepNumber,
      total,
      label: terminal ? 'Accepted' : label,
      percent: terminal ? 100 : Math.round(100 * (stepNumber - 1) / total),
      notice: terminal ? undefined : this.progressNotice(),
    };
  });

  private progressNotice(): string | undefined {
    if (this.wizard.readFailed() || this.stageErrorMessage()) return 'Blocked';
    if (this.effectiveRefusal() === 'APPROVAL_PENDING') return 'Approval pending';
    if (this.showRefusalBanner() || (!this.wizard.quote() && this.hasDraftInput() && this.draftGuidance())) {
      return 'Action needed';
    }
    return undefined;
  }

  readonly displayedStageMeta = computed<WizardStageMeta>(() => {
    const active = this.activeViewStage();
    if (active === 'TERMINAL') {
      return this.stages[this.stages.length - 1];
    }
    return this.stages.find((s) => s.id === active) ?? this.currentStageMeta();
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

  readonly isGuidance = computed(() =>
    this.effectiveRefusal() === 'STALE_PRICE' || this.effectiveRefusal() === 'APPROVAL_PENDING',
  );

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
      return this.wizard.quote()?.status === 'ACCEPTED';
    }
    return this.wizard.quote() !== null && index < this.currentStageIndex();
  }

  isStepDisabled(index: number): boolean {
    if (this.wizard.stage() === 'TERMINAL') return true;
    if (this.routeIdInvalid() || this.hasBlockingErrorState() || this.isUnavailable()) {
      return index > 0;
    }
    // Only a saved change to the quote can unlock the next stage.
    return index > this.currentStageIndex();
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
      if (this.wizard.stage() === 'TERMINAL') return;
      const label = this.stages[index].label;
      const refusal = this.effectiveRefusal();
      this.navigationNotice.set(
        !this.activeQuoteId() && !this.hasBlockingErrorState()
          ? 'Create a draft quote before configuring products.'
          : refusal
            ? `Cannot advance to ${label}. ${REFUSAL_COPY[refusal]}`
            : `Complete ${this.currentStageMeta().label} before moving to ${label}.`,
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

  onReset(): void {
    if (this.creatingDraft()) return;
    this.s1Name.set('');
    this.s1CustomerExternalId.set('');
    this.s1Currency.set('USD');
    this.s1DurationMonths.set(12);
    this.navigationNotice.set(null);
    this.stageErrorMessage.set(null);
    this.focusedStepIndex.set(0);
    if (this.entryContext().hasParams || this.routeIdInvalid()) {
      this.entryContext.set(parseEntryContext({}));
      void this.router.navigate(['/cpq-wizard']);
    }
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
    this.s1DurationMonths.set((event.target as HTMLInputElement).valueAsNumber);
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
      durationInMonths: this.s1DurationMonths(),
      ...(ctx.valid && ctx.dealUuid ? { dealExternalId: ctx.dealUuid } : {}),
    };
    this.navigationNotice.set(null);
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

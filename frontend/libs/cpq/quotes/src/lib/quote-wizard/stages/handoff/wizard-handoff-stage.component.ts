import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import {
  DOCUMENT_TYPE_LABELS,
  QUOTE_STATUS_LABELS,
  type DocumentType,
  type QuoteDocumentDto,
  type QuoteDto,
} from '@frontend/shared-models';
import { QuoteService } from '../../../quote.service';
import type { WizardState } from '../../wizard-state';
import {
  DOWNSTREAM_CAPABILITY_LIMITS,
  deriveHandoffSummary,
  formatArtifactError,
  isArtifactConflictError,
} from './wizard-capability-limits';

/**
 * DRG-710 ([UI-CPQ-01.6]) Wizard Handoff & Capability Limits stage.
 * Strictly read-only: displays server-authoritative quote artifact facts,
 * read-only quote PDF metadata, owning-screen navigation links, and honest
 * release capability limits with zero downstream kickoff mutations.
 */
@Component({
  selector: 'cpq-wizard-handoff-stage',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    CurrencyPipe,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatIconModule,
    MatProgressSpinnerModule,
  ],
  template: `
    <div class="handoff-stage" data-testid="wizard-handoff-stage">
      <section
        [class]="'outcome-banner tone-' + summary().tone"
        [attr.data-outcome-kind]="summary().kind"
        role="status"
        aria-live="polite"
        data-testid="handoff-outcome-banner"
      >
        <mat-icon aria-hidden="true">{{ summary().icon }}</mat-icon>
        <div class="outcome-copy">
          <h3>{{ summary().heading }}</h3>
          <p>{{ summary().detail }}</p>
          <p class="outcome-guidance">{{ summary().nextStepGuidance }}</p>
        </div>
      </section>

      <mat-card class="handoff-card" data-testid="handoff-artifact-summary">
        <mat-card-header>
          <mat-card-title>Quote Artifact Summary</mat-card-title>
          <mat-card-subtitle>Read-only server record for commercial handoff</mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          <dl class="artifact-grid">
            <div>
              <dt>Quote Number</dt>
              <dd data-testid="handoff-quote-number">{{ quoteNumberLabel() }}</dd>
            </div>
            <div>
              <dt>Quote ID</dt>
              <dd data-testid="handoff-quote-id">{{ quote().id }}</dd>
            </div>
            <div>
              <dt>Status</dt>
              <dd data-testid="handoff-quote-status">{{ statusLabel() }}</dd>
            </div>
            <div>
              <dt>Version</dt>
              <dd data-testid="handoff-quote-version">{{ versionLabel() }}</dd>
            </div>
            <div>
              <dt>Total Amount</dt>
              <dd data-testid="handoff-quote-total">
                @if (hasTotalAmount()) {
                  {{ quote().totalAmount | currency: currencyCode() }}
                } @else {
                  —
                }
              </dd>
            </div>
            <div>
              <dt>Line Items</dt>
              <dd data-testid="handoff-line-count">{{ lineCount() }}</dd>
            </div>
            @if (quote().validUntil; as validUntil) {
              <div>
                <dt>Valid Until</dt>
                <dd data-testid="handoff-valid-until">{{ validUntil }}</dd>
              </div>
            }
            @if (quote().updatedAt; as updatedAt) {
              <div>
                <dt>Last Updated</dt>
                <dd data-testid="handoff-updated-at">{{ updatedAt }}</dd>
              </div>
            }
          </dl>
        </mat-card-content>
      </mat-card>

      <mat-card class="handoff-card" data-testid="handoff-documents-card">
        <mat-card-header>
          <mat-card-title>Quote Documents (Read-Only)</mat-card-title>
          <mat-card-subtitle>
            Stored PDF artifacts associated with this quote record
          </mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          @if (documentsLoading()) {
            <div
              class="docs-loading"
              role="status"
              aria-live="polite"
              data-testid="handoff-documents-loading"
            >
              <mat-spinner diameter="28" aria-label="Loading quote documents"></mat-spinner>
              <span>Loading quote documents…</span>
            </div>
          } @else if (documentsError(); as errorText) {
            <div
              class="docs-error"
              role="alert"
              aria-live="assertive"
              data-testid="handoff-documents-error"
            >
              <mat-icon aria-hidden="true">
                {{ documentsUnavailable() ? 'cloud_off' : 'error_outline' }}
              </mat-icon>
              <div class="docs-error-copy">
                <strong>
                  {{
                    documentsUnavailable()
                      ? 'Document service is temporarily unavailable'
                      : 'Unable to load quote documents'
                  }}
                </strong>
                <span>{{ errorText }}</span>
              </div>
              <button
                mat-stroked-button
                type="button"
                [disabled]="busy() || documentsLoading()"
                (click)="onRetryDocuments()"
                data-testid="handoff-documents-retry"
              >
                <mat-icon>refresh</mat-icon>
                Retry
              </button>
            </div>
          } @else if (documentsReadConfirmed() && documents().length === 0) {
            <p class="docs-empty" data-testid="handoff-documents-empty">
              No quote PDF documents have been generated for this quote yet. Open the quote record
              to generate or download documents.
            </p>
          } @else if (documents().length > 0) {
            <ul class="docs-list" data-testid="handoff-documents-list">
              @for (doc of documents(); track doc.id) {
                <li class="doc-item" data-testid="handoff-document-item">
                  <span class="doc-type">{{ documentTypeLabel(doc.documentType) }}</span>
                  <span class="doc-file">{{ doc.fileName || 'document.pdf' }}</span>
                  <span class="doc-created">{{ doc.createdAt || '—' }}</span>
                </li>
              }
            </ul>
          }
        </mat-card-content>
      </mat-card>

      <mat-card class="handoff-card" data-testid="handoff-capability-limits">
        <mat-card-header>
          <mat-card-title>Downstream Capability Limits</mat-card-title>
          <mat-card-subtitle>
            Release boundaries for post-quote downstream systems
          </mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          <div
            class="non-completion-notice"
            role="note"
            data-testid="handoff-non-completion-notice"
          >
            <mat-icon aria-hidden="true">info</mat-icon>
            <p>
              Quote acceptance records commercial agreement only. It does not trigger or finalize
              downstream order fulfillment, subscription activation, or contract and asset lifecycle
              updates in this release.
            </p>
          </div>

          <ul class="limits-list">
            @for (item of capabilityLimits; track item.id) {
              <li class="limit-item" [attr.data-testid]="'handoff-limit-' + item.id">
                <div class="limit-header">
                  <strong>{{ item.name }}</strong>
                  <span class="limit-badge">{{ item.statusLabel }}</span>
                </div>
                <p class="limit-explanation">{{ item.explanation }}</p>
                <span class="limit-owner">Boundary: {{ item.ownerBoundary }}</span>
              </li>
            }
          </ul>
        </mat-card-content>
      </mat-card>

      <nav
        class="handoff-links"
        aria-label="Handoff navigation"
        data-testid="handoff-links"
      >
        <a
          mat-flat-button
          color="primary"
          [routerLink]="['/quotes', quote().id]"
          data-testid="handoff-link-quote"
        >
          <mat-icon>open_in_new</mat-icon>
          Open Quote Record
        </a>
        <a
          mat-stroked-button
          [routerLink]="['/approvals']"
          data-testid="handoff-link-approvals"
        >
          <mat-icon>fact_check</mat-icon>
          View Approvals
        </a>
        <a
          mat-stroked-button
          [routerLink]="['/quotes']"
          data-testid="handoff-link-quotes"
        >
          <mat-icon>description</mat-icon>
          All Quotes
        </a>
        <a
          mat-stroked-button
          [routerLink]="['/deals']"
          data-testid="handoff-link-opportunities"
        >
          <mat-icon>business_center</mat-icon>
          Opportunities
        </a>
        <button
          mat-stroked-button
          type="button"
          [disabled]="busy()"
          (click)="onReloadQuote()"
          data-testid="handoff-reload-btn"
        >
          <mat-icon>refresh</mat-icon>
          Reload quote
        </button>
      </nav>
    </div>
  `,
  styles: [
    `
      .handoff-stage { display: flex; flex-direction: column; gap: var(--crm-space-4, 1rem); }
      .outcome-banner, .non-completion-notice {
        display: flex; align-items: flex-start; gap: var(--crm-space-3, 0.75rem);
        padding: var(--crm-space-3, 0.75rem); border-radius: var(--crm-radius-md, 0.5rem);
        border: 1px solid var(--crm-color-border, #cbd5e1);
        background: var(--crm-color-surface-muted, #f8fafc); color: var(--crm-color-ink, #0f172a);
      }
      .non-completion-notice { margin-bottom: var(--crm-space-3, 0.75rem); }
      .tone-success { border-color: var(--crm-color-success, #2e844a); background: var(--crm-color-success-container, #e8f5e9); }
      .tone-warning { border-color: var(--crm-color-warning, #dd7a01); background: var(--crm-color-warning-container, #fef3c7); }
      .tone-info { border-color: var(--crm-color-primary, #0176d3); background: var(--crm-color-info-container, #eff6ff); }
      .tone-danger { border-color: var(--crm-color-danger, #ba0517); background: var(--crm-color-danger-container, #feded8); }
      .outcome-copy h3 { margin: 0 0 0.25rem; font-size: 1rem; }
      .outcome-copy p, .non-completion-notice p, .limit-explanation, .doc-item { margin: 0.25rem 0 0; font-size: 0.875rem; }
      .non-completion-notice p { margin: 0; }
      .outcome-guidance, .artifact-grid dt, .docs-empty, .doc-created, .limit-owner { color: var(--crm-color-text-muted, #475569); }
      .artifact-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: var(--crm-space-3, 0.75rem); margin: 0.5rem 0 0; }
      .artifact-grid dt, .limit-owner, .limit-badge { font-size: 0.75rem; }
      .artifact-grid dd { margin: 0.125rem 0 0; font-weight: 600; }
      .docs-loading, .handoff-links { display: flex; flex-wrap: wrap; align-items: center; gap: var(--crm-space-2, 0.5rem); }
      .docs-loading { padding: var(--crm-space-3, 0.75rem) 0; }
      .docs-error {
        display: flex; align-items: center; flex-wrap: wrap; gap: var(--crm-space-3, 0.75rem);
        padding: var(--crm-space-3, 0.75rem); border-radius: var(--crm-radius-md, 0.5rem);
        background: var(--crm-color-danger-container, #feded8); color: var(--crm-color-danger, #ba0517);
      }
      .docs-error-copy { display: flex; flex-direction: column; gap: 0.125rem; flex: 1; min-width: 200px; }
      .docs-list, .limits-list { list-style: none; margin: 0.5rem 0 0; padding: 0; display: flex; flex-direction: column; gap: var(--crm-space-2, 0.5rem); }
      .doc-item { display: grid; grid-template-columns: 1fr 1.5fr 1fr; gap: 0.5rem; padding: 0.5rem 0; border-bottom: 1px solid var(--crm-color-line, #e2e8f0); margin: 0; }
      .doc-type, .limit-badge { font-weight: 600; }
      .limit-item { padding: var(--crm-space-3, 0.75rem); border: 1px solid var(--crm-color-line, #e2e8f0); border-radius: var(--crm-radius-sm, 0.375rem); }
      .limit-header { display: flex; align-items: center; justify-content: space-between; gap: 0.5rem; flex-wrap: wrap; }
      .limit-badge { padding: 0.125rem 0.5rem; border-radius: 999px; background: var(--crm-color-warning-container, #fef3c7); color: var(--crm-color-warning-ink, #78350f); }
    `,
  ],
})
export class WizardHandoffStageComponent {
  private readonly quoteService = inject(QuoteService);

  readonly quote = input.required<QuoteDto>();
  readonly wizardState = input.required<WizardState>();
  readonly busy = input<boolean>(false);

  readonly quoteUpdated = output<QuoteDto>();
  readonly reloadRequested = output<void>();
  readonly conflictDetected = output<unknown>();
  readonly stageError = output<string>();

  readonly capabilityLimits = DOWNSTREAM_CAPABILITY_LIMITS;

  readonly documents = signal<readonly QuoteDocumentDto[]>([]);
  readonly documentsLoading = signal(false);
  readonly documentsError = signal<string | null>(null);
  readonly documentsUnavailable = signal(false);
  readonly documentsReadConfirmed = signal(false);

  private readonly documentsReloadTick = signal(0);

  readonly summary = computed(() => deriveHandoffSummary(this.quote(), this.wizardState()));

  readonly quoteNumberLabel = computed(() => {
    const q = this.quote();
    const num = q.quoteNumber?.trim();
    return num && num.length > 0 ? num : `#${q.id}`;
  });

  readonly statusLabel = computed(() => {
    const status = this.quote().status;
    return QUOTE_STATUS_LABELS[status] ?? status;
  });

  readonly versionLabel = computed(() => {
    const version = this.quote().version ?? this.wizardState().version;
    return version !== null && version !== undefined ? String(version) : '—';
  });

  readonly currencyCode = computed(() => this.quote().currency?.trim() || 'USD');

  readonly hasTotalAmount = computed(() => {
    const amount = this.quote().totalAmount;
    return typeof amount === 'number' && Number.isFinite(amount);
  });

  readonly lineCount = computed(() => this.quote().lineItems?.length ?? 0);

  constructor() {
    effect((onCleanup) => {
      const quoteId = this.quote().id;
      this.documentsReloadTick();

      const subscription = untracked(() => {
        this.documentsLoading.set(true);
        this.documentsError.set(null);
        this.documentsUnavailable.set(false);
        this.documentsReadConfirmed.set(false);

        return this.quoteService.listDocuments(quoteId).subscribe({
          next: (docs) => {
            this.documents.set(Array.isArray(docs) ? docs : []);
            this.documentsReadConfirmed.set(true);
            this.documentsLoading.set(false);
          },
          error: (err: unknown) => {
            const formatted = formatArtifactError(err);
            this.documents.set([]);
            this.documentsReadConfirmed.set(false);
            this.documentsLoading.set(false);
            this.documentsUnavailable.set(formatted.unavailable);
            this.documentsError.set(formatted.message);
            if (isArtifactConflictError(err)) {
              this.conflictDetected.emit(err);
            }
            this.stageError.emit(formatted.message);
          },
        });
      });

      onCleanup(() => subscription.unsubscribe());
    });
  }

  documentTypeLabel(type: DocumentType): string {
    return DOCUMENT_TYPE_LABELS[type] ?? type;
  }

  onRetryDocuments(): void {
    this.documentsReloadTick.update((n) => n + 1);
  }

  onReloadQuote(): void {
    if (this.busy()) {
      return;
    }
    this.reloadRequested.emit();
  }
}

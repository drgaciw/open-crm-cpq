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
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { CurrencyFormatPipe } from '@frontend/shared-ui';
import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import type { WizardState } from '../../wizard-state';
import {
  CommercialTermsDraft,
  PricingConflictInfo,
  PricingMutationFailure,
  PricingMutationKind,
  WizardPricingAdapter,
  buildCommercialUpdateRequest,
  canAuthorCommercialTerms,
  canRecalculateQuote,
  evaluateStalePrice,
  evaluateSubmitEligibility,
  extractCommercialTerms,
  isCommercialDraftDirty,
} from './wizard-pricing.adapter';

/**
 * DRG-708 ([UI-CPQ-01.4]) Pricing & Quote Review stage component (S3 Price / S4 Review).
 *
 * Conforms strictly to the Uniform Stage Component I/O Contract:
 * - Inputs: `quote`, `wizardState`, `busy`
 * - Outputs: `quoteUpdated`, `reloadRequested`, `conflictDetected`, `stageError`
 *
 * All pricing totals and line amounts come directly from server `QuoteDto` payloads
 * (zero client-side price math, zero browser storage authority, fail-closed stale-price enforcement).
 */
@Component({
  selector: 'cpq-wizard-pricing-stage',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    PercentPipe,
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    CurrencyFormatPipe,
  ],
  template: `
    <section
      class="pricing-stage"
      aria-label="Pricing and quote review stage"
      data-testid="wizard-pricing-stage"
    >
      <!-- HTTP 409 Conflict Recovery Banner -->
      @if (conflictState(); as conflict) {
        <div
          class="stage-banner stage-banner--conflict"
          role="alert"
          aria-live="assertive"
          data-testid="pricing-conflict-banner"
        >
          <mat-icon aria-hidden="true">sync_problem</mat-icon>
          <div class="banner-body">
            <strong data-testid="pricing-conflict-refusal">{{ conflict.refusal }}</strong>
            <p class="banner-message">{{ conflict.message }}</p>
            <p class="banner-meta" data-testid="pricing-conflict-identity">
              Server quote #{{ quote().id }} · version {{ quote().version ?? '—' }} ·
              {{ lineItems().length }} line(s) preserved
            </p>
          </div>
          <div class="banner-actions">
            <button
              mat-flat-button
              color="primary"
              type="button"
              (click)="onReloadQuote()"
              [disabled]="isBusy()"
              data-testid="pricing-reload-quote-btn"
            >
              <mat-icon>refresh</mat-icon>
              Reload quote
            </button>
          </div>
        </div>
      }

      <!-- Non-409 Server Error / Unavailable Banner -->
      @if (errorState(); as err) {
        <div
          class="stage-banner stage-banner--error"
          role="alert"
          aria-live="assertive"
          data-testid="pricing-error-banner"
        >
          <mat-icon aria-hidden="true">{{ err.unavailable ? 'cloud_off' : 'error_outline' }}</mat-icon>
          <div class="banner-body">
            <strong>{{ err.unavailable ? 'Pricing service unavailable' : 'Pricing action failed' }}</strong>
            <p class="banner-message" data-testid="pricing-error-message">{{ err.message }}</p>
            <div class="owning-links">
              <a [routerLink]="['/price-books']" data-testid="pricing-error-link-price-books">
                Price Books
              </a>
              <a [routerLink]="['/pricing/simulator']" data-testid="pricing-error-link-simulator">
                Pricing Simulator
              </a>
              <a [routerLink]="['/quotes', quote().id]" data-testid="pricing-error-link-quote">
                Open Quote Workspace
              </a>
              <a [routerLink]="['/deals']" data-testid="pricing-error-link-opportunities">
                Opportunities
              </a>
            </div>
          </div>
          <button
            mat-button
            type="button"
            (click)="dismissError()"
            data-testid="pricing-error-dismiss"
          >
            Dismiss
          </button>
        </div>
      }

      <!-- Fail-Closed Stale Price / Reprice Required Banner -->
      @if (staleEvaluation().stale && !conflictState()) {
        <div
          class="stage-banner stage-banner--stale"
          role="alert"
          aria-live="polite"
          data-testid="pricing-stale-banner"
        >
          <mat-icon aria-hidden="true">warning_amber</mat-icon>
          <div class="banner-body">
            <strong>Pricing recalculation required</strong>
            <p class="banner-message" data-testid="pricing-stale-reason">
              {{ submitEligibility().primaryMessage }}
            </p>
          </div>
        </div>
      }

      <!-- Server Quote Summary & Authoritative Totals -->
      <mat-card class="pricing-card" data-testid="pricing-totals-card">
        <mat-card-content>
          <div class="card-header">
            <div>
              <span class="eyebrow">Server-authoritative pricing</span>
              <h3>Quote Summary &amp; Totals</h3>
            </div>
            <div class="identity-chips">
              <span class="meta-chip" data-testid="pricing-quote-id">
                Quote #{{ quote().id }}
              </span>
              <span class="meta-chip" data-testid="pricing-quote-version">
                v{{ quote().version ?? '—' }}
              </span>
              <span class="meta-chip" data-testid="pricing-quote-status">
                {{ quote().status }}
              </span>
            </div>
          </div>

          <dl class="totals-grid">
            <div class="total-metric">
              <dt>Subtotal</dt>
              <dd data-testid="pricing-subtotal">
                {{ quote().subtotal | currencyFormat: currencyCode() }}
              </dd>
            </div>
            <div class="total-metric">
              <dt>Total Discount</dt>
              <dd data-testid="pricing-total-discount">
                {{ quote().totalDiscount | currencyFormat: currencyCode() }}
              </dd>
            </div>
            <div class="total-metric">
              <dt>Total Tax</dt>
              <dd data-testid="pricing-total-tax">
                {{ quote().totalTax | currencyFormat: currencyCode() }}
              </dd>
            </div>
            <div class="total-metric total-metric--primary">
              <dt>Total Amount</dt>
              <dd data-testid="pricing-total-amount">
                @if (hasCalculatedTotal()) {
                  {{ quote().totalAmount | currencyFormat: currencyCode() }}
                } @else {
                  <span class="unpriced-value">Not calculated</span>
                }
              </dd>
            </div>
            <div class="total-metric">
              <dt>ARR</dt>
              <dd data-testid="pricing-arr">
                {{ quote().arr | currencyFormat: currencyCode() }}
              </dd>
            </div>
            <div class="total-metric">
              <dt>TCV</dt>
              <dd data-testid="pricing-tcv">
                {{ quote().tcv | currencyFormat: currencyCode() }}
              </dd>
            </div>
            <div class="total-metric">
              <dt>ACV</dt>
              <dd data-testid="pricing-acv">
                {{ quote().acv | currencyFormat: currencyCode() }}
              </dd>
            </div>
            @if (quote().exitArr !== undefined && quote().exitArr !== null) {
              <div class="total-metric">
                <dt>Exit ARR</dt>
                <dd data-testid="pricing-exit-arr">
                  {{ quote().exitArr | currencyFormat: currencyCode() }}
                </dd>
              </div>
            }
          </dl>

          @if (quote().rampGovernance; as gov) {
            <div class="governance-note" data-testid="pricing-ramp-governance">
              <mat-icon aria-hidden="true">policy</mat-icon>
              <span>
                Ramp governance:
                @if (gov.discountPercent !== undefined && gov.discountPercent !== null) {
                  {{ gov.discountPercent }}% governing discount
                }
                @if (gov.governingPeriod !== undefined && gov.governingPeriod !== null) {
                  (period {{ gov.governingPeriod }})
                }
                @if (gov.reasons && gov.reasons.length > 0) {
                  — {{ gov.reasons.join(', ') }}
                }
              </span>
            </div>
          }

          <div class="stage-actions">
            <button
              mat-stroked-button
              type="button"
              (click)="onCalculate()"
              [disabled]="!canRecalculate()"
              data-testid="pricing-recalculate-btn"
            >
              @if (inFlightAction() === 'calculate') {
                <mat-spinner diameter="18" aria-label="Recalculating pricing"></mat-spinner>
              } @else {
                <mat-icon>calculate</mat-icon>
              }
              Recalculate Pricing
            </button>

            <button
              mat-flat-button
              color="primary"
              type="button"
              (click)="onSubmitForApproval()"
              [disabled]="!submitEligibility().canSubmit"
              data-testid="pricing-submit-btn"
            >
              @if (inFlightAction() === 'submit') {
                <mat-spinner diameter="18" aria-label="Submitting quote for approval"></mat-spinner>
              } @else {
                <mat-icon>send</mat-icon>
              }
              Submit for Approval
            </button>

            <button
              mat-button
              type="button"
              (click)="onReloadQuote()"
              [disabled]="isBusy()"
              data-testid="pricing-refresh-btn"
            >
              <mat-icon>refresh</mat-icon>
              Reload quote
            </button>
          </div>

          @if (!submitEligibility().canSubmit && submitEligibility().primaryMessage; as reason) {
            <p class="submit-guard-hint" data-testid="pricing-submit-guard-reason">
              {{ reason }}
            </p>
          }
        </mat-card-content>
      </mat-card>

      <!-- Line-Level Server Pricing Breakdown -->
      <mat-card class="pricing-card" data-testid="pricing-lines-card">
        <mat-card-content>
          <div class="card-header">
            <div>
              <span class="eyebrow">Authoritative server line identities</span>
              <h3 id="pricing-lines-heading">Line Pricing Breakdown ({{ lineItems().length }})</h3>
            </div>
            <a
              mat-button
              [routerLink]="['/quotes', quote().id]"
              data-testid="pricing-link-quote-workspace"
            >
              <mat-icon>open_in_new</mat-icon>
              Open Quote Workspace
            </a>
          </div>

          @if (lineItems().length === 0) {
            <div class="empty-lines" data-testid="pricing-lines-empty">
              <mat-icon aria-hidden="true">inventory_2</mat-icon>
              <p>No line items on this quote. Return to Configure to add products before pricing.</p>
            </div>
          } @else {
            <div class="table-scroll" role="region" aria-labelledby="pricing-lines-heading" tabindex="0">
              <table class="lines-table" data-testid="pricing-lines-table">
                <thead>
                  <tr>
                    <th scope="col">Line</th>
                    <th scope="col">Product</th>
                    <th scope="col" class="num">Qty</th>
                    <th scope="col" class="num">List Price</th>
                    <th scope="col" class="num">Discount</th>
                    <th scope="col" class="num">Net Price</th>
                    <th scope="col" class="num">Extended</th>
                  </tr>
                </thead>
                <tbody>
                  @for (line of lineItems(); track line.id) {
                    <tr
                      [attr.data-testid]="'pricing-line-row-' + line.id"
                      [attr.data-line-id]="line.id"
                      [attr.data-line-uuid]="line.uuid"
                    >
                      <td>
                        <span class="line-num">#{{ line.lineNumber ?? line.sortOrder }}</span>
                        <span class="line-id-sub">ID {{ line.id }}</span>
                      </td>
                      <td>
                        <div class="product-cell">
                          <span class="product-name">{{ line.productName || line.productExternalId }}</span>
                          <span class="product-code">{{ line.productExternalId }}</span>
                          @if (line.pricingExplanationCode) {
                            <span class="explanation-chip">{{ line.pricingExplanationCode }}</span>
                          }
                          <span class="waterfall-trace" [attr.data-testid]="'pricing-waterfall-' + line.id">
                            <span data-testid="waterfall-unit">{{
                              line.unitPrice !== null && line.unitPrice !== undefined
                                ? (line.unitPrice | currencyFormat: currencyCode())
                                : '—'
                            }}</span>
                            <span data-testid="waterfall-extended">{{
                              line.extendedAmount !== null && line.extendedAmount !== undefined
                                ? (line.extendedAmount | currencyFormat: currencyCode())
                                : '—'
                            }}</span>
                            <span data-testid="waterfall-revision">{{ line.pricingRevision || '—' }}</span>
                            <span data-testid="waterfall-reason">{{
                              line.pricingReason || line.pricingExplanationCode || '—'
                            }}</span>
                          </span>
                          @if (line.pricedPeriods && line.pricedPeriods.length > 0) {
                            <span class="period-chip">
                              {{ line.pricedPeriods.length }} priced period(s)
                            </span>
                          }
                        </div>
                      </td>
                      <td class="num">{{ line.quantity }}</td>
                      <td class="num">{{ line.listPrice | currencyFormat: currencyCode() }}</td>
                      <td class="num">
                        @if (line.discountAmount !== undefined && line.discountAmount !== null) {
                          {{ line.discountAmount | currencyFormat: currencyCode() }}
                        } @else if (line.discountRate !== undefined && line.discountRate !== null) {
                          {{ line.discountRate | percent: '1.0-2' }}
                        } @else {
                          —
                        }
                      </td>
                      <td class="num">{{ line.netPrice | currencyFormat: currencyCode() }}</td>
                      <td class="num">{{ line.extendedAmount | currencyFormat: currencyCode() }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </mat-card-content>
      </mat-card>

      <!-- Commercial Terms Form + Read-Only Price Book Context -->
      <div class="two-column-grid">
        <mat-card class="pricing-card" data-testid="pricing-commercial-terms-card">
          <mat-card-content>
            <div class="card-header">
              <div>
                <span class="eyebrow">Commercial terms</span>
                <h3>Term, Region &amp; Validity</h3>
              </div>
              @if (needsRepriceAfterEdit()) {
                <span class="stale-pill" data-testid="pricing-reprice-required-badge">
                  Reprice required
                </span>
              }
            </div>

            <form
              class="commercial-form"
              [formGroup]="commercialForm"
              (ngSubmit)="onSaveCommercialTerms()"
              data-testid="pricing-commercial-form"
            >
              <div class="form-row">
                <mat-form-field appearance="outline" class="form-field">
                  <mat-label>Duration (months)</mat-label>
                  <input
                    matInput
                    type="number"
                    min="1"
                    max="120"
                    formControlName="durationInMonths"
                    data-testid="pricing-input-duration"
                  />
                  @if (commercialForm.controls.durationInMonths.hasError('min')) {
                    <mat-error>Duration must be at least 1 month</mat-error>
                  }
                </mat-form-field>

                <mat-form-field appearance="outline" class="form-field">
                  <mat-label>Region</mat-label>
                  <input
                    matInput
                    maxlength="20"
                    placeholder="NA"
                    formControlName="region"
                    autocomplete="off"
                    data-testid="pricing-input-region"
                  />
                  @if (commercialForm.controls.region.hasError('maxlength')) {
                    <mat-error>Region must be at most 20 characters</mat-error>
                  }
                </mat-form-field>
              </div>

              <div class="form-row">
                <mat-form-field appearance="outline" class="form-field">
                  <mat-label>Valid until</mat-label>
                  <input
                    matInput
                    type="date"
                    formControlName="validUntil"
                    data-testid="pricing-input-valid-until"
                  />
                </mat-form-field>
              </div>

              <mat-form-field appearance="outline" class="full-width">
                <mat-label>Commercial notes</mat-label>
                <textarea
                  matInput
                  rows="2"
                  formControlName="notes"
                  data-testid="pricing-input-notes"
                ></textarea>
              </mat-form-field>

              <div class="form-actions">
                <button
                  mat-flat-button
                  color="primary"
                  type="submit"
                  [disabled]="!canSaveCommercialTerms()"
                  data-testid="pricing-save-terms-btn"
                >
                  @if (inFlightAction() === 'update') {
                    <mat-spinner diameter="18" aria-label="Saving commercial terms"></mat-spinner>
                  } @else {
                    <mat-icon>save</mat-icon>
                  }
                  Save Commercial Terms
                </button>
                <button
                  mat-button
                  type="button"
                  (click)="onResetCommercialTerms()"
                  [disabled]="!hasDirtyCommercialEdits() || isBusy()"
                  data-testid="pricing-reset-terms-btn"
                >
                  Reset
                </button>
              </div>
              <p class="form-hint">
                Saving commercial terms updates the quote on the server and requires recalculating
                pricing before submission.
              </p>
            </form>
          </mat-card-content>
        </mat-card>

        <mat-card class="pricing-card" data-testid="pricing-price-books-card">
          <mat-card-content>
            <div class="card-header">
              <div>
                <span class="eyebrow">Read-only reference</span>
                <h3>Price Book Context</h3>
              </div>
              <div class="owning-links">
                <a [routerLink]="['/price-books']" data-testid="pricing-link-price-books">
                  Price Books
                </a>
                <a [routerLink]="['/pricing/simulator']" data-testid="pricing-link-simulator">
                  Pricing Simulator
                </a>
              </div>
            </div>

            @if (adapter.priceBooksLoading()) {
              <div class="reference-loading" role="status" data-testid="pricing-price-books-loading">
                <mat-spinner diameter="20" aria-label="Loading price books"></mat-spinner>
                <span>Loading reference price books…</span>
              </div>
            } @else if (adapter.priceBooksError(); as pbError) {
              <div
                class="reference-error"
                role="alert"
                data-testid="pricing-price-books-error"
              >
                <mat-icon aria-hidden="true">info</mat-icon>
                <span>Price book reference unavailable: {{ pbError }}</span>
              </div>
            } @else if (adapter.priceBooks().length === 0) {
              <p class="reference-empty" data-testid="pricing-price-books-empty">
                No reference price books returned{{ quote().region ? ' for region ' + quote().region : '' }}.
                Pricing remains authoritative on the server during recalculation.
              </p>
            } @else {
              <ul class="price-book-list" data-testid="pricing-price-books-list">
                @for (book of adapter.priceBooks(); track book.id) {
                  <li class="price-book-item">
                    <div class="price-book-title">
                      <strong>{{ book.name }}</strong>
                      @if (book.isDefault) {
                        <span class="default-chip">Default</span>
                      }
                    </div>
                    <span class="price-book-meta">
                      {{ book.region || 'Global' }} · {{ book.currency || currencyCode() }}
                    </span>
                  </li>
                }
              </ul>
            }

            <div class="owning-footer">
              <a [routerLink]="['/deals']" data-testid="pricing-link-opportunities">
                View Opportunities
              </a>
            </div>
          </mat-card-content>
        </mat-card>
      </div>
    </section>
  `,
  styles: [
    `
      .pricing-stage {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-4, 1rem);
      }

      .waterfall-trace {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-2, 0.5rem);
        margin-top: var(--crm-space-1, 0.25rem);
        font-size: 0.75rem;
      }

      .stage-banner {
        display: flex;
        align-items: flex-start;
        gap: var(--crm-space-3, 0.75rem);
        padding: var(--crm-space-3, 0.75rem) var(--crm-space-4, 1rem);
        border-radius: var(--crm-radius-md, 0.5rem);
        border: 1px solid transparent;
      }

      .stage-banner--conflict {
        background: var(--crm-color-warning-container, #fef3c7);
        border-color: var(--crm-color-warning, #f59e0b);
        color: var(--crm-color-warning-ink, #78350f);
      }

      .stage-banner--error {
        background: var(--crm-color-danger-container, #feded8);
        border-color: var(--crm-color-danger, #ba0517);
        color: var(--crm-color-danger, #ba0517);
      }

      .stage-banner--stale {
        background: var(--crm-color-info-container, #eff6ff);
        border-color: var(--crm-color-info, #3b82f6);
        color: var(--crm-color-info-ink, #1e3a8a);
      }

      .banner-body {
        flex: 1;
        display: flex;
        flex-direction: column;
        gap: 0.25rem;
      }

      .banner-message,
      .banner-meta {
        margin: 0;
        font-size: 0.875rem;
      }

      .banner-meta {
        opacity: 0.85;
      }

      .banner-actions {
        display: flex;
        align-items: center;
        gap: var(--crm-space-2, 0.5rem);
      }

      .owning-links {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-3, 0.75rem);
        font-size: 0.85rem;
      }

      .owning-links a,
      .owning-footer a {
        color: var(--crm-color-primary, #0176d3);
        text-decoration: underline;
      }

      .pricing-card {
        border: 1px solid var(--crm-color-border, #e2e8f0);
      }

      .card-header {
        display: flex;
        flex-wrap: wrap;
        align-items: flex-start;
        justify-content: space-between;
        gap: var(--crm-space-3, 0.75rem);
        margin-bottom: var(--crm-space-3, 0.75rem);
      }

      .card-header h3 {
        margin: 0.125rem 0 0;
        font-size: 1.05rem;
      }

      .eyebrow {
        font-size: 0.75rem;
        text-transform: uppercase;
        letter-spacing: 0.04em;
        color: var(--crm-color-text-muted, #475569);
      }

      .identity-chips {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-2, 0.5rem);
      }

      .meta-chip,
      .stale-pill,
      .default-chip,
      .explanation-chip,
      .period-chip {
        display: inline-flex;
        align-items: center;
        padding: 0.15rem 0.55rem;
        border-radius: 999px;
        font-size: 0.75rem;
        font-weight: 600;
      }

      .meta-chip {
        background: var(--crm-color-surface-muted, #f1f5f9);
        color: var(--crm-color-text, #0f172a);
      }

      .stale-pill {
        background: var(--crm-color-warning-container, #fef3c7);
        color: var(--crm-color-warning-ink, #78350f);
      }

      .default-chip,
      .explanation-chip,
      .period-chip {
        background: var(--crm-color-surface-muted, #f1f5f9);
        color: var(--crm-color-text-muted, #475569);
      }

      .totals-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
        gap: var(--crm-space-3, 0.75rem);
        margin: 0 0 var(--crm-space-4, 1rem);
      }

      .total-metric {
        padding: var(--crm-space-2, 0.5rem) var(--crm-space-3, 0.75rem);
        border-radius: var(--crm-radius-sm, 0.375rem);
        background: var(--crm-color-surface-muted, #f8fafc);
        border: 1px solid var(--crm-color-border, #e2e8f0);
      }

      .total-metric--primary {
        border-color: var(--crm-color-primary, #0176d3);
        background: rgba(1, 118, 211, 0.06);
      }

      .total-metric dt {
        font-size: 0.75rem;
        color: var(--crm-color-text-muted, #475569);
      }

      .total-metric dd {
        margin: 0.2rem 0 0;
        font-size: 1rem;
        font-weight: 600;
      }

      .unpriced-value {
        color: var(--crm-color-warning-ink, #92400e);
      }

      .governance-note {
        display: flex;
        align-items: center;
        gap: var(--crm-space-2, 0.5rem);
        padding: var(--crm-space-2, 0.5rem) var(--crm-space-3, 0.75rem);
        margin-bottom: var(--crm-space-3, 0.75rem);
        border-radius: var(--crm-radius-sm, 0.375rem);
        background: var(--crm-color-surface-muted, #f8fafc);
        font-size: 0.85rem;
      }

      .stage-actions,
      .form-actions {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-2, 0.5rem);
      }

      .submit-guard-hint,
      .form-hint,
      .reference-empty {
        margin: var(--crm-space-2, 0.5rem) 0 0;
        font-size: 0.825rem;
        color: var(--crm-color-text-muted, #475569);
      }

      .table-scroll {
        overflow-x: auto;
      }

      .lines-table {
        width: 100%;
        border-collapse: collapse;
        font-size: 0.875rem;
      }

      .lines-table th,
      .lines-table td {
        padding: 0.6rem 0.75rem;
        border-bottom: 1px solid var(--crm-color-border, #e2e8f0);
        text-align: left;
        vertical-align: top;
      }

      .lines-table th {
        font-size: 0.75rem;
        text-transform: uppercase;
        letter-spacing: 0.03em;
        color: var(--crm-color-text-muted, #475569);
      }

      .lines-table .num {
        text-align: right;
        white-space: nowrap;
      }

      .line-num {
        display: block;
        font-weight: 600;
      }

      .line-id-sub,
      .product-code,
      .price-book-meta {
        display: block;
        font-size: 0.75rem;
        color: var(--crm-color-text-muted, #64748b);
      }

      .product-cell {
        display: flex;
        flex-direction: column;
        gap: 0.15rem;
      }

      .product-name {
        font-weight: 500;
      }

      .empty-lines {
        display: flex;
        align-items: center;
        gap: var(--crm-space-3, 0.75rem);
        padding: var(--crm-space-4, 1rem);
        border-radius: var(--crm-radius-sm, 0.375rem);
        background: var(--crm-color-surface-muted, #f8fafc);
        color: var(--crm-color-text-muted, #475569);
      }

      .empty-lines p {
        margin: 0;
      }

      .two-column-grid {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
        gap: var(--crm-space-4, 1rem);
      }

      .commercial-form {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-2, 0.5rem);
      }

      .form-row {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-3, 0.75rem);
      }

      .form-field {
        flex: 1 1 140px;
      }

      .full-width {
        width: 100%;
      }

      .reference-loading,
      .reference-error {
        display: flex;
        align-items: center;
        gap: var(--crm-space-2, 0.5rem);
        font-size: 0.85rem;
        padding: var(--crm-space-2, 0.5rem) 0;
      }

      .reference-error {
        color: var(--crm-color-warning-ink, #92400e);
      }

      .price-book-list {
        list-style: none;
        margin: 0;
        padding: 0;
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-2, 0.5rem);
      }

      .price-book-item {
        padding: var(--crm-space-2, 0.5rem) var(--crm-space-3, 0.75rem);
        border: 1px solid var(--crm-color-border, #e2e8f0);
        border-radius: var(--crm-radius-sm, 0.375rem);
      }

      .price-book-title {
        display: flex;
        align-items: center;
        gap: var(--crm-space-2, 0.5rem);
      }

      .owning-footer {
        margin-top: var(--crm-space-3, 0.75rem);
        padding-top: var(--crm-space-2, 0.5rem);
        border-top: 1px solid var(--crm-color-border, #e2e8f0);
        font-size: 0.85rem;
      }
    `,
  ],
})
export class WizardPricingStageComponent {
  readonly adapter = inject(WizardPricingAdapter);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  // Uniform Stage Component I/O Contract — Inputs
  readonly quote = input.required<QuoteDto>();
  readonly wizardState = input.required<WizardState>();
  readonly busy = input<boolean>(false);

  // Uniform Stage Component I/O Contract — Outputs
  readonly quoteUpdated = output<QuoteDto>();
  readonly reloadRequested = output<void>();
  readonly conflictDetected = output<unknown>();
  readonly stageError = output<string>();

  // Local non-authoritative UI state (never persisted to storage)
  readonly inFlightAction = signal<PricingMutationKind | null>(null);
  readonly needsRepriceAfterEdit = signal(false);
  readonly conflictState = signal<PricingConflictInfo | null>(null);
  readonly errorState = signal<PricingMutationFailure | null>(null);

  private readonly syncedTerms = signal<CommercialTermsDraft>({
    durationInMonths: null,
    region: '',
    validUntil: '',
    notes: '',
  });
  private readonly draftTerms = signal<CommercialTermsDraft>({
    durationInMonths: null,
    region: '',
    validUntil: '',
    notes: '',
  });
  private readonly formInvalid = signal(false);

  private lastSyncedQuoteId: number | null = null;
  private lastLoadedPriceBookRegion: string | undefined = undefined;
  private priceBookContextLoaded = false;

  readonly commercialForm = this.fb.nonNullable.group({
    durationInMonths: [null as number | null, [Validators.min(1), Validators.max(120)]],
    region: ['', [Validators.maxLength(20)]],
    validUntil: [''],
    notes: [''],
  });

  readonly isBusy = computed(() => this.busy() || this.inFlightAction() !== null);
  readonly currencyCode = computed(() => this.quote().currency || 'USD');
  readonly lineItems = computed<readonly QuoteLineItemDto[]>(() => this.quote().lineItems ?? []);
  readonly hasCalculatedTotal = computed(() => {
    const total = this.quote().totalAmount;
    return total !== null && total !== undefined && Number.isFinite(total);
  });

  readonly canEditTerms = computed(() =>
    canAuthorCommercialTerms(this.quote(), this.wizardState()),
  );

  readonly hasDirtyCommercialEdits = computed(() =>
    isCommercialDraftDirty(this.syncedTerms(), this.draftTerms()),
  );

  readonly staleEvaluation = computed(() =>
    evaluateStalePrice(this.quote(), this.wizardState(), {
      dirtyEdits: this.hasDirtyCommercialEdits(),
      needsRepriceAfterEdit: this.needsRepriceAfterEdit(),
    }),
  );

  readonly submitEligibility = computed(() =>
    evaluateSubmitEligibility(this.quote(), this.wizardState(), {
      dirtyEdits: this.hasDirtyCommercialEdits(),
      needsRepriceAfterEdit: this.needsRepriceAfterEdit(),
      busy: this.isBusy(),
      activeConflict: this.conflictState() !== null,
    }),
  );

  readonly canRecalculate = computed(() =>
    canRecalculateQuote(this.quote(), this.wizardState(), this.isBusy()),
  );

  readonly canSaveCommercialTerms = computed(
    () =>
      this.canEditTerms() &&
      !this.isBusy() &&
      this.hasDirtyCommercialEdits() &&
      !this.formInvalid(),
  );

  constructor() {
    this.commercialForm.valueChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.refreshFormSignals());
    this.commercialForm.statusChanges
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.refreshFormSignals());

    effect(() => {
      const currentQuote = this.quote();
      untracked(() => {
        const quoteChanged = this.lastSyncedQuoteId !== currentQuote.id;
        if (quoteChanged) {
          this.lastSyncedQuoteId = currentQuote.id;
          this.needsRepriceAfterEdit.set(false);
          this.conflictState.set(null);
          this.errorState.set(null);
        }

        const extracted = extractCommercialTerms(currentQuote);
        this.syncedTerms.set(extracted);
        this.commercialForm.setValue(
          {
            durationInMonths: extracted.durationInMonths,
            region: extracted.region,
            validUntil: extracted.validUntil,
            notes: extracted.notes,
          },
          { emitEvent: false },
        );
        this.commercialForm.markAsPristine();
        this.draftTerms.set(extracted);
        this.formInvalid.set(this.commercialForm.invalid);

        const normalizedRegion = currentQuote.region?.trim() || undefined;
        if (
          !this.priceBookContextLoaded ||
          this.lastLoadedPriceBookRegion !== normalizedRegion
        ) {
          this.priceBookContextLoaded = true;
          this.lastLoadedPriceBookRegion = normalizedRegion;
          this.adapter.loadPriceBookContext(normalizedRegion);
        }
      });
    });

    effect(() => {
      const editable = this.canEditTerms();
      untracked(() => {
        if (editable) {
          this.commercialForm.enable({ emitEvent: false });
        } else {
          this.commercialForm.disable({ emitEvent: false });
        }
        this.formInvalid.set(this.commercialForm.invalid);
      });
    });
  }

  onSaveCommercialTerms(): void {
    if (!this.canSaveCommercialTerms()) {
      this.commercialForm.markAllAsTouched();
      return;
    }

    const currentQuote = this.quote();
    const request = buildCommercialUpdateRequest(currentQuote, this.draftTerms());

    this.inFlightAction.set('update');
    this.errorState.set(null);
    this.conflictState.set(null);

    this.adapter
      .updateCommercialTerms(currentQuote.id, request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result) => {
        this.inFlightAction.set(null);
        if (result.ok) {
          // Commercial terms changed; fail closed until a subsequent server calculate succeeds.
          this.needsRepriceAfterEdit.set(true);
          const updatedTerms = extractCommercialTerms(result.quote);
          this.syncedTerms.set(updatedTerms);
          this.draftTerms.set(updatedTerms);
          this.commercialForm.setValue(
            {
              durationInMonths: updatedTerms.durationInMonths,
              region: updatedTerms.region,
              validUntil: updatedTerms.validUntil,
              notes: updatedTerms.notes,
            },
            { emitEvent: false },
          );
          this.commercialForm.markAsPristine();
          this.formInvalid.set(this.commercialForm.invalid);
          this.quoteUpdated.emit(result.quote);
          return;
        }
        this.handleMutationFailure(result.failure);
      });
  }

  onResetCommercialTerms(): void {
    if (this.isBusy()) {
      return;
    }
    const baseline = this.syncedTerms();
    this.commercialForm.setValue(
      {
        durationInMonths: baseline.durationInMonths,
        region: baseline.region,
        validUntil: baseline.validUntil,
        notes: baseline.notes,
      },
      { emitEvent: false },
    );
    this.commercialForm.markAsPristine();
    this.draftTerms.set(baseline);
    this.formInvalid.set(this.commercialForm.invalid);
  }

  onCalculate(): void {
    if (!this.canRecalculate()) {
      return;
    }

    const currentQuote = this.quote();
    this.inFlightAction.set('calculate');
    this.errorState.set(null);
    this.conflictState.set(null);

    this.adapter
      .calculatePricing(currentQuote.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result) => {
        this.inFlightAction.set(null);
        if (result.ok) {
          this.needsRepriceAfterEdit.set(false);
          this.quoteUpdated.emit(result.quote);
          return;
        }
        this.handleMutationFailure(result.failure);
      });
  }

  onSubmitForApproval(): void {
    if (!this.submitEligibility().canSubmit) {
      return;
    }

    const currentQuote = this.quote();
    this.inFlightAction.set('submit');
    this.errorState.set(null);
    this.conflictState.set(null);

    this.adapter
      .submitForApproval(currentQuote.id, currentQuote.version ?? 0)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result) => {
        this.inFlightAction.set(null);
        if (result.ok) {
          this.quoteUpdated.emit(result.quote);
          return;
        }
        this.handleMutationFailure(result.failure);
      });
  }

  onReloadQuote(): void {
    if (this.isBusy()) {
      return;
    }
    this.conflictState.set(null);
    this.errorState.set(null);
    this.reloadRequested.emit();
  }

  dismissError(): void {
    this.errorState.set(null);
  }

  private handleMutationFailure(failure: PricingMutationFailure): void {
    if (failure.kind === 'conflict' && failure.conflict) {
      this.conflictState.set(failure.conflict);
      this.conflictDetected.emit(failure.rawError);
      return;
    }
    this.errorState.set(failure);
    this.stageError.emit(failure.message);
  }

  private refreshFormSignals(): void {
    const raw = this.commercialForm.getRawValue();
    const numericDuration =
      raw.durationInMonths === null || raw.durationInMonths === ('' as unknown as number)
        ? null
        : Number(raw.durationInMonths);
    this.draftTerms.set({
      durationInMonths:
        numericDuration !== null && Number.isFinite(numericDuration) ? numericDuration : null,
      region: raw.region ?? '',
      validUntil: raw.validUntil ?? '',
      notes: raw.notes ?? '',
    });
    this.formInvalid.set(this.commercialForm.invalid);
  }
}

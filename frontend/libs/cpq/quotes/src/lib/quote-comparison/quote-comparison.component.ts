import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DecimalPipe } from '@angular/common';
import { MatButtonModule } from '@angular/material/button';
import { finalize } from 'rxjs';
import { CRM_STATUS_TONES } from '@frontend/shared-models';
import { QuoteComparison, QuoteComparisonService } from './quote-comparison.service';

@Component({
  selector: 'cpq-quote-comparison',
  imports: [DecimalPipe, MatButtonModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section aria-label="Opportunity quote comparison" class="comparison">
      <h2>Alternative quotes</h2>
      <button mat-stroked-button type="button" (click)="load()" [disabled]="busy()">{{ result() ? 'Refresh comparison' : 'Compare opportunity quotes' }}</button>
      @if (busy()) { <p role="status">Loading comparison…</p> }
      @if (error(); as message) { <p class="comparison-error" role="alert">{{ message }}</p> }
      @if (result(); as comparison) {
        @if (comparison.quotes.length === 0) { <p>No quotes for this opportunity.</p> }
        @else {
          <p>Baseline: {{ baselineName() }}. Amount differences are only available for the same currency.</p>
          <p>Margin, valid-until and payment terms are unavailable in the current quote data.</p>
          <div class="table-scroll" tabindex="0" role="region" aria-label="Side-by-side quote comparison">
            <table>
              <caption>Quotes for opportunity {{ comparison.dealExternalId }}</caption>
              <thead><tr><th scope="col">Attribute</th>
                @for (quote of comparison.quotes; track quote.id) {
                  <th scope="col">{{ quote.quoteNumber }} — {{ quote.name }}
                    @if (quote.primary) { <span class="badge" [style.--badge-fill]="primaryTone.container" [style.--badge-tone]="primaryTone.ink">Primary</span> }
                    @else { <button mat-button type="button" class="mark-primary" [disabled]="busy()" (click)="markPrimary(quote.id)" [attr.aria-label]="'Mark ' + quote.quoteNumber + ' as Primary'">Mark as Primary</button> }
                  </th>
                }
              </tr></thead>
              <tbody>
                @for (row of rows; track row.key) {
                  <tr><th scope="row">{{ row.label }}</th>
                    @for (quote of comparison.quotes; track quote.id) {
                      <td>{{ value(quote, row.key) }}</td>
                    }
                  </tr>
                }
                <tr><th scope="row">Total delta vs baseline</th>
                  @for (quote of comparison.quotes; track quote.id) {
                    <td>@if (quote.delta.comparableCurrency) { {{ quote.delta.grandTotal | number:'1.2-2' }} {{ quote.currency }} ({{ quote.delta.grandTotalPercent ?? '—' }}%) } @else { Different currency — not comparable }</td>
                  }
                </tr>
                <tr><th scope="row">SKU changes vs baseline</th>
                  @for (quote of comparison.quotes; track quote.id) {
                    <td>Added: {{ quote.skuDiff.added.join(', ') || 'None' }}<br>Removed: {{ quote.skuDiff.removed.join(', ') || 'None' }}<br>Changed: {{ quote.skuDiff.changed.join(', ') || 'None' }}</td>
                  }
                </tr>
              </tbody>
            </table>
          </div>
        }
      }
    </section>
  `,
  styles: `
    /* Card per §5.7 (radius lg, surface, 1px line, shadow-card; title 16px / 700). */
    .comparison {
      display: block;
      padding: var(--crm-space-lg, 16px);
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      color: var(--crm-color-ink, #181818);
      font-size: var(--crm-font-size-sm, 0.8125rem);
    }
    h2 {
      margin: 0 0 var(--crm-space-md, 12px);
      font-size: var(--crm-font-size-xl, 1rem);
      font-weight: var(--crm-font-weight-bold, 700);
      line-height: 1.25;
    }
    p { margin: var(--crm-space-sm, 8px) 0 0; color: var(--crm-color-muted, #5c5c5c); }
    .comparison-error { color: var(--crm-color-danger, #ba0517); }
    .table-scroll { overflow-x: auto; margin-top: var(--crm-space-lg, 16px); }
    table { border-collapse: collapse; width: 100%; }
    caption {
      margin-bottom: var(--crm-space-sm, 8px);
      text-align: left;
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-muted, #5c5c5c);
    }
    th, td {
      padding: var(--crm-space-sm, 8px);
      text-align: left;
      vertical-align: top;
      border: 1px solid var(--crm-color-line, #e5e5e5);
      min-width: 160px;
    }
    thead th, tbody th {
      font-size: var(--crm-font-size-xs, 0.75rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      color: var(--crm-color-muted, #5c5c5c);
      background: var(--crm-color-neutral-container, #f3f3f3);
    }
    /* Pill per §5.8 in the success tone (CRM_STATUS_TONES.success). */
    .badge {
      display: inline-flex;
      align-items: center;
      height: 22px;
      margin-left: var(--crm-space-xs, 4px);
      padding: 0 var(--crm-space-sm, 8px);
      border-radius: var(--crm-radius-badge, 15rem);
      background: var(--badge-fill);
      box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--badge-tone) 35%, transparent);
      color: var(--crm-color-ink, #181818);
      font-size: var(--crm-font-size-xs, 0.75rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      line-height: 18px;
      white-space: nowrap;
    }
    .mark-primary { margin-top: var(--crm-space-xs, 4px); }
  `,
})
export class QuoteComparisonComponent {
  readonly dealExternalId = input.required<string>();
  readonly primaryChanged = output<void>();
  /** Primary pill tone, resolved through CRM_STATUS_TONES (UI-CRM-SLDS §2 MUST 3). */
  readonly primaryTone = CRM_STATUS_TONES.success;
  private readonly service = inject(QuoteComparisonService);
  private readonly destroyRef = inject(DestroyRef);
  readonly result = signal<QuoteComparison | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly baselineName = computed(() => this.result()?.quotes.find(q => q.id === this.result()?.baselineQuoteId)?.quoteNumber ?? 'None');
  private generation = 0;
  readonly rows = [
    { key: 'status', label: 'Status' }, { key: 'currency', label: 'Currency' },
    { key: 'listTotal', label: 'List total' }, { key: 'subtotal', label: 'Subtotal' },
    { key: 'discountTotal', label: 'Discount total' }, { key: 'discountPercent', label: 'Discount %' },
    { key: 'tax', label: 'Tax' }, { key: 'grandTotal', label: 'Grand total' },
    { key: 'netAmount', label: 'Net amount' }, { key: 'marginAmount', label: 'Margin amount' },
    { key: 'marginPercent', label: 'Margin %' }, { key: 'billingFrequencies', label: 'Billing frequencies' },
    { key: 'termMonths', label: 'Term (months)' }, { key: 'validUntil', label: 'Valid until' },
    { key: 'paymentTerms', label: 'Payment terms' }, { key: 'lineCount', label: 'Line count' },
  ] as const;

  constructor() {
    effect(() => {
      this.dealExternalId();
      untracked(() => { this.generation++; this.result.set(null); this.error.set(null); this.busy.set(false); });
    });
  }

  load(): void {
    if (this.busy() || !this.dealExternalId().trim()) return;
    const generation = ++this.generation;
    this.busy.set(true); this.error.set(null);
    this.service.compare(this.dealExternalId()).pipe(takeUntilDestroyed(this.destroyRef),
      finalize(() => { if (generation === this.generation) this.busy.set(false); })).subscribe({
      next: result => { if (generation === this.generation) this.result.set(result); },
      error: () => { if (generation === this.generation) this.error.set('Could not load comparison. Retry using the comparison button.'); },
    });
  }

  markPrimary(id: number): void {
    if (this.busy()) return;
    const generation = this.generation;
    this.busy.set(true); this.error.set(null);
    this.service.markPrimary(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        if (generation === this.generation) {
          this.busy.set(false);
          this.primaryChanged.emit();
          this.load();
        }
      },
      error: () => { if (generation === this.generation) { this.busy.set(false); this.error.set('Could not mark quote as primary. Refresh and retry.'); } },
    });
  }

  value(quote: QuoteComparison['quotes'][number], key: typeof this.rows[number]['key']): string {
    const value = quote[key];
    if (value == null) return 'Unavailable';
    return Array.isArray(value) ? value.join(', ') || 'Unavailable' : String(value);
  }
}

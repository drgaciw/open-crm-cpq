import { PercentPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import type { QuoteLineItemDto } from '@frontend/shared-models';
import { CurrencyFormatPipe } from '@frontend/shared-ui';

/** Read-only breakdown of line prices returned by the quote service. */
@Component({
  selector: 'cpq-wizard-pricing-lines',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CurrencyFormatPipe, MatIconModule, PercentPipe],
  template: `
    @if (lineItems().length === 0) {
      <div class="empty-lines" data-testid="pricing-lines-empty">
        <mat-icon aria-hidden="true">inventory_2</mat-icon>
        <p>No line items on this quote. Return to Configure to add products before pricing.</p>
      </div>
    } @else {
      <div class="table-scroll">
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
  `,
  styles: [
    `
      :host {
        display: block;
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
      .product-code {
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
        gap: var(--crm-space-md);
        padding: var(--crm-space-lg);
        border-radius: var(--crm-radius-sm);
        background: var(--crm-color-surface-muted, #f8fafc);
        color: var(--crm-color-text-muted, #475569);
      }

      .empty-lines p {
        margin: 0;
      }

      .explanation-chip,
      .period-chip {
        display: inline-flex;
        align-items: center;
        padding: 0.15rem 0.55rem;
        border-radius: 999px;
        font-size: 0.75rem;
        font-weight: 600;
        background: var(--crm-color-surface-muted, #f1f5f9);
        color: var(--crm-color-text-muted, #475569);
      }
    `,
  ],
})
export class WizardPricingLinesComponent {
  readonly lineItems = input.required<readonly QuoteLineItemDto[]>();
  readonly currencyCode = input.required<string>();
}

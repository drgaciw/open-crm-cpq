import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  inject,
  signal,
} from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  FormBuilder,
  ReactiveFormsModule,
  type ValidatorFn,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTabsModule } from '@angular/material/tabs';
import { RouterLink } from '@angular/router';
import {
  CurrencyFormatPipe,
  EmptyStateComponent,
  PageHeaderComponent,
} from '@frontend/shared-ui';
import {
  CUSTOMER_REGION_LABELS,
  PRICING_PRODUCT_TYPE_LABELS,
  PRICING_PRODUCT_TYPES,
  PricingContext,
  PricingProductType,
  PricingResult,
  SUBSCRIPTION_TYPE_LABELS,
  SubscriptionType,
} from '@frontend/shared-models';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
import { BulkSimulatorComponent } from '../bulk-simulator/bulk-simulator.component';
import { loadSimulatorExample } from './simulator-example';

const wholeNumber: ValidatorFn = ({ value }) =>
  value == null || Number.isInteger(value) ? null : { wholeNumber: true };

/** Prefer message; append errorCode when present (H1 shape). */
function httpErrorMessage(err: unknown, fallback: string): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || fallback;
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

@Component({
  selector: 'cpq-simulator-page',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    MatTabsModule,
    RouterLink,
    PageHeaderComponent,
    EmptyStateComponent,
    CurrencyFormatPipe,
    BulkSimulatorComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header
      title="Pricing Simulator"
      subtitle="What-if sandbox — POST /api/v1/pricing/simulate does not persist. Bulk uses POST /api/v1/pricing/simulate/bulk."
    >
      @if (selectedMode() === 0) {
        <div actions>
          <button
            mat-flat-button
            color="primary"
            type="button"
            data-testid="simulator-simulate"
            [disabled]="form.invalid || loading()"
            (click)="onSimulate()"
          >
            <mat-icon>play_arrow</mat-icon>
            Simulate
          </button>
          <button
            mat-stroked-button
            type="button"
            data-testid="simulator-audited-execute"
            [disabled]="form.invalid || loading()"
            (click)="onAuditedExecute()"
          >
            Audited execute
          </button>
          <a mat-button routerLink="/rule-sets" data-testid="simulator-compare-link">
            Compare on rule sets
          </a>
        </div>
      }
    </app-page-header>

    <mat-tab-group
      class="mode-tabs"
      animationDuration="0ms"
      (selectedIndexChange)="selectedMode.set($event)"
    >
      <mat-tab label="Single">
    <div class="simulator-layout">
      <mat-card class="panel form-panel" appearance="outlined">
        <mat-card-header>
          <mat-card-title>Pricing context</mat-card-title>
          <mat-card-subtitle>Use a pricing customer's external ID and a product SKU from the selected region's price book.</mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          <form class="form-grid" [formGroup]="form" (ngSubmit)="onSimulate()">
            <mat-form-field appearance="outline">
              <mat-label>Customer external ID</mat-label>
              <input matInput formControlName="customerExternalId" autocomplete="off" />
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Product external ID</mat-label>
              <input matInput formControlName="productExternalId" autocomplete="off" />
            </mat-form-field>

            <mat-form-field appearance="outline" data-testid="simulator-line-type">
              <mat-label>Line type</mat-label>
              <mat-select formControlName="lineItemType">
                @for (t of lineTypes; track t) {
                  <mat-option [value]="t">{{ lineTypeLabels[t] }}</mat-option>
                }
              </mat-select>
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Quantity</mat-label>
              <input matInput type="number" formControlName="quantity" min="1" />
              @if (form.controls.quantity.hasError('wholeNumber')) {
                <mat-error>Enter a whole quantity.</mat-error>
              }
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>List price override</mat-label>
              <input matInput type="number" formControlName="listPriceOverride" min="0" step="0.01" />
              <mat-hint>Optional; default list is server-side</mat-hint>
            </mat-form-field>

            <mat-form-field appearance="outline" data-testid="simulator-region">
              <mat-label>Region</mat-label>
              <mat-select formControlName="region">
                @for (r of regions; track r) {
                  <mat-option [value]="r">{{ regionLabels[r] ?? r }}</mat-option>
                }
              </mat-select>
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Currency</mat-label>
              <mat-select formControlName="currency">
                @for (c of currencies; track c) {
                  <mat-option [value]="c">{{ c }}</mat-option>
                }
              </mat-select>
            </mat-form-field>

            <mat-form-field appearance="outline" data-testid="simulator-term">
              <mat-label>Term (months)</mat-label>
              <input matInput type="number" formControlName="durationInMonths" min="1" />
              <mat-hint>Sent as durationInMonths</mat-hint>
              @if (form.controls.durationInMonths.hasError('wholeNumber')) {
                <mat-error>Enter a whole number of months.</mat-error>
              }
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Subscription type</mat-label>
              <mat-select formControlName="subscriptionType">
                @for (t of subscriptionTypes; track t) {
                  <mat-option [value]="t">{{ subscriptionTypeLabels[t] ?? t }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
          </form>
        </mat-card-content>
      </mat-card>

      <mat-card class="panel result-panel" appearance="outlined">
        <mat-card-header>
          <mat-card-title>Result</mat-card-title>
          <mat-card-subtitle>PricingResult from the last run</mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          @if (error()) {
            <app-empty-state
              icon="error_outline"
              title="Simulation failed"
              [message]="error()!"
              actionLabel="Dismiss"
              (action)="clearError()"
            />
          } @else if (!result()) {
            <app-empty-state
              icon="science"
              title="No simulation yet"
              message="Fill the form and click Simulate. That posts /api/v1/pricing/simulate and does not write an audit."
            />
          } @else {
            <div class="success-banner" role="status">
              <mat-icon>check_circle</mat-icon>
              <span>
                @if (lastRun() === 'execute') {
                  Audited execute OK — approval {{ result()!.approvalState ?? 'APPROVED' }}
                } @else {
                  Simulation OK — not audited — approval {{ result()!.approvalState ?? 'APPROVED' }}
                }
                @if (result()!.executionTimeMs !== null && result()!.executionTimeMs !== undefined) {
                  · {{ result()!.executionTimeMs }} ms
                }
              </span>
            </div>

            <div class="metrics-row">
              <div class="metric">
                <span class="metric-label">Net</span>
                <span class="metric-value">{{
                  $safeNavigationMigration(result()!.waterfall?.netPrice) | currencyFormat: currencyCode()
                }}</span>
              </div>
              <div class="metric">
                <span class="metric-label">ARR</span>
                <span class="metric-value">{{
                  $safeNavigationMigration(result()!.financialMetrics?.arr) | currencyFormat: currencyCode()
                }}</span>
              </div>
              <div class="metric">
                <span class="metric-label">Margin</span>
                <span class="metric-value"
                  >{{ result()!.financialMetrics?.estimatedMarginPct ?? '-' }}%</span
                >
              </div>
            </div>

            <h3 class="section-title">Line results</h3>
            <div class="table-wrap">
              <table class="line-table">
                <thead>
                  <tr>
                    <th>Product</th>
                    <th>Qty</th>
                    <th>List</th>
                    <th>Unit</th>
                    <th>Final</th>
                  </tr>
                </thead>
                <tbody>
                  @for (line of result()!.lineResults ?? []; track line.productExternalId) {
                    <tr>
                      <td>{{ line.productExternalId }}</td>
                      <td>{{ line.quantity }}</td>
                      <td>{{ line.listPrice | currencyFormat: currencyCode() }}</td>
                      <td>{{ line.unitPrice | currencyFormat: currencyCode() }}</td>
                      <td>{{ line.finalPrice | currencyFormat: currencyCode() }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </mat-card-content>
      </mat-card>
    </div>
      </mat-tab>
      <mat-tab label="Bulk">
        <cpq-bulk-simulator />
      </mat-tab>
    </mat-tab-group>
  `,
  styles: [
    `
      /* SLDS 2 contract (docs/design/UI-CRM-SLDS-design-contract.md): tokens only (§2, §3). */
      .mode-tabs {
        background: transparent;
      }

      .simulator-layout {
        display: grid;
        grid-template-columns: minmax(280px, 1fr) minmax(280px, 1fr);
        gap: var(--crm-space-lg, 16px);
        padding: var(--crm-space-lg, 16px) 0 var(--crm-space-xl, 24px);
      }

      /* Card per §5.7: radius lg(20), surface, 1px line, shadow-card; title 16px / 700. */
      .panel {
        min-width: 0;
        background: var(--crm-color-surface, #fff);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-lg, 20px);
        box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      }

      .panel mat-card-title {
        font-size: var(--crm-font-size-xl, 1rem);
        font-weight: var(--crm-font-weight-bold, 700);
        line-height: 1.25;
        color: var(--crm-color-ink, #181818);
      }

      .panel mat-card-subtitle {
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-muted, #5c5c5c);
      }

      /* Form rows per §5.6: row gap md(12). */
      .form-grid {
        display: grid;
        grid-template-columns: 1fr 1fr;
        gap: var(--crm-space-xs, 4px) var(--crm-space-md, 12px);
        margin-top: var(--crm-space-sm, 8px);
      }

      .success-banner {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        margin-bottom: var(--crm-space-lg, 16px);
        background: var(--crm-color-success-container, #cdefc4);
        color: var(--crm-color-success-ink, #194e31);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      /* Metric tiles follow the record-header highlights (§5.3): 12px muted label, ink value. */
      .metrics-row {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
        margin-bottom: var(--crm-space-lg, 16px);
      }

      .metric {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-xxs, 2px);
        min-width: 112px;
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-neutral-container, #f3f3f3);
      }

      .metric-label {
        font-size: var(--crm-font-size-xs, 0.75rem);
        line-height: 1.25;
        color: var(--crm-color-muted, #5c5c5c);
      }

      .metric-value {
        font-size: var(--crm-font-size-title, 1.125rem);
        font-weight: var(--crm-font-weight-bold, 700);
        line-height: 1.25;
        color: var(--crm-color-ink, #181818);
      }

      .section-title {
        margin: 0 0 var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-xl, 1rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-ink, #181818);
      }

      .table-wrap {
        overflow-x: auto;
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-md, 8px);
      }

      /* Data table per §5.4: 32px header band, 36px rows, sm(8) cells with lg(16) outer cells. */
      .line-table {
        width: 100%;
        border-collapse: collapse;
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
      }

      .line-table th,
      .line-table td {
        text-align: left;
        padding: 0 var(--crm-space-sm, 8px);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .line-table th:first-child,
      .line-table td:first-child {
        padding-left: var(--crm-space-lg, 16px);
      }

      .line-table th:last-child,
      .line-table td:last-child {
        padding-right: var(--crm-space-lg, 16px);
      }

      .line-table th {
        height: 32px;
        background: var(--crm-color-neutral-container, #f3f3f3);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-muted, #5c5c5c);
      }

      .line-table td {
        height: 36px;
      }

      .line-table tbody tr:last-child td {
        border-bottom: 0;
      }

      .line-table tbody tr:hover td {
        background: var(--crm-color-neutral-container, #f3f3f3);
      }

      @media (max-width: 960px) {
        .simulator-layout {
          grid-template-columns: 1fr;
          padding: var(--crm-space-lg, 16px) 0 var(--crm-space-xl, 24px);
        }

        .form-grid {
          grid-template-columns: 1fr;
        }
      }
    `,
  ],
})
export class SimulatorPageComponent {
  private readonly fb = inject(FormBuilder);
  private readonly pricingExecution = inject(PricingExecutionService);

  readonly lineTypes = PRICING_PRODUCT_TYPES;
  readonly lineTypeLabels = PRICING_PRODUCT_TYPE_LABELS;
  readonly regions = [
    'NA',
    'EMEA',
    'APAC',
    'LATAM',
    'DEMO-NA',
    'DEMO-EMEA',
    'DEMO-APAC',
    'DEMO-LATAM',
    'DEMO-GLOBAL',
  ] as const;
  readonly currencies = ['USD', 'EUR', 'GBP'] as const;
  readonly subscriptionTypes: SubscriptionType[] = ['NEW', 'AMENDMENT', 'RENEWAL'];
  readonly regionLabels: Record<string, string> = {
    ...CUSTOMER_REGION_LABELS,
    'DEMO-NA': 'DEMO-NA',
    'DEMO-EMEA': 'DEMO-EMEA',
    'DEMO-APAC': 'DEMO-APAC',
    'DEMO-LATAM': 'DEMO-LATAM',
    'DEMO-GLOBAL': 'DEMO-GLOBAL',
  };
  readonly subscriptionTypeLabels: Record<string, string> = SUBSCRIPTION_TYPE_LABELS;

  readonly selectedMode = signal(0);
  readonly loading = signal(false);
  readonly lastRun = signal<'simulate' | 'execute' | null>(null);
  readonly result = signal<PricingResult | null>(null);
  readonly error = signal<string | null>(null);
  protected readonly currencyCode = signal('USD');

  readonly form = this.fb.nonNullable.group({
    customerExternalId: [
      '',
      [Validators.required, Validators.pattern(/\S/)],
    ],
    productExternalId: [
      '',
      [Validators.required, Validators.pattern(/\S/)],
    ],
    lineItemType: ['SAAS_SEAT_NAMED' as PricingProductType, Validators.required],
    quantity: [
      5,
      [Validators.required, Validators.min(1), wholeNumber],
    ],
    listPriceOverride: [null as number | null],
    region: ['NA', Validators.required],
    currency: ['USD', Validators.required],
    durationInMonths: [
      12,
      [Validators.required, Validators.min(1), wholeNumber],
    ],
    subscriptionType: [
      'NEW' as SubscriptionType,
      Validators.required,
    ],
  });

  constructor() {
    const changeDetector = inject(ChangeDetectorRef);
    loadSimulatorExample(inject(HttpClient)).pipe(takeUntilDestroyed()).subscribe(example => {
      if (this.form.dirty) return;
      this.form.patchValue(example);
      changeDetector.markForCheck();
    });
  }

  onSimulate(): void {
    this.run('simulate');
  }

  /** Writes an audit record. The default Simulate action does not call this. */
  onAuditedExecute(): void {
    this.run('execute');
  }

  private run(mode: 'simulate' | 'execute'): void {
    // A second click or form submit can arrive before the buttons render as disabled.
    if (this.loading()) {
      return;
    }
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    const context = this.toContext();
    this.requestFor(mode, context).subscribe({
      next: (pricingResult) => {
        if (pricingResult.success) {
          this.currencyCode.set(context.currency ?? 'USD');
          this.lastRun.set(mode);
          this.result.set(pricingResult);
          this.error.set(null);
        } else {
          this.result.set(null);
          this.lastRun.set(null);
          this.error.set(pricingResult.errorMessage ?? this.failureFallback(mode));
        }
        this.loading.set(false);
      },
      error: (err: unknown) => {
        this.result.set(null);
        this.lastRun.set(null);
        this.error.set(httpErrorMessage(err, this.transportFallback(mode)));
        this.loading.set(false);
      },
    });
  }

  private requestFor(mode: 'simulate' | 'execute', context: PricingContext) {
    switch (mode) {
      case 'simulate':
        return this.pricingExecution.simulate(context);
      case 'execute':
        return this.pricingExecution.execute(context);
      default: {
        const unexpected: never = mode;
        return unexpected;
      }
    }
  }

  private failureFallback(mode: 'simulate' | 'execute'): string {
    switch (mode) {
      case 'simulate':
        return 'Pricing simulate returned success=false';
      case 'execute':
        return 'Pricing execute returned success=false';
      default: {
        const unexpected: never = mode;
        return unexpected;
      }
    }
  }

  private transportFallback(mode: 'simulate' | 'execute'): string {
    switch (mode) {
      case 'simulate':
        return 'Failed to simulate pricing';
      case 'execute':
        return 'Failed to execute pricing';
      default: {
        const unexpected: never = mode;
        return unexpected;
      }
    }
  }

  clearError(): void {
    this.error.set(null);
  }

  /** Test helper: clear result panel. */
  clearResultForTest(): void {
    this.result.set(null);
    this.error.set(null);
  }

  /** Test helper: surface the error empty-state. */
  setErrorForTest(message: string | null): void {
    this.error.set(message);
    if (message) {
      this.result.set(null);
    }
  }

  private toContext(): PricingContext {
    const v = this.form.getRawValue();
    const override = v.listPriceOverride;
    return {
      customerExternalId: v.customerExternalId.trim(),
      quoteExternalId: 'Q-SIM-001',
      region: v.region,
      currency: v.currency,
      durationInMonths: v.durationInMonths,
      subscriptionType: v.subscriptionType,
      lineItems: [
        {
          productExternalId: v.productExternalId.trim(),
          lineItemType: v.lineItemType,
          quantity: v.quantity,
          ...(override != null && !Number.isNaN(override)
            ? { listPriceOverride: Number(override) }
            : {}),
        },
      ],
    };
  }
}

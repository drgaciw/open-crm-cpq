import {
  ChangeDetectionStrategy,
  Component,
  inject,
  OnDestroy,
  signal,
} from '@angular/core';
import type { Subscription } from 'rxjs';
import { ScrollingModule } from '@angular/cdk/scrolling';
import { TextFieldModule } from '@angular/cdk/text-field';
import { MatButtonModule } from '@angular/material/button';
import { PricingExecutionService } from '@frontend/cpq-pricing-data-access';
import {
  BulkPricingSimulationResponse,
  CRM_STATUS_TONES,
  type CrmStatusTone,
  PricingContext,
  PricingResult,
} from '@frontend/shared-models';
import { CopyButtonComponent, TableColumn } from '@frontend/shared-ui';
import { MOCK_BULK_CONTEXTS } from '../pricing-simulator.mock';

const BULK_SOFT_CAP = 50;
/** Virtual-scroll item size; matches the §5.4 data-table body row (36px). */
const RESULT_ROW_HEIGHT = 36;
const RESULT_VIEWPORT_MAX = 400;

interface BulkResultRow {
  quoteExternalId: string;
  customerExternalId: string;
  region: string;
  subscriptionType: string;
  status: 'Success' | 'Failed';
  productExternalId: string;
  net: number | string;
  arr: number | string;
  approvalState: string;
  errorMessage: string;
}

type ParsedContexts =
  | { ok: true; contexts: PricingContext[] }
  | { ok: false; reason: 'invalid' | 'too-few' }
  | { ok: false; reason: 'context-errors'; issues: string[] };

const MAX_REPORTED_ISSUES = 5;

function describeType(value: unknown): string {
  if (value === null) {
    return 'null';
  }
  return Array.isArray(value) ? 'an array' : typeof value;
}

/** Per-context shape check: index (1-based, matching result row labels) plus reason. */
function validateContexts(contexts: unknown[]): string[] {
  const issues: string[] = [];
  contexts.forEach((context, index) => {
    const label = `Context ${index + 1}`;
    if (context === null || typeof context !== 'object' || Array.isArray(context)) {
      issues.push(`${label}: expected an object but got ${describeType(context)}.`);
      return;
    }
    const lineItems = (context as { lineItems?: unknown }).lineItems;
    if (!Array.isArray(lineItems)) {
      issues.push(`${label}: lineItems is missing or not an array.`);
    } else if (lineItems.length === 0) {
      issues.push(`${label}: lineItems is empty.`);
    }
  });
  return issues;
}

interface RequestFailure {
  status: number | null;
  code: string | null;
  message: string;
}

function toRequestFailure(err: unknown): RequestFailure {
  const e = err as {
    status?: unknown;
    errorCode?: unknown;
    message?: unknown;
    error?: { errorCode?: unknown; code?: unknown; message?: unknown } | string | null;
  } | null;
  const body = e?.error && typeof e.error === 'object' ? e.error : null;
  const pick = (...values: unknown[]): string | null =>
    values.find((v): v is string => typeof v === 'string' && v.length > 0) ?? null;
  return {
    status: typeof e?.status === 'number' ? e.status : null,
    code: pick(body?.errorCode, body?.code, e?.errorCode),
    message: pick(body?.message, typeof e?.error === 'string' ? e.error : null, e?.message) ?? '',
  };
}

function formatRequestFailure(failure: RequestFailure): string {
  const parts: string[] = [];
  if (failure.status === 0) {
    parts.push('network error');
  } else if (failure.status !== null) {
    parts.push(`HTTP ${failure.status}`);
  }
  if (failure.code) {
    parts.push(failure.code);
  }
  const detail = parts.length ? ` (${parts.join(', ')})` : '';
  const message = failure.message ? `: ${failure.message}` : '.';
  return `Bulk simulation failed${detail}${message}`;
}

function parseContexts(raw: string): ParsedContexts {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { ok: false, reason: 'invalid' };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return { ok: false, reason: 'invalid' };
  }

  const contexts = contextsFromParsed(parsed);
  if (!contexts) {
    return { ok: false, reason: 'invalid' };
  }
  if (contexts.length < 2) {
    return { ok: false, reason: 'too-few' };
  }
  const issues = validateContexts(contexts);
  if (issues.length > 0) {
    return { ok: false, reason: 'context-errors', issues };
  }
  return { ok: true, contexts };
}

function contextsFromParsed(parsed: unknown): PricingContext[] | null {
  if (Array.isArray(parsed)) {
    return parsed as PricingContext[];
  }
  if (!parsed || typeof parsed !== 'object') {
    return null;
  }
  const record = parsed as { contexts?: unknown };
  if (Array.isArray(record.contexts)) {
    return record.contexts as PricingContext[];
  }
  return [parsed as PricingContext];
}

function toRow(
  context: PricingContext | null,
  result: PricingResult | undefined,
  index: number,
): BulkResultRow {
  const success = result?.success === true;
  const fromResult = result?.lineResults?.find((line) => line?.productExternalId)
    ?.productExternalId;
  const fromContext = context?.lineItems?.find((line) => line?.productExternalId)
    ?.productExternalId;

  return {
    quoteExternalId: context?.quoteExternalId ?? `Context ${index + 1}`,
    customerExternalId: context?.customerExternalId ?? '',
    region: context?.region ?? '',
    subscriptionType: context?.subscriptionType ?? '',
    status: success ? 'Success' : 'Failed',
    productExternalId: fromResult || fromContext || '',
    net: result?.waterfall?.netPrice ?? '',
    arr: result?.financialMetrics?.arr ?? '',
    approvalState: result?.approvalState ?? '',
    errorMessage: success ? '' : (result?.errorMessage ?? ''),
  };
}

@Component({
  selector: 'cpq-bulk-simulator',
  standalone: true,
  imports: [MatButtonModule, CopyButtonComponent, ScrollingModule, TextFieldModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section data-testid="bulk-simulator" class="bulk-simulator">
      <label class="json-label" for="bulk-json-input">Pricing contexts (JSON)</label>
      <textarea
        id="bulk-json-input"
        data-testid="bulk-json-input"
        class="json-input"
        cdkTextareaAutosize
        cdkAutosizeMinRows="4"
        cdkAutosizeMaxRows="20"
        [value]="jsonText()"
        (input)="onJsonInput($event)"
        placeholder="Paste a JSON array of pricing contexts, or { &quot;contexts&quot;: [...] }"
      ></textarea>

      <div class="actions">
        <button
          mat-flat-button
          color="primary"
          type="button"
          data-testid="bulk-simulate"
          (click)="simulate()"
        >
          Simulate bulk
        </button>
        <button
          mat-stroked-button
          type="button"
          data-testid="bulk-load-sample"
          (click)="loadSample()"
        >
          Load sample
        </button>
        <label class="file-label">
          Upload JSON
          <input
            data-testid="bulk-file-input"
            type="file"
            accept=".json,application/json"
            (change)="onFileSelected($event)"
          />
        </label>
      </div>

      @if (validationError(); as message) {
        <div role="alert" class="validation" data-testid="bulk-validation-error">
          <p>{{ message }}</p>
          @if (validationIssues().length) {
            <ul data-testid="bulk-validation-issues">
              @for (issue of validationIssues(); track $index) {
                <li>{{ issue }}</li>
              }
            </ul>
          }
        </div>
      }

      @if (requestError(); as message) {
        <p role="alert" class="validation request-error" data-testid="bulk-request-error">{{ message }}</p>
      }

      @if (overCap()) {
        <p role="status" class="cap-warning">
          More than {{ softCap }} pricing contexts. Bulk simulate still runs; large batches may be slow.
        </p>
      }

      @if (response(); as result) {
        <div data-testid="bulk-summary" class="summary">
          <div class="summary-metrics">
            <p class="summary-metric">Total requests: {{ result.totalRequests }}</p>
            <p class="summary-metric">Successful requests: {{ result.successfulRequests }}</p>
            <p class="summary-metric">Failed requests: {{ result.failedRequests }}</p>
            <p class="summary-metric">Total execution time: {{ result.totalExecutionTimeMs }} ms</p>
          </div>
          <div class="summary-actions">
            <button
              mat-stroked-button
              type="button"
              data-testid="bulk-download-results"
              (click)="downloadResults()"
            >
              Download results JSON
            </button>
            <app-copy-button
              [value]="resultsJson()"
              label="Copy results JSON"
              data-testid="bulk-copy-results"
            />
          </div>
        </div>

        <div
          data-testid="data-table"
          class="virtual-table"
          role="region"
          aria-label="Bulk simulation results"
          tabindex="0"
        >
          <div class="virtual-header" role="row">
            @for (col of columns; track col.key) {
              <span class="virtual-th" role="columnheader">{{ col.header }}</span>
            }
          </div>
          <cdk-virtual-scroll-viewport
            [itemSize]="rowHeight"
            [style.height.px]="viewportHeight()"
            class="virtual-viewport"
            data-testid="bulk-virtual-viewport"
          >
            <table class="virtual-body">
              <tbody>
                <tr *cdkVirtualFor="let row of rows(); trackBy: trackByIndex" class="virtual-row">
                  @for (col of columns; track col.key) {
                    <td class="virtual-td">
                      @if (col.key === 'status') {
                        <span
                          class="status-pill"
                          [style.--status-pill-fill]="statusTone(row.status).container"
                          [style.--status-pill-tone]="statusTone(row.status).ink"
                          >{{ row.status }}</span
                        >
                      } @else {
                        {{ $any(row)[col.key] }}
                      }
                    </td>
                  }
                </tr>
              </tbody>
            </table>
          </cdk-virtual-scroll-viewport>
        </div>
      }
    </section>
  `,
  styles: [
    `
      /* SLDS 2 contract (docs/design/UI-CRM-SLDS-design-contract.md): tokens only (§2, §3). */
      .bulk-simulator {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-md, 12px);
        padding: var(--crm-space-lg, 16px) 0 var(--crm-space-xl, 24px);
      }

      .json-label {
        font-size: var(--crm-font-size-sm, 0.8125rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-ink, #181818);
      }

      /* Field look per §5.6: radius md(8), line-strong outline, weak on hover, brand on focus. */
      .json-input {
        width: 100%;
        box-sizing: border-box;
        font-family: ui-monospace, monospace;
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
        background: var(--crm-color-surface, #fff);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border: 1px solid var(--crm-color-line-strong, #c9c9c9);
        border-radius: var(--crm-radius-md, 8px);
        caret-color: var(--crm-color-brand, #066afe);
      }

      .json-input::placeholder {
        color: var(--crm-color-weak, #747474);
      }

      .json-input:hover {
        border-color: var(--crm-color-weak, #747474);
      }

      .json-input:focus {
        border-color: var(--crm-color-brand, #066afe);
      }

      .actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
      }

      .file-label {
        display: inline-flex;
        flex-direction: column;
        gap: var(--crm-space-xs, 4px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-muted, #5c5c5c);
      }

      .file-label input {
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
      }

      /* Token banners (same look as .crm-dialog-banner, §5.12): danger / warning on their containers. */
      .validation,
      .cap-warning {
        margin: 0;
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .validation {
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      .validation p,
      .validation ul {
        margin: 0;
      }

      .validation ul {
        margin-top: var(--crm-space-xs, 4px);
        padding-left: var(--crm-space-lg, 16px);
      }

      .cap-warning {
        background: var(--crm-color-warning-container, #fef1cd);
        color: var(--crm-color-warning-ink, #8c4b02);
      }

      /* Summary card per §5.7: radius lg(20), surface, 1px line, shadow-card. */
      .summary {
        padding: var(--crm-space-lg, 16px);
        background: var(--crm-color-surface, #fff);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-lg, 20px);
        box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      }

      .summary-metrics {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-md, 12px);
      }

      .summary-metric {
        margin: 0;
        min-width: 112px;
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-neutral-container, #f3f3f3);
        font-size: var(--crm-font-size-md, 0.875rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-ink, #181818);
      }

      .summary-actions {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        margin-top: var(--crm-space-md, 12px);
      }

      /* Data table per §5.4: 32px header band, 36px rows, sm(8) cells with lg(16) outer cells. */
      .virtual-table {
        background: var(--crm-color-surface, #fff);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-lg, 20px);
        box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
        overflow-x: auto;
      }

      .virtual-table:focus-visible {
        outline: 2px solid var(--crm-color-brand, #066afe);
        outline-offset: -2px;
      }

      /* Scroll the header and virtual viewport together. Reserve the same vertical gutter. */
      .virtual-header,
      .virtual-viewport {
        min-width: 65rem;
        scrollbar-gutter: stable;
      }

      .virtual-header,
      .virtual-row {
        display: grid;
        grid-template-columns: repeat(10, minmax(0, 1fr));
        align-items: center;
      }

      .virtual-header {
        overflow: hidden;
        min-height: 32px;
        background: var(--crm-color-neutral-container, #f3f3f3);
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .virtual-th {
        padding: 0 var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-muted, #5c5c5c);
      }

      .virtual-viewport {
        overflow-y: auto;
      }

      .virtual-body {
        width: 100%;
        border-collapse: collapse;
        table-layout: fixed;
      }

      .virtual-row {
        box-sizing: border-box;
        height: 36px;
        border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
      }

      .virtual-row:last-child {
        border-bottom: none;
      }

      .virtual-row:hover {
        background: var(--crm-color-neutral-container, #f3f3f3);
      }

      .virtual-td {
        padding: 0 var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-sm, 0.8125rem);
        color: var(--crm-color-ink, #181818);
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }

      .virtual-th:first-child,
      .virtual-td:first-child {
        padding-left: var(--crm-space-lg, 16px);
      }

      .virtual-th:last-child,
      .virtual-td:last-child {
        padding-right: var(--crm-space-lg, 16px);
      }

      /* Status pill per §5.8: 22px, badge radius, sm(8) sides, 12px / 600 ink, tone fill + 35% tone inset. */
      .status-pill {
        display: inline-flex;
        align-items: center;
        height: 22px;
        padding: 0 var(--crm-space-sm, 8px);
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--status-pill-fill);
        box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--status-pill-tone) 35%, transparent);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        line-height: 18px;
        color: var(--crm-color-ink, #181818);
        white-space: nowrap;
      }
    `,
  ],
})
export class BulkSimulatorComponent implements OnDestroy {
  private readonly pricingExecution = inject(PricingExecutionService);

  private sequence = 0;
  private request?: Subscription;
  private reader?: FileReader;

  readonly softCap = BULK_SOFT_CAP;
  readonly rowHeight = RESULT_ROW_HEIGHT;
  readonly columns: TableColumn[] = [
    { key: 'quoteExternalId', header: 'Quote', sortable: false },
    { key: 'customerExternalId', header: 'Customer', sortable: false },
    { key: 'region', header: 'Region', sortable: false },
    { key: 'subscriptionType', header: 'Subscription', sortable: false },
    { key: 'status', header: 'Status', sortable: false },
    { key: 'productExternalId', header: 'Product', sortable: false },
    { key: 'net', header: 'Net', sortable: false },
    { key: 'arr', header: 'ARR', sortable: false },
    { key: 'approvalState', header: 'Approval', sortable: false },
    { key: 'errorMessage', header: 'Error', sortable: false },
  ];

  readonly jsonText = signal('');
  readonly validationError = signal<string | null>(null);
  readonly validationIssues = signal<string[]>([]);
  readonly requestError = signal<string | null>(null);
  readonly overCap = signal(false);
  readonly response = signal<BulkPricingSimulationResponse | null>(null);
  readonly rows = signal<BulkResultRow[]>([]);
  readonly resultsJson = signal('');

  /** Success / Failed pill tone, resolved through CRM_STATUS_TONES (contract §2 MUST 3). */
  statusTone(status: BulkResultRow['status']): CrmStatusTone {
    return status === 'Success' ? CRM_STATUS_TONES.success : CRM_STATUS_TONES.danger;
  }

  viewportHeight(): number {
    return Math.min(this.rows().length * RESULT_ROW_HEIGHT, RESULT_VIEWPORT_MAX);
  }

  /** Rows correlate to inputs by index; quote/customer IDs may repeat. */
  trackByIndex = (index: number) => index;

  onJsonInput(event: Event): void {
    const target = event.target;
    if (!(target instanceof HTMLTextAreaElement)) {
      return;
    }
    this.invalidateResults();
    this.jsonText.set(target.value);
  }

  loadSample(): void {
    this.invalidateResults();
    this.jsonText.set(JSON.stringify(MOCK_BULK_CONTEXTS));
  }

  ngOnDestroy(): void {
    this.cancelPending();
  }

  private cancelPending(): void {
    // Invalidate callbacks before cancellation, including already queued file reads.
    this.sequence++;
    this.request?.unsubscribe();
    this.request = undefined;
    this.reader?.abort();
    this.reader = undefined;
  }

  private invalidateResults(): void {
    this.cancelPending();
    this.clearErrors();
    this.response.set(null);
    this.rows.set([]);
    this.resultsJson.set('');
    this.overCap.set(false);
  }

  private clearErrors(): void {
    this.validationError.set(null);
    this.validationIssues.set([]);
    this.requestError.set(null);
  }

  onFileSelected(event: Event): void {
    const input = event.target;
    if (!(input instanceof HTMLInputElement)) {
      return;
    }
    const file = input.files?.[0];
    if (!file) {
      return;
    }
    this.invalidateResults();
    this.jsonText.set('');
    const sequence = this.sequence;
    const reader = new FileReader();
    this.reader = reader;
    reader.onload = () => {
      if (sequence !== this.sequence) return;
      this.reader = undefined;
      this.jsonText.set(typeof reader.result === 'string' ? reader.result : '');
    };
    reader.readAsText(file);
  }

  simulate(): void {
    this.invalidateResults();
    const parsed = parseContexts(this.jsonText());
    if (!parsed.ok) {
      if (parsed.reason === 'context-errors') {
        const shown = parsed.issues.slice(0, MAX_REPORTED_ISSUES);
        const hidden = parsed.issues.length - shown.length;
        this.validationError.set(
          `Invalid pricing contexts: ${parsed.issues.length} of the entries cannot be simulated.`,
        );
        this.validationIssues.set(
          hidden > 0 ? [...shown, `...and ${hidden} more.`] : shown,
        );
      } else {
        this.validationError.set(
          parsed.reason === 'invalid'
            ? 'Invalid JSON'
            : 'At least 2 pricing contexts are required.',
        );
      }
      return;
    }

    this.overCap.set(parsed.contexts.length > BULK_SOFT_CAP);
    const sequence = this.sequence;
    this.request = this.pricingExecution.simulateBulk({ contexts: parsed.contexts }).subscribe({
      next: (response) => {
        if (sequence !== this.sequence) return;
        this.response.set(response);
        this.rows.set(
          parsed.contexts.map((context, index) => toRow(context, response.results[index], index)),
        );
        this.resultsJson.set(JSON.stringify(response, null, 2));
      },
      error: (err: unknown) => {
        if (sequence !== this.sequence) return;
        this.response.set(null);
        this.rows.set([]);
        this.resultsJson.set('');
        this.requestError.set(formatRequestFailure(toRequestFailure(err)));
      },
    });
  }

  downloadResults(): void {
    const result = this.response();
    if (!result) {
      return;
    }
    const blob = new Blob([JSON.stringify(result, null, 2)], {
      type: 'application/json',
    });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'bulk-pricing-simulation-results.json';
    anchor.click();
    URL.revokeObjectURL(url);
  }
}

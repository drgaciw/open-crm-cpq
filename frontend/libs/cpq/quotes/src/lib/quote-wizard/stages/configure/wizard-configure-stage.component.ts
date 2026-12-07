import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import type { ProductBundleDto } from '@frontend/cpq-product-bundles';
import type { ProductDto, QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import type { WizardState } from '../../wizard-state';
import {
  WizardConfigureAdapter,
  formatConfigureHttpError,
  isHttpConflictError,
} from './wizard-configure.adapter';

const READ_ONLY_STATUSES: ReadonlySet<QuoteDto['status']> = new Set([
  'ACCEPTED',
  'EXPIRED',
  'CANCELLED',
  'REJECTED',
]);

/**
 * DRG-707 ([UI-CPQ-01.3]) Configure & Bundle stage component for the guided CPQ quote wizard.
 *
 * Conforms strictly to the Wave 06 Uniform Stage Component I/O Contract (DEC-011):
 * - Inputs: `quote`, `wizardState`, `busy`
 * - Outputs: `quoteUpdated`, `reloadRequested`, `conflictDetected`, `stageError`
 *
 * Renders authoritative server quote lines (keyed by server `id`/`uuid`) and reuses
 * {@link ProductService}, {@link ProductBundleService}, and {@link QuoteService} line-item APIs
 * without client-side line IDs, browser storage, configuration-session clients, or duplicate rules.
 */
@Component({
  selector: 'cpq-wizard-configure-stage',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [WizardConfigureAdapter],
  imports: [
    CurrencyPipe,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatIconModule,
    MatProgressSpinnerModule,
  ],
  template: `
    <section
      class="configure-stage"
      aria-label="Configure products and bundles"
      data-testid="wizard-configure-stage"
    >
      <div class="stage-header">
        <div class="stage-heading">
          <h2>Configure Products &amp; Bundles</h2>
          <p class="stage-subtitle">
            Quote {{ quote().quoteNumber || ('#' + quote().id) }}
            @if (quote().version !== undefined && quote().version !== null) {
              <span class="meta-sep" aria-hidden="true">·</span>
              <span data-testid="configure-quote-version">v{{ quote().version }}</span>
            }
          </p>
        </div>
        <div class="stage-header-actions">
          @if (isReadOnlyQuote()) {
            <span class="locked-pill" data-testid="configure-readonly-badge">
              <mat-icon aria-hidden="true">lock</mat-icon>
              Read-only ({{ quote().status }})
            </span>
          }
          <button
            mat-stroked-button
            type="button"
            (click)="onReloadQuote()"
            [disabled]="busy() || adapter.mutating()"
            data-testid="configure-reload-btn"
          >
            <mat-icon>refresh</mat-icon>
            Reload quote
          </button>
        </div>
      </div>

      @if (hasConflict()) {
        <div
          class="stage-banner stage-banner--conflict"
          role="alert"
          aria-live="assertive"
          data-testid="configure-conflict-banner"
        >
          <mat-icon aria-hidden="true">sync_problem</mat-icon>
          <div class="banner-body">
            <strong>Quote version conflict detected</strong>
            <p>
              This quote was updated on the server while configuring lines. Reload the quote to preserve
              authoritative server line identities before making further edits.
            </p>
            <div class="banner-actions">
              <button
                mat-flat-button
                color="primary"
                type="button"
                (click)="onReloadQuote()"
                [disabled]="busy()"
                data-testid="configure-conflict-reload-btn"
              >
                <mat-icon>refresh</mat-icon>
                Reload quote
              </button>
              <a mat-stroked-button [routerLink]="['/quotes', quote().id]">Open Quote Workspace</a>
            </div>
          </div>
        </div>
      } @else if (activeError(); as errMsg) {
        <div
          class="stage-banner stage-banner--error"
          role="alert"
          aria-live="polite"
          data-testid="configure-error-banner"
        >
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <div class="banner-body">
            <strong>Configuration action failed</strong>
            <p data-testid="configure-error-message">{{ errMsg }}</p>
            <div class="banner-actions">
              <a mat-stroked-button [routerLink]="['/catalog']" data-testid="configure-link-catalog">
                Open Catalog
              </a>
              <a
                mat-stroked-button
                [routerLink]="['/product-bundles']"
                data-testid="configure-link-bundles"
              >
                Open Product Bundles
              </a>
              <a
                mat-stroked-button
                [routerLink]="['/quotes', quote().id]"
                data-testid="configure-link-quote"
              >
                Open Quote Workspace
              </a>
              <a mat-stroked-button [routerLink]="['/deals']" data-testid="configure-link-opportunities">
                Opportunities
              </a>
            </div>
          </div>
        </div>
      }

      <mat-card class="stage-card" data-testid="configure-lines-section">
        <mat-card-header>
          <mat-card-title>Quote Line Items ({{ serverLines().length }})</mat-card-title>
          <mat-card-subtitle>
            Server-authoritative lines attached to this quote. Adding, updating, or removing a line reloads the quote.
          </mat-card-subtitle>
        </mat-card-header>
        <mat-card-content>
          @if (serverLines().length === 0) {
            <div class="empty-panel" data-testid="configure-lines-empty">
              <mat-icon aria-hidden="true">inventory_2</mat-icon>
              <p>No line items configured yet. Add a catalog product or product bundle below to continue.</p>
            </div>
          } @else {
            <div class="lines-table-wrap">
              <table class="lines-table" aria-label="Configured quote lines" data-testid="configure-lines-table">
                <thead>
                  <tr>
                    <th scope="col">Line</th>
                    <th scope="col">Product</th>
                    <th scope="col">List Price</th>
                    <th scope="col">Quantity</th>
                    <th scope="col">Actions</th>
                  </tr>
                </thead>
                <tbody>
                  @for (line of serverLines(); track line.id) {
                    <tr [attr.data-testid]="'configure-line-row-' + line.id">
                      <td class="line-no-cell">
                        <span class="line-number">#{{ line.lineNumber ?? line.sortOrder }}</span>
                        <span class="line-meta" [attr.data-testid]="'configure-line-uuid-' + line.id">
                          {{ line.uuid }}
                        </span>
                      </td>
                      <td>
                        <div class="product-name">{{ line.productName || line.productExternalId }}</div>
                        <div class="product-sku">{{ line.productExternalId }}</div>
                        @if (line.configurationHash) {
                          <div
                            class="config-hash"
                            [attr.data-testid]="'configure-line-hash-' + line.id"
                          >
                            Config: {{ line.configurationHash }}
                          </div>
                        }
                      </td>
                      <td>
                        @if (line.listPrice !== undefined && line.listPrice !== null) {
                          {{ line.listPrice | currency : (quote().currency || 'USD') }}
                        } @else {
                          <span class="muted">—</span>
                        }
                      </td>
                      <td>
                        <div class="qty-editor">
                          <label class="sr-only" [attr.for]="'line-qty-' + line.id">
                            Quantity for {{ line.productName || line.productExternalId }}
                          </label>
                          <input
                            [id]="'line-qty-' + line.id"
                            type="number"
                            min="1"
                            step="1"
                            class="qty-input"
                            [value]="draftLineQuantity(line)"
                            [disabled]="isLocked()"
                            [attr.data-testid]="'configure-line-qty-' + line.id"
                            (input)="onLineQuantityInput(line.id, $event)"
                          />
                          <button
                            mat-stroked-button
                            type="button"
                            [disabled]="isLocked()"
                            [attr.data-testid]="'configure-line-update-' + line.id"
                            (click)="onUpdateQuantity(line)"
                          >
                            Update
                          </button>
                        </div>
                      </td>
                      <td>
                        <button
                          mat-stroked-button
                          color="warn"
                          type="button"
                          [disabled]="isLocked()"
                          [attr.data-testid]="'configure-line-remove-' + line.id"
                          (click)="onRemoveLine(line)"
                        >
                          <mat-icon>delete_outline</mat-icon>
                          Remove
                        </button>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </mat-card-content>
      </mat-card>

      <div class="picker-grid">
        <mat-card class="stage-card" data-testid="configure-catalog-section">
          <mat-card-header>
            <mat-card-title>Catalog Products</mat-card-title>
            <mat-card-subtitle>Add active catalog products directly to this quote.</mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            <div class="search-bar">
              <label class="sr-only" for="configure-catalog-search">Search catalog products</label>
              <input
                id="configure-catalog-search"
                type="search"
                class="search-input"
                placeholder="Search by SKU or product name…"
                [value]="catalogSearch()"
                [disabled]="adapter.catalogLoading()"
                data-testid="configure-catalog-search"
                (input)="onSearchInput($event)"
                (keydown.enter)="onSearchCatalog()"
              />
              <button
                mat-stroked-button
                type="button"
                (click)="onSearchCatalog()"
                [disabled]="adapter.catalogLoading()"
                data-testid="configure-catalog-search-btn"
              >
                Search
              </button>
              @if (catalogSearch().trim().length > 0) {
                <button
                  mat-button
                  type="button"
                  (click)="onResetCatalogSearch()"
                  [disabled]="adapter.catalogLoading()"
                  data-testid="configure-catalog-reset-btn"
                >
                  Clear
                </button>
              }
            </div>

            @if (adapter.catalogLoading()) {
              <div class="loading-row" role="status" data-testid="configure-catalog-loading">
                <mat-spinner diameter="22" aria-label="Loading catalog products"></mat-spinner>
                <span>Loading catalog products…</span>
              </div>
            } @else if (adapter.products().length === 0) {
              <div class="empty-panel" data-testid="configure-catalog-empty">
                <p>No active catalog products found.</p>
                <a mat-stroked-button [routerLink]="['/catalog']">Browse Catalog</a>
              </div>
            } @else {
              <ul class="picker-list" data-testid="configure-catalog-list">
                @for (product of adapter.products(); track product.id) {
                  <li class="picker-item" [attr.data-testid]="'configure-product-' + product.id">
                    <div class="picker-info">
                      <span class="product-name">{{ product.name }}</span>
                      <span class="product-sku">
                        {{ product.sku }}
                        @if (product.listPrice !== undefined && product.listPrice !== null) {
                          · {{ product.listPrice | currency : (product.currency || quote().currency || 'USD') }}
                        }
                      </span>
                    </div>
                    <div class="picker-controls">
                      <label class="sr-only" [attr.for]="'product-qty-' + product.id">
                        Quantity for {{ product.name }}
                      </label>
                      <input
                        [id]="'product-qty-' + product.id"
                        type="number"
                        min="1"
                        step="1"
                        class="qty-input qty-input--sm"
                        [value]="draftProductQuantity(product.id)"
                        [disabled]="isLocked()"
                        [attr.data-testid]="'configure-product-qty-' + product.id"
                        (input)="onProductQuantityInput(product.id, $event)"
                      />
                      <button
                        mat-flat-button
                        color="primary"
                        type="button"
                        [disabled]="isLocked()"
                        [attr.data-testid]="'configure-add-product-' + product.id"
                        (click)="onAddProduct(product)"
                      >
                        <mat-icon>add</mat-icon>
                        Add
                      </button>
                    </div>
                  </li>
                }
              </ul>
            }
          </mat-card-content>
        </mat-card>

        <mat-card class="stage-card" data-testid="configure-bundles-section">
          <mat-card-header>
            <mat-card-title>Product Bundles</mat-card-title>
            <mat-card-subtitle>Add predefined product bundles as quote line items.</mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            @if (adapter.bundlesLoading()) {
              <div class="loading-row" role="status" data-testid="configure-bundles-loading">
                <mat-spinner diameter="22" aria-label="Loading product bundles"></mat-spinner>
                <span>Loading product bundles…</span>
              </div>
            } @else if (adapter.bundles().length === 0) {
              <div class="empty-panel" data-testid="configure-bundles-empty">
                <p>No product bundles available.</p>
                <a mat-stroked-button [routerLink]="['/product-bundles']">Manage Product Bundles</a>
              </div>
            } @else {
              <ul class="picker-list" data-testid="configure-bundles-list">
                @for (bundle of adapter.bundles(); track bundle.id) {
                  <li class="picker-item" [attr.data-testid]="'configure-bundle-' + bundle.id">
                    <div class="picker-info">
                      <span class="product-name">{{ bundle.name }}</span>
                      <span class="product-sku">
                        {{ (bundle.items?.length ?? 0) > 0 ? (bundle.items?.length + ' items') : 'Standard bundle' }}
                        @if (bundle.description) {
                          · {{ bundle.description }}
                        }
                      </span>
                    </div>
                    <div class="picker-controls">
                      <button
                        mat-flat-button
                        color="primary"
                        type="button"
                        [disabled]="isLocked()"
                        [attr.data-testid]="'configure-add-bundle-' + bundle.id"
                        (click)="onAddBundle(bundle)"
                      >
                        <mat-icon>library_add</mat-icon>
                        Add bundle
                      </button>
                    </div>
                  </li>
                }
              </ul>
            }
          </mat-card-content>
        </mat-card>
      </div>

      <footer class="stage-links" aria-label="Related workspaces">
        <a mat-button [routerLink]="['/catalog']">Catalog</a>
        <a mat-button [routerLink]="['/product-bundles']">Product Bundles</a>
        <a mat-button [routerLink]="['/quotes', quote().id]">Quote Workspace</a>
        <a mat-button [routerLink]="['/deals']">Opportunities</a>
      </footer>
    </section>
  `,
  styles: `
    .configure-stage {
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }

    .stage-header {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .stage-heading h2 {
      margin: 0;
      font-size: 1.15rem;
      color: var(--crm-text-primary, #181818);
    }

    .stage-subtitle {
      margin: 0.2rem 0 0;
      font-size: 0.875rem;
      color: var(--crm-text-secondary, #5c5c5c);
    }

    .meta-sep {
      margin: 0 0.35rem;
    }

    .stage-header-actions {
      display: flex;
      align-items: center;
      gap: 0.5rem;
    }

    .locked-pill {
      display: inline-flex;
      align-items: center;
      gap: 0.25rem;
      padding: 0.25rem 0.65rem;
      border-radius: 999px;
      font-size: 0.8rem;
      font-weight: 600;
      background: var(--crm-surface-subtle, #f3f3f3);
      color: var(--crm-text-secondary, #444);
      border: 1px solid var(--crm-border-subtle, #d8dde6);
    }

    .stage-banner {
      display: flex;
      align-items: flex-start;
      gap: 0.75rem;
      padding: 0.9rem 1rem;
      border-radius: 0.5rem;
      border: 1px solid transparent;
    }

    .stage-banner--conflict {
      background: var(--crm-status-warning-bg, #fff8e6);
      border-color: var(--crm-status-warning-border, #f0c36d);
      color: var(--crm-status-warning-ink, #6b4e00);
    }

    .stage-banner--error {
      background: var(--crm-status-danger-bg, #fef2f2);
      border-color: var(--crm-status-danger-border, #f5b7b1);
      color: var(--crm-status-danger-ink, #991b1b);
    }

    .banner-body {
      display: flex;
      flex-direction: column;
      gap: 0.35rem;
      flex: 1;
    }

    .banner-body p {
      margin: 0;
      font-size: 0.9rem;
    }

    .banner-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin-top: 0.35rem;
    }

    .stage-card {
      border: 1px solid var(--crm-border-subtle, #e5e7eb);
    }

    .lines-table-wrap {
      overflow-x: auto;
    }

    .lines-table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.9rem;
    }

    .lines-table th,
    .lines-table td {
      text-align: left;
      padding: 0.65rem 0.5rem;
      border-bottom: 1px solid var(--crm-border-subtle, #e5e7eb);
      vertical-align: middle;
    }

    .lines-table th {
      font-weight: 600;
      color: var(--crm-text-secondary, #5c5c5c);
    }

    .line-no-cell {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
    }

    .line-number {
      font-weight: 600;
    }

    .line-meta,
    .product-sku,
    .config-hash,
    .muted {
      font-size: 0.78rem;
      color: var(--crm-text-secondary, #6b7280);
    }

    .product-name {
      font-weight: 500;
      color: var(--crm-text-primary, #181818);
    }

    .qty-editor,
    .picker-controls,
    .search-bar {
      display: flex;
      align-items: center;
      gap: 0.45rem;
    }

    .search-bar {
      margin-bottom: 0.75rem;
    }

    .search-input,
    .qty-input {
      padding: 0.4rem 0.55rem;
      border: 1px solid var(--crm-border-subtle, #cbd5e1);
      border-radius: 0.35rem;
      font-size: 0.9rem;
      background: var(--crm-surface-card, #fff);
      color: var(--crm-text-primary, #181818);
    }

    .search-input {
      flex: 1;
      min-width: 0;
    }

    .qty-input {
      width: 4.5rem;
    }

    .qty-input--sm {
      width: 3.75rem;
    }

    .picker-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
      gap: 1rem;
    }

    .picker-list {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: 0.55rem;
    }

    .picker-item {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      padding: 0.6rem 0.7rem;
      border-radius: 0.4rem;
      border: 1px solid var(--crm-border-subtle, #e5e7eb);
      background: var(--crm-surface-subtle, #fafafa);
    }

    .picker-info {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
      min-width: 0;
    }

    .empty-panel {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 0.5rem;
      padding: 0.75rem 0;
      color: var(--crm-text-secondary, #5c5c5c);
    }

    .loading-row {
      display: flex;
      align-items: center;
      gap: 0.6rem;
      padding: 0.5rem 0;
      color: var(--crm-text-secondary, #5c5c5c);
    }

    .stage-links {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      padding-top: 0.25rem;
      border-top: 1px solid var(--crm-border-subtle, #e5e7eb);
    }

    .sr-only {
      position: absolute;
      width: 1px;
      height: 1px;
      padding: 0;
      margin: -1px;
      overflow: hidden;
      clip: rect(0, 0, 0, 0);
      white-space: nowrap;
      border: 0;
    }
  `,
})
export class WizardConfigureStageComponent implements OnInit {
  readonly adapter = inject(WizardConfigureAdapter);
  private readonly destroyRef = inject(DestroyRef);

  // Uniform Stage Component I/O Contract (DEC-011)
  readonly quote = input.required<QuoteDto>();
  readonly wizardState = input.required<WizardState>();
  readonly busy = input<boolean>(false);

  readonly quoteUpdated = output<QuoteDto>();
  readonly reloadRequested = output<void>();
  readonly conflictDetected = output<unknown>();
  readonly stageError = output<string>();

  readonly catalogSearch = signal('');
  private readonly productQuantities = signal<Readonly<Record<number, number>>>({});
  private readonly lineQuantities = signal<Readonly<Record<number, number>>>({});

  readonly serverLines = computed<QuoteLineItemDto[]>(() => this.quote().lineItems ?? []);

  readonly isReadOnlyQuote = computed<boolean>(
    () =>
      this.wizardState().stage === 'TERMINAL' ||
      this.wizardState().refusal === 'QUOTE_CLOSED' ||
      READ_ONLY_STATUSES.has(this.quote().status),
  );

  readonly isLocked = computed<boolean>(
    () => this.busy() || this.adapter.mutating() || this.isReadOnlyQuote(),
  );

  readonly hasConflict = computed<boolean>(
    () => this.adapter.conflictError() !== null || this.wizardState().refusal === 'VERSION_CHANGED',
  );

  readonly activeError = computed<string | null>(
    () =>
      this.adapter.mutationError() ??
      this.adapter.catalogError() ??
      this.adapter.bundlesError(),
  );

  ngOnInit(): void {
    this.adapter.loadCatalog();
    this.adapter.loadBundles();
  }

  draftProductQuantity(productId: number): number {
    return this.productQuantities()[productId] ?? 1;
  }

  draftLineQuantity(line: QuoteLineItemDto): number {
    return this.lineQuantities()[line.id] ?? line.quantity;
  }

  onSearchInput(event: Event): void {
    const target = event.target as HTMLInputElement | null;
    this.catalogSearch.set(target?.value ?? '');
  }

  onSearchCatalog(): void {
    this.adapter.loadCatalog(this.catalogSearch());
  }

  onResetCatalogSearch(): void {
    this.catalogSearch.set('');
    this.adapter.loadCatalog();
  }

  onProductQuantityInput(productId: number, event: Event): void {
    const parsed = parsePositiveQuantity((event.target as HTMLInputElement | null)?.value);
    this.productQuantities.update((current) => ({ ...current, [productId]: parsed }));
  }

  onLineQuantityInput(lineId: number, event: Event): void {
    const parsed = parsePositiveQuantity((event.target as HTMLInputElement | null)?.value);
    this.lineQuantities.update((current) => ({ ...current, [lineId]: parsed }));
  }

  onAddProduct(product: ProductDto): void {
    if (this.isLocked()) {
      return;
    }
    const qty = this.draftProductQuantity(product.id);
    this.adapter
      .addProductLine(this.quote().id, product, qty)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => this.reloadRequested.emit(),
        error: (err: unknown) => this.handleMutationError(err),
      });
  }

  onAddBundle(bundle: ProductBundleDto): void {
    if (this.isLocked()) {
      return;
    }
    this.adapter
      .addBundleLines(this.quote().id, bundle, 1)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => this.reloadRequested.emit(),
        error: (err: unknown) => this.handleMutationError(err),
      });
  }

  onUpdateQuantity(line: QuoteLineItemDto): void {
    if (this.isLocked()) {
      return;
    }
    const qty = this.draftLineQuantity(line);
    this.adapter
      .updateLineQuantity(this.quote().id, line, qty)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.lineQuantities.update((current) => {
            const next = { ...current };
            delete next[line.id];
            return next;
          });
          this.reloadRequested.emit();
        },
        error: (err: unknown) => this.handleMutationError(err),
      });
  }

  onRemoveLine(line: QuoteLineItemDto): void {
    if (this.isLocked()) {
      return;
    }
    this.adapter
      .removeLine(this.quote().id, line.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => this.reloadRequested.emit(),
        error: (err: unknown) => this.handleMutationError(err),
      });
  }

  onReloadQuote(): void {
    this.adapter.clearErrors();
    this.reloadRequested.emit();
  }

  private handleMutationError(err: unknown): void {
    if (isHttpConflictError(err)) {
      this.conflictDetected.emit(err);
    } else {
      this.stageError.emit(formatConfigureHttpError(err));
    }
  }
}

function parsePositiveQuantity(raw: string | undefined): number {
  const num = Number(raw);
  if (!Number.isFinite(num) || num < 1) {
    return 1;
  }
  return Math.floor(num);
}

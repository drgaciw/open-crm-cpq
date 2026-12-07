import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatIconModule } from '@angular/material/icon';
import { PageEvent } from '@angular/material/paginator';
import {
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  SearchInputComponent,
  SortChangeEvent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  QuoteDealType,
  QuoteDto,
  QuoteStatus,
  QUOTE_DEAL_TYPE_LABELS,
  QUOTE_STATUS_LABELS,
} from '@frontend/shared-models';
import { QuoteService } from '../quote.service';

/** The list's default order (`createdAt,desc`), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Created Date';

interface QuoteTableRow {
  id: number;
  quoteNumber: string;
  name: string;
  customerExternalId: string;
  status: string;
  dealType: string;
  totalAmount: number;
}

@Component({
  selector: 'cpq-quotes-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatFormFieldModule,
    MatSelectModule,
    MatIconModule,
    ListViewComponent,
    PageHeaderComponent,
    SearchInputComponent,
    DataTableComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="quote" icon="request_quote" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Quotes"
        subtitle="Browse quotes from quote-service via gateway"
      >
        <div actions class="quotes-list-actions">
          <button
            mat-stroked-button
            type="button"
            (click)="onOpenWizard()"
            data-testid="open-quote-wizard"
            title="Start the guided quote wizard"
          >
            <mat-icon>auto_fix_high</mat-icon>
            Guided Quote Wizard
          </button>
          <button
            mat-flat-button
            color="primary"
            type="button"
            (click)="onNewQuote()"
            title="Create a new quote"
          >
            <mat-icon>add</mat-icon>
            New Quote
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <app-search-input
          class="list-search"
          placeholder="Search by name, number, or customer..."
          (searchChange)="onSearch($event)"
        />
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Status</mat-label>
          <mat-select
            [value]="statusFilter()"
            (selectionChange)="onStatusChange($event.value)"
            aria-label="Filter by status"
          >
            <mat-option value="">All statuses</mat-option>
            @for (s of statusOptions; track s.value) {
              <mat-option [value]="s.value">{{ s.label }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Deal type</mat-label>
          <mat-select
            [value]="dealTypeFilter()"
            (selectionChange)="onDealTypeChange($event.value)"
            aria-label="Filter by deal type"
          >
            <mat-option value="">All deal types</mat-option>
            @for (t of dealTypes; track t) {
              <mat-option [value]="t">{{ dealTypeLabels[t] ?? t }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
      </div>

      @if (error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ error() }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
        </div>
      }

      @if (!error() && !listErrorDismissed() && isEmpty()) {
        <app-empty-state
          icon="request_quote"
          [title]="hasActiveFilters() ? 'No matching quotes' : 'No quotes yet'"
          [message]="
            hasActiveFilters()
              ? 'Try another search, status, or deal type filter.'
              : 'Quotes will appear here once loaded.'
          "
          [actionLabel]="hasActiveFilters() ? '' : 'New Quote'"
          (action)="onNewQuote()"
        />
      } @else if ((!error() && loading()) || tableRows().length > 0) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="loading()"
          [pagination]="pagination()"
          (pageChange)="onPageChange($event)"
          (sortChange)="onSortChange($event)"
          (rowClick)="onRowClick($event)"
        />
      }
    </app-list-view>
  `,
  styles: [
    `
      .quotes-list-actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
      }

      .list-filters {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        justify-content: flex-end;
        width: 100%;
      }

      .list-search {
        flex: 0 1 280px;
        min-width: 200px;
      }

      .filter-field {
        width: 180px;
      }

      .error-banner {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
      }

      @media (max-width: 768px) {
        .list-filters {
          flex-direction: column;
          align-items: stretch;
        }

        .list-search,
        .filter-field {
          width: 100%;
          flex-basis: auto;
        }
      }
    `,
  ],
})
export class QuotesListComponent implements OnInit {
  readonly quoteService = inject(QuoteService);
  private readonly router = inject(Router);

  readonly statuses: QuoteStatus[] = [
    'DRAFT',
    'IN_REVIEW',
    'PENDING_APPROVAL',
    'APPROVED',
    'SENT',
    'ACCEPTED',
    'EXPIRED',
    'CANCELLED',
    'REJECTED',
  ];
  /** H-CPQ-Q-002: filter by the enum, show the same words as the status badge. */
  readonly statusOptions = this.statuses.map((value) => ({ value, label: QUOTE_STATUS_LABELS[value] }));
  readonly dealTypeLabels: Record<string, string> = QUOTE_DEAL_TYPE_LABELS;
  readonly dealTypes: QuoteDealType[] = [
    'NEW',
    'AMENDMENT',
    'RENEWAL',
    'EXPANSION',
  ];

  readonly columns: TableColumn[] = [
    { key: 'quoteNumber', header: 'Quote #', sortable: true },
    { key: 'name', header: 'Name', sortable: true },
    { key: 'customerExternalId', header: 'Customer', sortable: true },
    { key: 'status', header: 'Status', type: 'badge', badgeType: 'quote', sortable: true },
    { key: 'dealType', header: 'Deal type', sortable: true },
    { key: 'totalAmount', header: 'Total', type: 'currency', sortable: true },
  ];

  readonly searchTerm = signal('');
  readonly statusFilter = signal('');
  readonly dealTypeFilter = signal('');
  protected readonly listErrorDismissed = signal(false);
  /** Spring sort from a column header (`name,desc`); null keeps newest first. */
  readonly sort = signal<string | null>(null);

  readonly loading = computed(() => this.quoteService.loading());
  readonly error = computed(() => this.quoteService.error());
  readonly pagination = computed(() => this.quoteService.pagination());

  /** Client-side text filter on the current API page (status/dealType are server-side). */
  readonly filteredQuotes = computed(() => {
    const q = this.searchTerm().trim().toLowerCase();
    const quotes = this.quoteService.quotes();
    if (!q) {
      return quotes;
    }
    return quotes.filter((quote) => this.matchesSearch(quote, q));
  });

  readonly tableRows = computed<QuoteTableRow[]>(() =>
    this.filteredQuotes().map((quote) => ({
      id: quote.id,
      quoteNumber: quote.quoteNumber ?? `Q-${quote.id}`,
      name: quote.name,
      customerExternalId: quote.customerExternalId,
      status: quote.status,
      dealType: quote.dealType
        ? (QUOTE_DEAL_TYPE_LABELS[quote.dealType] ?? quote.dealType)
        : '—',
      totalAmount: quote.totalAmount ?? 0,
    })),
  );

  readonly isEmpty = computed(
    () => this.tableRows().length === 0 && !this.loading(),
  );

  /**
   * List-view meta line ("12 items • Sorted by Total"). The text search only narrows the
   * current page, so while it is active the count is the rows shown, not the server total.
   */
  readonly listMeta = computed(() => {
    const rows = this.tableRows().length;
    const count = this.searchTerm().trim()
      ? rows
      : Math.max(this.pagination().totalElements ?? 0, rows);
    const field = this.sort()?.split(',')[0];
    const label = field
      ? (this.columns.find((c) => c.key === field)?.header ?? DEFAULT_SORT_LABEL)
      : DEFAULT_SORT_LABEL;
    return listViewMeta(count, label);
  });

  ngOnInit(): void {
    this.reload(0, this.pagination().size || 10);
  }

  hasActiveFilters(): boolean {
    return (
      this.searchTerm().trim().length > 0 ||
      this.statusFilter().length > 0 ||
      this.dealTypeFilter().length > 0
    );
  }

  onSearch(term: string): void {
    this.searchTerm.set(term);
  }

  onStatusChange(value: string): void {
    this.statusFilter.set(value ?? '');
    this.reload(0, this.pagination().size || 10);
  }

  onDealTypeChange(value: string): void {
    this.dealTypeFilter.set(value ?? '');
    this.reload(0, this.pagination().size || 10);
  }

  /** H-CPQ-Q-003: the header only sets aria-sort; the API does the ordering, from page 0. */
  onSortChange(event: SortChangeEvent): void {
    this.sort.set(event.direction ? `${event.active},${event.direction}` : null);
    this.reload(0, this.pagination().size || 10);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  onRowClick(row: QuoteTableRow): void {
    void this.router.navigate(['/quotes', row.id]);
  }

  onNewQuote(): void {
    void this.router.navigate(['/quotes', 'new']);
  }

  onOpenWizard(): void {
    void this.router.navigate(['/quotes', 'wizard'], { queryParams: { source: 'quote' } });
  }

  clearError(): void {
    this.listErrorDismissed.set(true);
    this.quoteService.error.set(null);
  }

  private reload(page: number, size: number): void {
    this.listErrorDismissed.set(false);
    const status = this.statusFilter();
    const dealType = this.dealTypeFilter();
    this.quoteService.list(page, size, this.sort() ?? 'createdAt,desc', {
      status: status ? (status as QuoteStatus) : undefined,
      dealType: dealType ? (dealType as QuoteDealType) : undefined,
    });
  }

  private matchesSearch(quote: QuoteDto, q: string): boolean {
    return (
      quote.name.toLowerCase().includes(q) ||
      (quote.quoteNumber?.toLowerCase().includes(q) ?? false) ||
      quote.customerExternalId.toLowerCase().includes(q) ||
      (quote.description?.toLowerCase().includes(q) ?? false)
    );
  }
}

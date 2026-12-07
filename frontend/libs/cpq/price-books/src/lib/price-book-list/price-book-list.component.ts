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
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { PageEvent } from '@angular/material/paginator';
import {
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
  SortChangeEvent,
} from '@frontend/shared-ui';
import { PriceBookDto } from '@frontend/shared-models';
import { PriceBookService } from '@frontend/cpq-pricing-data-access';
import { PriceBookCreateDialogComponent } from '../price-book-create-dialog/price-book-create-dialog.component';

/** The list's default order (`name,asc`, also for a region filter), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Name';

interface PriceBookTableRow {
  id: number;
  name: string;
  region: string;
  currency: string;
  isDefault: string;
  effectiveDate: string;
  expirationDate: string;
}

@Component({
  selector: 'cpq-price-book-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="price-book" icon="menu_book" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Price Books"
        subtitle="Browse price books from the pricebook-service API"
      >
        <div actions>
          <button mat-flat-button color="primary" type="button" (click)="openCreateDialog()">
            <mat-icon>add</mat-icon>
            New Price Book
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Region</mat-label>
          <input
            matInput
            [value]="regionFilter()"
            (input)="onRegionInput($event)"
            (keyup.enter)="applyRegionFilter()"
            placeholder="e.g. NA, EMEA"
            aria-label="Filter by region"
          />
        </mat-form-field>
        <button
          mat-stroked-button
          type="button"
          (click)="applyRegionFilter()"
          aria-label="Apply region filter"
        >
          Filter
        </button>
        @if (regionFilter()) {
          <button mat-button type="button" (click)="clearRegionFilter()">
            Clear
          </button>
        }
      </div>

      @if (error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ error() }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
        </div>
      }

      @if (isEmpty()) {
        <app-empty-state
          icon="menu_book"
          [title]="
            hasActiveFilters() ? 'No matching price books' : 'No price books yet'
          "
          [message]="
            hasActiveFilters()
              ? 'Try another region filter.'
              : 'Create a price book to get started.'
          "
          [actionLabel]="hasActiveFilters() ? '' : 'New Price Book'"
          (action)="openCreateDialog()"
        />
      } @else if (loading() || tableRows().length > 0) {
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
      .list-filters {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        justify-content: flex-end;
        width: 100%;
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

        .filter-field {
          width: 100%;
          flex-basis: auto;
        }
      }
    `,
  ],
})
export class PriceBookListComponent implements OnInit {
  readonly service = inject(PriceBookService);
  /** Spring sort chosen from a column header (`name,desc`); null keeps name order (H-CPQ-PR-006). */
  readonly sort = signal<string | null>(null);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  readonly columns: TableColumn[] = [
    { key: 'name', header: 'Name', sortable: true },
    { key: 'region', header: 'Region', sortable: true },
    { key: 'currency', header: 'Currency', sortable: true },
    { key: 'isDefault', header: 'Default', type: 'badge', sortable: true },
    { key: 'effectiveDate', header: 'Effective', sortable: true },
    { key: 'expirationDate', header: 'Expires', sortable: true },
  ];

  readonly regionFilter = signal('');
  readonly appliedRegion = signal('');
  private readonly dismissedReadError = signal(false);

  readonly loading = computed(() => this.service.loading());
  readonly error = computed(() => this.service.error());
  readonly pagination = computed(() => this.service.pagination());

  readonly tableRows = computed<PriceBookTableRow[]>(() =>
    this.service.priceBooks().map((b) => this.toRow(b)),
  );

  readonly isEmpty = computed(
    () => !this.loading() && !this.error() && !this.dismissedReadError() &&
      this.tableRows().length === 0,
  );

  /** List-view meta line, e.g. "3 items • Sorted by Region". */
  readonly listMeta = computed(() => {
    const field = this.sort()?.split(',')[0];
    const label = field
      ? (this.columns.find((c) => c.key === field)?.header ?? DEFAULT_SORT_LABEL)
      : DEFAULT_SORT_LABEL;
    return listViewMeta(
      Math.max(this.pagination().totalElements ?? 0, this.tableRows().length),
      label,
    );
  });

  ngOnInit(): void {
    this.reload();
  }

  hasActiveFilters(): boolean {
    return this.appliedRegion().trim().length > 0;
  }

  onRegionInput(event: Event): void {
    const value = (event.target as HTMLInputElement).value ?? '';
    this.regionFilter.set(value);
  }

  applyRegionFilter(): void {
    this.appliedRegion.set(this.regionFilter().trim());
    this.reload(0);
  }

  clearRegionFilter(): void {
    this.regionFilter.set('');
    this.appliedRegion.set('');
    this.reload(0);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  onRowClick(row: PriceBookTableRow): void {
    void this.router.navigate(['/price-books', row.id]);
  }

  openCreateDialog(): void {
    const ref = this.dialog.open(PriceBookCreateDialogComponent, {
      width: '520px',
      disableClose: true,
    });
    ref.afterClosed().subscribe((created: PriceBookDto | undefined) => {
      if (!created?.id) {
        return;
      }
      void this.router.navigate(['/price-books', created.id]);
    });
  }

  clearError(): void {
    if (this.error()) {
      this.dismissedReadError.set(true);
    }
    this.service.error.set(null);
  }

  /** H-CPQ-PR-006: the header only set aria-sort; the API does the ordering, from page 0. */
  onSortChange(event: SortChangeEvent): void {
    this.sort.set(event.direction ? `${event.active},${event.direction}` : null);
    this.reload(0);
  }

  private reload(page = 0, size = this.service.pagination().size || 20): void {
    this.dismissedReadError.set(false);
    const region = this.appliedRegion().trim();
    const sort = this.sort();
    if (sort) {
      this.service.list(page, size, sort, region || undefined);
      return;
    }
    if (region) {
      this.service.listByRegion(region, page, size);
      return;
    }
    this.service.list(page, size, 'name,asc');
  }

  private toRow(b: PriceBookDto): PriceBookTableRow {
    return {
      id: b.id,
      name: b.name,
      region: b.region ?? '—',
      currency: b.currency ?? '—',
      isDefault: b.isDefault ? 'YES' : 'NO',
      effectiveDate: b.effectiveDate ?? '—',
      expirationDate: b.expirationDate ?? '—',
    };
  }
}

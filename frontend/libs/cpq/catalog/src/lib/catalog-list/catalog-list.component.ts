import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { NotificationService } from '@frontend/shared-data-access';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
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
  CATALOG_PRODUCT_TYPE_LABELS,
  CatalogProductType,
  PRODUCT_CATEGORY_LABELS,
  ProductCategory,
  ProductDto,
  ProductStatus,
  PRODUCT_STATUS_LABELS,
} from '@frontend/shared-models';
import { ProductService } from '../product.service';
import { ProductCreateDialogComponent } from '../product-create-dialog/product-create-dialog.component';

/** The list's default order (`name,asc`), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Name';

interface CatalogTableRow {
  id: number;
  sku: string;
  name: string;
  productType: string;
  category: string;
  status: string;
  listPrice: number;
}

@Component({
  selector: 'cpq-catalog-list',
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
    RouterLink,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="product" icon="inventory_2" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Product Catalog"
        subtitle="Browse sellable products from the product catalog API"
      >
        <div actions>
          <button mat-stroked-button type="button" routerLink="/catalog/versions">
            <mat-icon>history</mat-icon>
            Versions
          </button>
          <button
            mat-flat-button
            color="primary"
            type="button"
            (click)="openCreateDialog()"
          >
            <mat-icon>add</mat-icon>
            New Product
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <app-search-input
          class="list-search"
          placeholder="Search by name or SKU..."
          (searchChange)="onSearch($event)"
        />
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Category</mat-label>
          <mat-select
            [value]="categoryFilter()"
            (selectionChange)="onCategoryChange($event.value)"
            aria-label="Filter by category"
          >
            <mat-option value="">All categories</mat-option>
            @for (c of categories; track c) {
              <mat-option [value]="c">{{ categoryLabels[c] ?? c }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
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
          <mat-label>Product Type</mat-label>
          <mat-select
            [value]="productTypeFilter()"
            (selectionChange)="onProductTypeChange($event.value)"
            aria-label="Filter by product type"
          >
            <mat-option value="">All types</mat-option>
            @for (group of productTypeGroups; track group.label) {
              <mat-optgroup [label]="group.label">
                @for (t of group.types; track t) {
                  <mat-option [value]="t">{{ typeLabels[t] ?? t }}</mat-option>
                }
              </mat-optgroup>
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

      @if (!listErrorDismissed() && !loading() && !error() && isEmpty()) {
        <app-empty-state
          icon="inventory_2"
          [title]="hasActiveFilters() ? 'No matching products' : 'No products yet'"
          [message]="
            hasActiveFilters()
              ? 'Try another search, category, or status filter.'
              : 'Catalog is empty. Create a product to get started.'
          "
          [actionLabel]="hasActiveFilters() ? '' : 'New Product'"
          (action)="openCreateDialog()"
        />
      } @else if (!isEmpty() && (!error() || tableRows().length > 0)) {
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
export class CatalogListComponent implements OnInit {
  readonly service = inject(ProductService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly notification = inject(NotificationService);

  readonly categories: ProductCategory[] = [
    'SUBSCRIPTION',
    'LICENSE',
    'SUPPORT',
    'SERVICES',
    'ADD_ON',
  ];
  readonly statuses: ProductStatus[] = [
    'DRAFT',
    'ACTIVE',
    'DEPRECATED',
    'RETIRED',
  ];

  /** Status filter options: friendly labels, enum values (H-CPQ-P-006). */
  readonly statusOptions = this.statuses.map((value) => ({ value, label: PRODUCT_STATUS_LABELS[value] }));

  readonly columns: TableColumn[] = [
    { key: 'sku', header: 'SKU', sortable: true },
    { key: 'name', header: 'Name', sortable: true },
    { key: 'productType', header: 'Type', sortable: true },
    { key: 'category', header: 'Category', sortable: true },
    { key: 'status', header: 'Status', type: 'badge', badgeType: 'product', sortable: true },
    { key: 'listPrice', header: 'List Price', type: 'currency', sortable: true },
  ];

  readonly searchTerm = signal('');
  readonly categoryFilter = signal('');
  readonly statusFilter = signal('');
  readonly productTypeFilter = signal('');
  /** Spring sort chosen from a column header (`sku,desc`); null keeps the default order. */
  readonly sort = signal<string | null>(null);

  readonly productTypeGroups = [
    { label: 'SaaS', types: ['SAAS_SEAT_NAMED', 'SAAS_SEAT_CONCURRENT', 'SAAS_USAGE_METERED', 'SAAS_FLAT_RATE'] },
    { label: 'On-Premises', types: ['ONPREM_PERPETUAL', 'ONPREM_CORE', 'ONPREM_SUBSCRIPTION'] },
    { label: 'Hybrid', types: ['HYBRID_PORTABLE'] },
    { label: 'Support', types: ['SUPPORT_BASIC', 'SUPPORT_PREMIUM', 'SUPPORT_ENTERPRISE'] },
    { label: 'Services', types: ['PROFESSIONAL_SERVICES', 'TRAINING'] },
    { label: 'Add-ons', types: ['ADD_ON_API', 'ADD_ON_STORAGE', 'ADD_ON_ANALYTICS', 'ADD_ON_SECURITY', 'ADD_ON_INTEGRATION'] },
    { label: 'Other', types: ['HARDWARE', 'CUSTOM'] },
  ];

  readonly typeLabels: Record<string, string> = CATALOG_PRODUCT_TYPE_LABELS;
  readonly categoryLabels: Record<string, string> = PRODUCT_CATEGORY_LABELS;

  private searchTimeout: ReturnType<typeof setTimeout> | null = null;

  protected readonly listErrorDismissed = signal(false);

  readonly loading = computed(() => this.service.loading());
  readonly error = computed(() => this.service.error());
  readonly pagination = computed(() => this.service.pagination());

  /**
   * When a text search is active, category/status are refined client-side on the
   * current search page (search API has no category/status params).
   */
  readonly tableRows = computed<CatalogTableRow[]>(() => {
    // DRG-754: search results arrive already filtered by category and status (server side).
    return this.service.products().map((p) => this.toRow(p));
  });

  readonly isEmpty = computed(
    () => this.tableRows().length === 0 && !this.loading(),
  );

  /**
   * List-view meta line, e.g. "24 items • Sorted by SKU" (search and filters are server side).
   * An unsorted text search keeps the search API's own order, so the line names no sort then.
   */
  readonly listMeta = computed(() => {
    const count = Math.max(this.pagination().totalElements ?? 0, this.tableRows().length);
    const field = this.sort()?.split(',')[0];
    if (!field) {
      return this.searchTerm().trim()
        ? listViewMeta(count)
        : listViewMeta(count, DEFAULT_SORT_LABEL);
    }
    return listViewMeta(
      count,
      this.columns.find((c) => c.key === field)?.header ?? DEFAULT_SORT_LABEL,
    );
  });

  ngOnInit(): void {
    this.reload();
  }

  hasActiveFilters(): boolean {
    return (
      this.searchTerm().trim().length > 0 ||
      this.categoryFilter().length > 0 ||
      this.statusFilter().length > 0 ||
      this.productTypeFilter().length > 0
    );
  }

  onSearch(term: string): void {
    this.searchTerm.set(term);
    if (this.searchTimeout) {
      clearTimeout(this.searchTimeout);
    }
    this.searchTimeout = setTimeout(() => this.reload(0), 300);
  }

  onCategoryChange(value: string): void {
    this.categoryFilter.set(value ?? '');
    this.reload(0);
  }

  onStatusChange(value: string): void {
    this.statusFilter.set(value ?? '');
    this.reload(0);
  }

  onProductTypeChange(value: string): void {
    this.productTypeFilter.set(value ?? '');
    this.reload(0);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  /** H-CPQ-P-002: the header only sets aria-sort; the API does the ordering, from page 0. */
  onSortChange(event: SortChangeEvent): void {
    this.sort.set(event.direction ? `${event.active},${event.direction}` : null);
    this.reload(0);
  }

  onRowClick(row: CatalogTableRow): void {
    void this.router.navigate(['/catalog', row.id]);
  }

  openCreateDialog(): void {
    const ref = this.dialog.open(ProductCreateDialogComponent, {
      width: '520px',
      disableClose: true,
    });
    ref.afterClosed().subscribe((created: ProductDto | undefined) => {
      if (!created?.id) {
        return;
      }
      this.notification.success('Product created');
      void this.router.navigate(['/catalog', created.id]);
    });
  }

  clearError(): void {
    // A dismissed failure does not establish an empty result.
    this.listErrorDismissed.set(true);
    this.service.error.set(null);
  }

  private reload(page = 0, size = this.service.pagination().size || 10): void {
    this.listErrorDismissed.set(false);
    const q = this.searchTerm().trim();
    const sort = this.sort();
    const category = this.categoryFilter();
    const status = this.statusFilter();
    const productType = this.productTypeFilter();
    if (q) {
      if (category || status || productType) {
        this.service.search(q, page, size, sort ?? undefined, {
          productType: (productType || undefined) as CatalogProductType | undefined,
          category: (category || undefined) as ProductCategory | undefined,
          status: (status || undefined) as ProductStatus | undefined,
        });
      } else if (sort) {
        this.service.search(q, page, size, sort);
      } else {
        this.service.search(q, page, size);
      }
      return;
    }

    this.service.list(page, size, sort ?? 'name,asc', {
      productType: (productType || undefined) as CatalogProductType | undefined,
      category: (category || undefined) as ProductCategory | undefined,
      status: (status || undefined) as ProductStatus | undefined,
    });
  }

  private toRow(p: ProductDto): CatalogTableRow {
    return {
      id: p.id,
      sku: p.sku,
      name: p.name,
      productType: CATALOG_PRODUCT_TYPE_LABELS[p.productType] ?? p.productType,
      category: PRODUCT_CATEGORY_LABELS[p.category] ?? p.category,
      status: p.status,
      listPrice: p.listPrice ?? 0,
    };
  }
}

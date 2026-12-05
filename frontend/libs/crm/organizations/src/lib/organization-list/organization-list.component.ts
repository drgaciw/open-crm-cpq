import {
  Component,
  inject,
  OnInit,
  AfterViewInit,
  ChangeDetectionStrategy,
  DestroyRef,
  signal,
  computed,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, ParamMap, Router } from '@angular/router';
import { PageEvent } from '@angular/material/paginator';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatInputModule } from '@angular/material/input';
import { OrganizationService } from '../organization.service';
import { ACCOUNT_INDUSTRIES } from '../account-industries';
import { OrganizationDto } from '@frontend/shared-models';
import {
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  SearchInputComponent,
  SortChangeEvent,
  TableColumn,
  TableRowAction,
  RowActionEvent,
} from '@frontend/shared-ui';

export interface OrganizationTableRow {
  id: number;
  name: string;
  industry: string;
  territory: string;
  owner: string;
  ownerId: string;
  city: string;
  phone: string;
}

/** The list's default order (`name,asc`), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Name';
const DEFAULT_PAGE_SIZE = 20;
const PAGE_SIZE_OPTIONS = [10, 20, 50];

/**
 * List state carried in the URL query string (DRG-515 AC3), so refresh, back and a shared
 * link reopen the same list. Text values are trimmed; `sort` uses the column key
 * (`owner,desc`), not the API field, and is '' for the default order.
 */
interface AccountListUrlState {
  q: string;
  industry: string;
  territory: string;
  owner: string;
  sort: string;
  page: number;
  size: number;
}

@Component({
  selector: 'app-organization-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatIconModule,
    MatFormFieldModule,
    MatSelectModule,
    MatInputModule,
    ListViewComponent,
    PageHeaderComponent,
    SearchInputComponent,
    EmptyStateComponent,
    DataTableComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="account" icon="business" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Accounts"
        subtitle="Manage customer accounts"
      >
        <div actions>
          <button mat-flat-button color="primary" type="button" (click)="onCreate()">
            <mat-icon>add</mat-icon>
            New Account
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="account-filters" role="search" aria-label="Account filters">
        <app-search-input
          class="list-search"
          placeholder="Search accounts..."
          (searchChange)="onSearch($event)"
        />

        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Industry</mat-label>
          <mat-select
            data-testid="account-industry-filter"
            [value]="industryFilter()"
            (selectionChange)="onIndustryFilter($event.value)"
          >
            <mat-option value="">All industries</mat-option>
            @for (ind of industries; track ind) {
              <mat-option [value]="ind">{{ ind }}</mat-option>
            }
          </mat-select>
        </mat-form-field>

        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Territory</mat-label>
          <input
            matInput
            data-testid="account-territory-filter"
            [value]="territoryFilter()"
            (input)="onTerritoryFilter($any($event.target).value)"
            placeholder="Territory"
          />
        </mat-form-field>

        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Owner</mat-label>
          <input
            matInput
            data-testid="account-owner-filter"
            [value]="ownerFilter()"
            (input)="onOwnerFilter($any($event.target).value)"
            placeholder="Owner"
          />
        </mat-form-field>
      </div>

      @if (orgService.error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ orgService.error() }}</span>
          <button mat-button type="button" (click)="onRetry()">Retry</button>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
        </div>
      }

      @if (!listErrorDismissed() && !orgService.loading() && !orgService.error() && orgService.isEmpty()) {
        <app-empty-state
          icon="business"
          [title]="hasActiveCriteria() ? 'No matching accounts' : 'No accounts yet'"
          [message]="hasActiveCriteria() ? 'Try changing your search or filters.' : 'Create your first account to get started.'"
          [actionLabel]="hasActiveCriteria() ? '' : 'Create Account'"
          (action)="onCreate()"
        />
      } @else if (!orgService.isEmpty()) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="orgService.loading()"
          [pagination]="orgService.pagination()"
          [rowActions]="rowActions"
          [rowActionsAriaLabel]="rowActionsLabel"
          [pageSizeOptions]="pageSizeOptions"
          (pageChange)="onPageChange($event)"
          (sortChange)="onSort($event)"
          (rowClick)="onRowClick($event)"
          (rowAction)="onRowAction($event)"
        />
      }
    </app-list-view>
  `,
  styles: [`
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
    .account-filters {
      display: flex;
      flex-wrap: wrap;
      gap: var(--crm-space-sm, 8px);
      align-items: center;
      justify-content: flex-end;
      width: 100%;
    }
    .list-search { flex: 0 1 260px; min-width: 200px; }
    .account-filters mat-form-field {
      min-width: 140px;
      flex: 0 1 180px;
    }

    @media (max-width: 768px) {
      .account-filters { flex-direction: column; align-items: stretch; }
      .list-search, .account-filters mat-form-field { flex-basis: auto; width: 100%; }
    }
  `],
})
export class OrganizationListComponent implements OnInit, AfterViewInit {
  /** Each row menu is named after its row, so screen readers can tell them apart (as H-A11Y-003). */
  readonly rowActionsLabel = (row: unknown): string => `Actions for ${(row as OrganizationTableRow).name}`;

  readonly orgService = inject(OrganizationService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly searchInput = viewChild(SearchInputComponent);
  readonly pageSizeOptions = PAGE_SIZE_OPTIONS;

  readonly columns: TableColumn[] = [
    { key: 'name', header: 'Name', sortable: true },
    { key: 'industry', header: 'Industry', sortable: true },
    { key: 'territory', header: 'Territory', sortable: true },
    { key: 'owner', header: 'Owner', sortable: true },
    { key: 'city', header: 'City', sortable: true },
    { key: 'phone', header: 'Phone', sortable: false },
  ];

  readonly rowActions: TableRowAction[] = [
    { action: 'edit', label: 'Edit', icon: 'edit' },
    { action: 'archive', label: 'Archive', icon: 'archive', danger: true },
  ];

  readonly industries = ACCOUNT_INDUSTRIES;
  readonly industryFilter = signal('');
  readonly territoryFilter = signal('');
  readonly ownerFilter = signal('');
  readonly searchQuery = signal('');
  protected readonly listErrorDismissed = signal(false);
  readonly hasActiveCriteria = computed(
    () =>
      !!(
        this.searchQuery() ||
        this.industryFilter().trim() ||
        this.territoryFilter().trim() ||
        this.ownerFilter().trim()
      ),
  );

  readonly tableRows = computed<OrganizationTableRow[]>(() =>
    this.orgService.organizations().map((org) => this.toRow(org)),
  );

  private currentSort = 'name,asc';
  /** URL form of the sort (`owner,desc`), '' for the default order. */
  private sortParam = '';
  /** The list state last read from or written to the URL. */
  private urlState: AccountListUrlState | null = null;
  /** Header of the sorted column, for the list-view meta line ("Sorted by …"). */
  private readonly sortLabel = signal(DEFAULT_SORT_LABEL);
  readonly listMeta = computed(() =>
    listViewMeta(
      Math.max(this.orgService.pagination().totalElements ?? 0, this.tableRows().length),
      this.sortLabel(),
    ),
  );
  private requestedPage = { page: 0, size: 20 };

  ngOnInit(): void {
    // The URL drives the list: first load, refresh, shared links and back/forward.
    this.route.queryParamMap
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((params) => this.applyUrlState(params));
  }

  ngAfterViewInit(): void {
    this.syncSearchInput();
  }

  onSearch(query: string): void {
    this.searchQuery.set(query.trim());
    this.reload(0);
    this.writeUrlState(true);
  }

  clearError(): void {
    // A dismissed failure does not establish an empty result.
    this.listErrorDismissed.set(true);
    this.orgService.error.set(null);
  }

  onIndustryFilter(value: string): void {
    this.industryFilter.set(value ?? '');
    this.reload(0);
    this.writeUrlState(false);
  }

  onTerritoryFilter(value: string): void {
    this.territoryFilter.set(value);
    this.reload(0);
    this.writeUrlState(true);
  }

  onOwnerFilter(value: string): void {
    this.ownerFilter.set(value);
    this.reload(0);
    this.writeUrlState(true);
  }

  onRetry(): void {
    const { page, size } = this.requestedPage;
    this.reload(page, size);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
    this.writeUrlState(false);
  }

  onSort(sort: SortChangeEvent): void {
    this.applySort(sort.active && sort.direction ? `${sort.active},${sort.direction}` : '');
    this.reload(0);
    this.writeUrlState(false);
  }

  onCreate(): void {
    this.router.navigate(['/organizations', 'new']);
  }

  onRowClick(row: OrganizationTableRow): void {
    this.router.navigate(['/organizations', row.id]);
  }

  onEdit(row: OrganizationTableRow): void {
    this.router.navigate(['/organizations', row.id, 'edit']);
  }

  onRowAction(event: RowActionEvent<OrganizationTableRow>): void {
    if (event.action === 'edit') {
      this.onEdit(event.row);
      return;
    }
    if (event.action === 'archive') {
      this.onDelete(event.row);
    }
  }

  onDelete(org: OrganizationTableRow | OrganizationDto): void {
    const name = org.name;
    if (confirm(`Archive "${name}"? The account will be hidden from lists.`)) {
      this.orgService.delete(org.id).subscribe(() => {
        this.reload(this.orgService.pagination().page);
      });
    }
  }

  private toRow(org: OrganizationDto): OrganizationTableRow {
    return {
      id: org.id,
      name: org.name,
      industry: org.industry || '—',
      territory: org.territory || '—',
      owner: org.ownerId || '—',
      ownerId: org.ownerId || '',
      city: org.city || '—',
      phone: org.phone || '—',
    };
  }

  private currentFilters():
    | { industry: string; territory: string; ownerId: string }
    | undefined {
    const industry = this.industryFilter().trim();
    const territory = this.territoryFilter().trim();
    const ownerId = this.ownerFilter().trim();
    if (!industry && !territory && !ownerId) {
      return undefined;
    }
    return { industry, territory, ownerId };
  }

  /** Sets the sort from its URL form (`owner,desc`); anything unknown falls back to the default. */
  private applySort(param: string): void {
    const [key, direction] = param.split(',');
    const column = this.columns.find((c) => c.key === key && c.sortable);
    if (!column || (direction !== 'asc' && direction !== 'desc')) {
      this.sortParam = '';
      this.currentSort = 'name,asc';
      this.sortLabel.set(DEFAULT_SORT_LABEL);
      return;
    }
    const field = column.key === 'owner' ? 'ownerId' : column.key;
    this.sortParam = `${column.key},${direction}`;
    this.currentSort = `${field},${direction}`;
    this.sortLabel.set(column.header);
  }

  private parseUrlState(params: ParamMap): AccountListUrlState {
    const text = (name: string) => (params.get(name) ?? '').trim();
    const industry = text('industry');
    const page = Number(params.get('page'));
    const size = Number(params.get('size'));
    const sort = text('sort');
    return {
      q: text('q'),
      industry: (ACCOUNT_INDUSTRIES as readonly string[]).includes(industry) ? industry : '',
      territory: text('territory'),
      owner: text('owner'),
      sort,
      page: Number.isInteger(page) && page > 0 ? page : 0,
      size: PAGE_SIZE_OPTIONS.includes(size) ? size : DEFAULT_PAGE_SIZE,
    };
  }

  private currentUrlState(): AccountListUrlState {
    return {
      q: this.searchQuery(),
      industry: this.industryFilter().trim(),
      territory: this.territoryFilter().trim(),
      owner: this.ownerFilter().trim(),
      sort: this.sortParam,
      page: this.requestedPage.page,
      size: this.requestedPage.size,
    };
  }

  private applyUrlState(params: ParamMap): void {
    const state = this.parseUrlState(params);
    this.applySort(state.sort);
    state.sort = this.sortParam;
    if (this.urlState && sameUrlState(state, this.urlState)) {
      // The URL is echoing a change this list already made and loaded.
      return;
    }
    this.urlState = state;
    this.searchQuery.set(state.q);
    this.industryFilter.set(state.industry);
    this.territoryFilter.set(state.territory);
    this.ownerFilter.set(state.owner);
    this.syncSearchInput();
    this.reload(state.page, state.size);
  }

  /** Records the list state in the URL; typing replaces the entry so back is not flooded. */
  private writeUrlState(replaceUrl: boolean): void {
    const state = this.currentUrlState();
    this.urlState = state;
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: {
        q: state.q || null,
        industry: state.industry || null,
        territory: state.territory || null,
        owner: state.owner || null,
        sort: state.sort || null,
        page: state.page > 0 ? state.page : null,
        size: state.size !== DEFAULT_PAGE_SIZE ? state.size : null,
      },
      queryParamsHandling: 'merge',
      replaceUrl,
    });
  }

  /** Shows a search term restored from the URL in the search box. */
  private syncSearchInput(): void {
    const input = this.searchInput();
    if (input && input.searchValue() !== this.searchQuery()) {
      input.searchValue.set(this.searchQuery());
    }
  }

  private reload(page: number, size = this.orgService.pagination().size): void {
    this.requestedPage = { page, size };
    this.listErrorDismissed.set(false);
    const filters = this.currentFilters();
    if (this.searchQuery()) {
      if (filters) {
        this.orgService.search(this.searchQuery(), page, size, this.currentSort, filters);
      } else {
        this.orgService.search(this.searchQuery(), page, size, this.currentSort);
      }
      return;
    }
    if (filters) {
      this.orgService.list(page, size, this.currentSort, filters);
      return;
    }
    this.orgService.list(page, size, this.currentSort);
  }
}

function sameUrlState(a: AccountListUrlState, b: AccountListUrlState): boolean {
  return (
    a.q === b.q &&
    a.industry === b.industry &&
    a.territory === b.territory &&
    a.owner === b.owner &&
    a.sort === b.sort &&
    a.page === b.page &&
    a.size === b.size
  );
}

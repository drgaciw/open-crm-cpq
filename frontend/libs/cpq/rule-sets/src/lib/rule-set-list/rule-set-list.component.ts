import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  signal,
  viewChildren,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatSelectModule } from '@angular/material/select';
import { PageEvent } from '@angular/material/paginator';
import {
  DataTableCellDefDirective,
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  RULE_SET_STATUS_LABELS,
  RuleSetDto,
  RuleSetStatus,
} from '@frontend/shared-models';
import { RuleSetService } from '@frontend/cpq-pricing-data-access';
import { RuleSetCreateDialogComponent } from '../rule-set-create-dialog/rule-set-create-dialog.component';
import { RuleLibraryComponent } from '../rule-library/rule-library.component';
import { ManagedPoliciesComponent } from '../managed/managed-policies.component';

type RuleAdminTab = 'library' | 'sets' | 'managed';
const TAB_ORDER: RuleAdminTab[] = ['library', 'sets', 'managed'];

const STATUSES: RuleSetStatus[] = [
  'DRAFT',
  'ACTIVE',
  'DEPRECATED',
  'ARCHIVED',
];

/** The list's fixed server order (`name,asc`), as the meta line names it. */
const SORT_LABEL = 'Name';

interface RuleSetTableRow {
  id: number;
  name: string;
  status: string;
  engineType: string;
  version: string;
  effectiveDate: string;
  counts: string;
}

@Component({
  selector: 'cpq-rule-set-list',
  standalone: true,
  imports: [
    RouterLink,
    DataTableCellDefDirective,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatSelectModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    EmptyStateComponent,
    RuleLibraryComponent,
    ManagedPoliciesComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="rule-admin">
      <div
        role="tablist"
        aria-label="Pricing rules"
        class="rule-tabs"
        (keydown)="onTabKeydown($event)"
      >
        <button
          #tabButton
          type="button"
          role="tab"
          id="pricing-rules-tab-library"
          aria-controls="pricing-rules-panel-library"
          [attr.aria-selected]="tab() === 'library'"
          [attr.tabindex]="tab() === 'library' ? 0 : -1"
          (click)="selectTab('library')"
        >
          All pricing rules
        </button>
        <button
          #tabButton
          type="button"
          role="tab"
          id="pricing-rules-tab-sets"
          aria-controls="pricing-rules-panel-sets"
          [attr.aria-selected]="tab() === 'sets'"
          [attr.tabindex]="tab() === 'sets' ? 0 : -1"
          (click)="selectTab('sets')"
        >
          Rule sets
        </button>
        <button
          #tabButton
          type="button"
          role="tab"
          id="pricing-rules-tab-managed"
          aria-controls="pricing-rules-panel-managed"
          [attr.aria-selected]="tab() === 'managed'"
          [attr.tabindex]="tab() === 'managed' ? 0 : -1"
          (click)="selectTab('managed')"
        >
          Managed policies
        </button>
      </div>

      @if (tab() === 'library') {
        <div
          role="tabpanel"
          id="pricing-rules-panel-library"
          aria-labelledby="pricing-rules-tab-library"
        >
          <cpq-rule-library />
        </div>
      } @else if (tab() === 'sets') {
        <div
          role="tabpanel"
          id="pricing-rules-panel-sets"
          aria-labelledby="pricing-rules-tab-sets"
        >
    <app-list-view object="rule-set" tone="info" icon="rule" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Rule sets"
        subtitle="Browse pricing rule sets at /api/v1/rule-sets"
      >
        <div actions>
          <button mat-flat-button color="primary" type="button" (click)="openCreateDialog()">
            <mat-icon>add</mat-icon>
            New rule set
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Status</mat-label>
          <mat-select
            [value]="statusFilter()"
            (selectionChange)="onStatusChange($event.value)"
            aria-label="Filter by status"
          >
            <mat-option value="">All statuses</mat-option>
            @for (st of statuses; track st) {
              <mat-option [value]="st">{{ statusLabels[st] }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        @if (statusFilter()) {
          <button mat-button type="button" (click)="clearStatusFilter()">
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

      @if (!listErrorDismissed() && !loading() && !error() && isEmpty()) {
        <app-empty-state
          icon="rule"
          [title]="
            hasActiveFilters() ? 'No matching rule sets' : 'No rule sets yet'
          "
          [message]="
            hasActiveFilters()
              ? 'Try another status filter.'
              : 'Create a rule set to get started.'
          "
          [actionLabel]="hasActiveFilters() ? '' : 'New rule set'"
          (action)="openCreateDialog()"
        />
      } @else if (!isEmpty()) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="loading()"
          [pagination]="pagination()"
          (pageChange)="onPageChange($event)"
          (rowClick)="onRowClick($event)"
        >
          <ng-template appDataTableCell="counts" let-row>
            <a [routerLink]="['/rule-sets']" [queryParams]="{ ruleSetId: row.id }"
              [attr.aria-label]="'View rules in ' + row.name + ' · ' + row.counts"
              (keydown)="$event.stopPropagation()"
              (click)="$event.stopPropagation()">{{ row.counts }}</a>
          </ng-template>
        </app-data-table>
      }
    </app-list-view>
        </div>
      } @else {
        <div
          role="tabpanel"
          id="pricing-rules-panel-managed"
          aria-labelledby="pricing-rules-tab-managed"
        >
          <cpq-managed-policies />
        </div>
      }
    </div>
  `,
  styles: [
    `
      .rule-tabs {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin: 0 0 12px;
      }

      .rule-tabs [role='tab'] {
        border: 1px solid #d8dde6;
        background: #fff;
        border-radius: 999px;
        padding: 6px 12px;
        cursor: pointer;
      }

      .rule-tabs [role='tab'][aria-selected='true'] {
        background: #eef4ff;
        border-color: #1b96ff;
      }

      .list-filters {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        align-items: center;
        justify-content: flex-end;
        width: 100%;
      }

      .filter-field {
        width: 220px;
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
        }
      }
    `,
  ],
})
export class RuleSetListComponent {
  readonly service = inject(RuleSetService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  readonly statuses = STATUSES;
  readonly statusLabels = RULE_SET_STATUS_LABELS;

  readonly columns: TableColumn[] = [
    { key: 'name', header: 'Name', sortable: true },
    { key: 'counts', header: 'Rules in set', sortable: false },
    { key: 'status', header: 'Status', sortable: true },
    { key: 'engineType', header: 'Engine', sortable: true },
    { key: 'version', header: 'Version', sortable: true },
    { key: 'effectiveDate', header: 'Effective', sortable: true },
  ];

  readonly statusFilter = signal<RuleSetStatus | ''>('');
  readonly tab = signal<RuleAdminTab>('library');
  private readonly tabButtons = viewChildren<ElementRef<HTMLButtonElement>>('tabButton');

  protected readonly listErrorDismissed = signal(false);

  readonly loading = computed(() => this.service.loading());
  readonly error = computed(() => this.service.error());
  readonly pagination = computed(() => this.service.pagination());

  readonly tableRows = computed<RuleSetTableRow[]>(() =>
    this.service.ruleSets().map((r) => this.toRow(r)),
  );

  readonly isEmpty = computed(
    () => this.tableRows().length === 0 && !this.loading(),
  );

  readonly listMeta = computed(() =>
    listViewMeta(
      Math.max(this.pagination().totalElements ?? 0, this.tableRows().length),
      SORT_LABEL,
    ),
  );

  constructor() {
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      const tab = params.get('tab');
      this.showTab(tab === 'sets' || tab === 'managed' ? tab : 'library');
    });
  }

  selectTab(next: RuleAdminTab): void {
    if (next === this.tab()) return;
    this.showTab(next);
    void this.router.navigate(['/rule-sets'], {
      queryParams: next === 'library' ? {} : { tab: next },
      replaceUrl: true,
    });
  }

  private showTab(next: RuleAdminTab): void {
    if (next === this.tab()) return;
    this.tab.set(next);
    if (next === 'sets') {
      this.reload();
    }
  }

  onTabKeydown(event: KeyboardEvent): void {
    const index = TAB_ORDER.indexOf(this.tab());
    let nextIndex = index;
    switch (event.key) {
      case 'ArrowRight':
        nextIndex = (index + 1) % TAB_ORDER.length;
        break;
      case 'ArrowLeft':
        nextIndex = (index - 1 + TAB_ORDER.length) % TAB_ORDER.length;
        break;
      case 'Home':
        nextIndex = 0;
        break;
      case 'End':
        nextIndex = TAB_ORDER.length - 1;
        break;
      default:
        return;
    }
    event.preventDefault();
    this.selectTab(TAB_ORDER[nextIndex]);
    queueMicrotask(() => {
      this.tabButtons()[nextIndex]?.nativeElement.focus();
    });
  }

  hasActiveFilters(): boolean {
    return this.statusFilter() !== '';
  }

  onStatusChange(value: RuleSetStatus | ''): void {
    this.statusFilter.set(value);
    this.reload(0);
  }

  clearStatusFilter(): void {
    this.statusFilter.set('');
    this.reload(0);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  onRowClick(row: RuleSetTableRow): void {
    void this.router.navigate(['/rule-sets', row.id]);
  }

  openCreateDialog(): void {
    const ref = this.dialog.open(RuleSetCreateDialogComponent, {
      width: '560px',
      disableClose: true,
    });
    ref.afterClosed().subscribe((created: RuleSetDto | undefined) => {
      if (!created?.id) {
        return;
      }
      void this.router.navigate(['/rule-sets', created.id]);
    });
  }

  clearError(): void {
    // A dismissed failure does not establish an empty result.
    this.listErrorDismissed.set(true);
    this.service.error.set(null);
  }

  private reload(page = 0, size = this.service.pagination().size || 20): void {
    this.listErrorDismissed.set(false);
    const status = this.statusFilter();
    if (status) {
      this.service.listByStatus(status, page, size);
      return;
    }
    this.service.list(page, size, 'name,asc');
  }

  private toRow(r: RuleSetDto): RuleSetTableRow {
    return {
      id: r.id,
      name: r.name,
      counts: r.rulesInSet == null ? 'View rules' :
        `${r.rulesInSet} total · ${r.activeRulesInSet ?? '—'} active · ${r.readyRulesInSet ?? '—'} ready`,
      status: RULE_SET_STATUS_LABELS[r.status] ?? r.status,
      engineType: r.engineType ?? 'DROOLS',
      version:
        r.ruleSetVersion != null ? String(r.ruleSetVersion) : '—',
      effectiveDate: r.effectiveDate ?? '—',
    };
  }
}

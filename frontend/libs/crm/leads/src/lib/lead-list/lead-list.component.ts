import { Component, inject, OnInit, ChangeDetectionStrategy, signal, computed } from '@angular/core';
import { Router } from '@angular/router';
import { PageEvent } from '@angular/material/paginator';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatTabsModule } from '@angular/material/tabs';
import { MatSelectModule } from '@angular/material/select';
import { MatDialog } from '@angular/material/dialog';
import { LeadService } from '../lead.service';
import {
  LEAD_PRIORITY_LABELS,
  LeadDto,
  LeadPriority,
  LeadStatus,
} from '@frontend/shared-models';
import {
  ConfirmDialogComponent,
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
import { LoseReasonDialogComponent } from '../lead-detail/lose-reason-dialog.component';

export interface LeadTableRow {
  id: number;
  title: string;
  status: LeadStatus;
  priority: string;
  source: string;
  estimatedValue: string;
  score: string;
  contact: string;
  organization: string;
}

/** The list's default order (`createdAt,desc`), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Created Date';

@Component({
  selector: 'lib-lead-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatIconModule,
    MatFormFieldModule,
    MatTabsModule,
    MatSelectModule,
    ListViewComponent,
    PageHeaderComponent,
    SearchInputComponent,
    EmptyStateComponent,
    DataTableComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="lead" icon="trending_up" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Leads"
        subtitle="Manage your lead pipeline"
      >
        <div actions>
          <button mat-flat-button color="primary" type="button" (click)="onCreate()">
            <mat-icon>add</mat-icon> New Lead
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <app-search-input
          class="list-search"
          placeholder="Search leads..."
          (searchChange)="onSearch($event)"
        />
        <mat-form-field appearance="outline" class="priority-field" subscriptSizing="dynamic">
          <mat-label>Priority</mat-label>
          <mat-select [value]="currentPriority() ?? ''" (selectionChange)="onPriorityChange($event.value)"
                      aria-label="Filter by priority">
            <mat-option value="">All priorities</mat-option>
            @for (p of priorities; track p) {
              <mat-option [value]="p">{{ priorityLabels[p] ?? p }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
      </div>

      <mat-tab-group listViewTabs [(selectedIndex)]="selectedTabIndex" (selectedIndexChange)="onTabChange($event)" class="status-tabs">
        <mat-tab label="All"></mat-tab>
        <mat-tab label="New"></mat-tab>
        <mat-tab label="Contacted"></mat-tab>
        <mat-tab label="Qualified"></mat-tab>
        <mat-tab label="Unqualified"></mat-tab>
        <mat-tab label="Converted"></mat-tab>
        <mat-tab label="Lost"></mat-tab>
      </mat-tab-group>

      @if (service.error(); as err) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ err }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
          <button mat-button type="button" (click)="retry()">Retry</button>
        </div>
      }

      @if (!listErrorDismissed() && !service.loading() && !service.error() && service.isEmpty()) {
        <app-empty-state
          icon="trending_up"
          [title]="hasActiveFilters() ? 'No matching leads' : 'No leads yet'"
          [message]="hasActiveFilters()
            ? 'Try changing your search or filters.'
            : 'Add your first lead to start tracking opportunities.'"
          [actionLabel]="hasActiveFilters() ? '' : 'Create Lead'"
          (action)="onCreate()"
        />
      } @else if (!service.error() && (service.loading() || !service.isEmpty())) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="service.loading()"
          [pagination]="service.pagination()"
          [rowActions]="rowActions"
          [rowActionsAriaLabel]="rowActionsLabel"
          [rowActionsDisabled]="actionLoading()"
          [pageSizeOptions]="[10, 20, 50]"
          (pageChange)="onPageChange($event)"
          (sortChange)="onSort($event)"
          (rowClick)="onRowClick($event)"
          (rowAction)="onRowAction($event)"
        />
      }
    </app-list-view>
  `,
  styles: [`
    .list-filters { display: flex; flex-wrap: wrap; gap: var(--crm-space-sm, 8px); align-items: center; justify-content: flex-end; width: 100%; }
    .list-search { flex: 0 1 280px; min-width: 200px; }
    .priority-field { width: 160px; }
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
      .list-filters { flex-direction: column; align-items: stretch; }
      .list-search, .priority-field { width: 100%; flex-basis: auto; }
    }
  `],
})
export class LeadListComponent implements OnInit {
  readonly service = inject(LeadService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly searchQuery = signal('');
  private readonly money = new Intl.NumberFormat(undefined, {
    style: 'currency',
    currency: 'USD',
  });

  readonly priorities: LeadPriority[] = ['LOW', 'MEDIUM', 'HIGH', 'URGENT'];
  readonly priorityLabels: Record<string, string> = LEAD_PRIORITY_LABELS;
  readonly actionLoading = signal(false);
  readonly currentPriority = signal<LeadPriority | undefined>(undefined);

  readonly columns: TableColumn[] = [
    { key: 'title', header: 'Title', sortable: true },
    { key: 'status', header: 'Status', sortable: true, type: 'badge', badgeType: 'lead' },
    { key: 'priority', header: 'Priority', sortable: true },
    { key: 'source', header: 'Source', sortable: true },
    { key: 'estimatedValue', header: 'Estimated Value', sortable: true },
    { key: 'score', header: 'Score (advisory)', sortable: false },
    { key: 'contact', header: 'Contact', sortable: false },
    { key: 'organization', header: 'Organization', sortable: false },
  ];

  readonly rowActions: TableRowAction[] = [
    {
      action: 'edit',
      label: 'Edit',
      icon: 'edit',
      visible: (row) => this.canEdit((row as LeadTableRow).status),
    },
    {
      action: 'markContacted',
      label: 'Mark Contacted',
      icon: 'phone',
      visible: (row) => (row as LeadTableRow).status === 'NEW',
    },
    {
      action: 'qualify',
      label: 'Qualify',
      icon: 'check_circle',
      visible: (row) => (row as LeadTableRow).status === 'CONTACTED',
    },
    {
      action: 'convert',
      label: 'Convert to Deal',
      icon: 'arrow_forward',
      visible: (row) => (row as LeadTableRow).status === 'QUALIFIED',
    },
    {
      action: 'markLost',
      label: 'Mark Lost',
      icon: 'close',
      visible: (row) => this.canMarkLost((row as LeadTableRow).status),
    },
    {
      action: 'delete',
      label: 'Delete',
      icon: 'delete',
      danger: true,
      visible: (row) => this.canDelete((row as LeadTableRow).status),
    },
  ];

  readonly tableRows = computed<LeadTableRow[]>(() =>
    this.service.leads().map((lead) => this.toRow(lead)),
  );

  /** Header of the sorted column, for the list-view meta line ("Sorted by …"). */
  private readonly sortLabel = signal(DEFAULT_SORT_LABEL);
  readonly listMeta = computed(() =>
    listViewMeta(
      Math.max(this.service.pagination().totalElements ?? 0, this.tableRows().length),
      this.sortLabel(),
    ),
  );

  selectedTabIndex = 0;
  private currentSort = 'createdAt,desc';
  private currentStatus?: LeadStatus;
  private requestedPage = { page: 0, size: 20 };
  protected readonly listErrorDismissed = signal(false);

  /** Tab order: All, New, Contacted, Qualified, Unqualified, Converted, Lost */
  private readonly statusMap: (LeadStatus | undefined)[] = [
    undefined, 'NEW', 'CONTACTED', 'QUALIFIED', 'UNQUALIFIED', 'CONVERTED', 'LOST',
  ];

  ngOnInit(): void {
    this.refreshList(0, 20);
  }

  onTabChange(index: number): void {
    this.currentStatus = this.statusMap[index];
    this.refreshList(0, 20);
  }

  onPriorityChange(value: string): void {
    this.currentPriority.set(value ? (value as LeadPriority) : undefined);
    this.refreshList(0, this.service.pagination().size || 20);
  }

  onSearch(q: string): void {
    this.searchQuery.set(q.trim());
    this.refreshList(0, 20);
  }

  onPageChange(e: PageEvent): void {
    this.refreshList(e.pageIndex, e.pageSize);
  }

  onSort(s: SortChangeEvent): void {
    this.currentSort = s.active && s.direction ? `${s.active},${s.direction}` : 'createdAt,desc';
    this.sortLabel.set(
      s.active && s.direction
        ? (this.columns.find((c) => c.key === s.active)?.header ?? DEFAULT_SORT_LABEL)
        : DEFAULT_SORT_LABEL,
    );
    this.refreshList(0, this.service.pagination().size);
  }

  onCreate(): void {
    this.router.navigate(['/leads', 'new']);
  }

  onRowClick(row: LeadTableRow): void {
    this.router.navigate(['/leads', row.id]);
  }

  onRowAction(event: RowActionEvent<LeadTableRow>): void {
    const row = event.row;
    if (event.action === 'edit') {
      this.onEdit(row);
      return;
    }
    if (event.action === 'markContacted') {
      this.onMarkContacted(row);
      return;
    }
    if (event.action === 'qualify') {
      this.onQualify(row);
      return;
    }
    if (event.action === 'convert') {
      this.onConvert(row);
      return;
    }
    if (event.action === 'markLost') {
      this.onMarkLost(row);
      return;
    }
    if (event.action === 'delete') {
      this.onDelete(row);
    }
  }

  onEdit(lead: LeadTableRow | LeadDto): void {
    this.router.navigate(['/leads', lead.id, 'edit']);
  }

  onMarkContacted(lead: LeadTableRow | LeadDto): void {
    this.actionLoading.set(true);
    this.service.markContacted(lead.id).subscribe({
      next: () => {
        this.actionLoading.set(false);
        this.refreshList(this.service.pagination().page, this.service.pagination().size);
      },
      error: () => this.actionLoading.set(false),
    });
  }

  onQualify(lead: LeadTableRow | LeadDto): void {
    this.actionLoading.set(true);
    this.service.qualify(lead.id).subscribe({
      next: () => {
        this.actionLoading.set(false);
        this.refreshList(this.service.pagination().page, this.service.pagination().size);
      },
      error: () => this.actionLoading.set(false),
    });
  }

  onConvert(lead: LeadTableRow | LeadDto): void {
    const dialogRef = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Convert lead',
        message: `Convert "${lead.title}" to a deal?`,
        confirmText: 'Convert',
        cancelText: 'Cancel',
        confirmColor: 'primary' as const,
      },
    });

    dialogRef.afterClosed().subscribe((confirmed: boolean) => {
      if (!confirmed) return;

      this.actionLoading.set(true);
      this.service.convertToDeal(lead.id).subscribe({
        next: (convertedLead) => {
          this.actionLoading.set(false);
          const dealId = convertedLead.convertedDealId;
          if (dealId != null) {
            this.router.navigate(['/deals', dealId]);
          } else {
            this.refreshList(this.service.pagination().page, this.service.pagination().size);
          }
        },
        error: () => this.actionLoading.set(false),
      });
    });
  }

  onMarkLost(lead: LeadTableRow | LeadDto): void {
    const dialogRef = this.dialog.open(LoseReasonDialogComponent, {
      width: '500px',
    });

    dialogRef.afterClosed().subscribe((reason: string) => {
      if (!reason) return;
      this.actionLoading.set(true);
      this.service.markLost(lead.id, reason).subscribe({
        next: () => {
          this.actionLoading.set(false);
          this.refreshList(this.service.pagination().page, this.service.pagination().size);
        },
        error: () => this.actionLoading.set(false),
      });
    });
  }

  onDelete(lead: LeadTableRow | LeadDto): void {
    const dialogRef = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Delete lead',
        message: `Delete lead "${lead.title}"?`,
        confirmText: 'Delete',
        cancelText: 'Cancel',
        confirmColor: 'warn' as const,
      },
    });

    dialogRef.afterClosed().subscribe((confirmed: boolean) => {
      if (!confirmed) return;
      this.service.delete(lead.id).subscribe(() => {
        this.refreshList(this.service.pagination().page, this.service.pagination().size);
      });
    });
  }

  /** Per-row accessible name for the actions trigger, e.g. "Actions for Acme renewal". */
  readonly rowActionsLabel = (row: unknown): string => `Actions for ${(row as LeadTableRow).title}`;

  canEdit(status: LeadStatus): boolean {
    return status !== 'CONVERTED' && status !== 'LOST';
  }

  canDelete(status: LeadStatus): boolean {
    return status !== 'CONVERTED';
  }

  canMarkLost(status: LeadStatus): boolean {
    return status === 'NEW' || status === 'CONTACTED' || status === 'QUALIFIED';
  }

  hasActiveFilters(): boolean {
    return this.currentStatus !== undefined || this.currentPriority() !== undefined || this.searchQuery() !== '';
  }

  clearError(): void {
    this.listErrorDismissed.set(true);
    this.service.error.set(null);
  }

  retry(): void {
    const { page, size } = this.requestedPage;
    this.refreshList(page, size);
  }

  private toRow(lead: LeadDto): LeadTableRow {
    return {
      id: lead.id,
      title: lead.title,
      status: lead.status,
      priority: lead.priority
        ? (LEAD_PRIORITY_LABELS[lead.priority] ?? lead.priority)
        : '—',
      source: lead.source || '—',
      estimatedValue:
        lead.estimatedValue != null ? this.money.format(lead.estimatedValue) : '—',
      score: lead.scoreSuggestion?.value != null ? String(lead.scoreSuggestion.value) : '—',
      contact: lead.contactName || '—',
      organization: lead.organizationName || '—',
    };
  }

  private refreshList(page: number, size: number): void {
    this.listErrorDismissed.set(false);
    this.requestedPage = { page, size };
    this.service.list(page, size, this.currentSort, this.currentStatus, this.currentPriority(), this.searchQuery());
  }
}

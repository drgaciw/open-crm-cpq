import { Component, inject, OnInit, ChangeDetectionStrategy, computed, signal } from '@angular/core';
import { Router } from '@angular/router';
import { PageEvent } from '@angular/material/paginator';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { ContactService } from '../contact.service';
import { ContactDto } from '@frontend/shared-models';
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

/** Flat row for DataTable; keeps identity fields for edit/delete. */
export interface ContactTableRow {
  id: number;
  name: string;
  email: string;
  phone: string;
  organization: string;
  title: string;
  firstName: string;
  lastName: string;
}

/** The list's default and Name-column order (`lastName`), as the meta line names it. */
const DEFAULT_SORT_LABEL = 'Last Name';

@Component({
  selector: 'app-contact-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatIconModule,
    ListViewComponent,
    PageHeaderComponent,
    SearchInputComponent,
    EmptyStateComponent,
    DataTableComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="contact" icon="contacts" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Contacts"
        subtitle="Manage your contact database"
      >
        <div actions>
          <button mat-flat-button color="primary" type="button" (click)="onCreate()">
            <mat-icon>add</mat-icon> New Contact
          </button>
        </div>
      </app-page-header>

      <div listViewControls class="list-filters">
        <app-search-input
          class="list-search"
          placeholder="Search contacts..."
          (searchChange)="onSearch($event)"
        />
      </div>

      @if (service.error(); as err) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ err }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
          <button mat-button type="button" (click)="retry()">Retry</button>
        </div>
      }

      @if (service.hasConfirmedPage() && !service.error() && service.isEmpty()) {
        <app-empty-state
          icon="people"
          [title]="searchQuery() ? 'No matching contacts' : 'No contacts yet'"
          [message]="searchQuery() ? 'Try changing your search.' : 'Add your first contact to get started.'"
          [actionLabel]="searchQuery() ? '' : 'Create Contact'"
          (action)="onCreate()"
        />
      } @else if (!service.error() && !service.isEmpty()) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="service.loading()"
          [pagination]="service.pagination()"
          [rowActions]="rowActions"
          [rowActionsAriaLabel]="rowActionsLabel"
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
      .list-search { flex: 1 1 100%; }
    }
  `],
})
export class ContactListComponent implements OnInit {
  /** Each row menu is named after its row, so screen readers can tell them apart (as H-A11Y-003). */
  readonly rowActionsLabel = (row: unknown): string => `Actions for ${(row as ContactTableRow).name}`;

  readonly service = inject(ContactService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  protected readonly searchQuery = signal('');

  readonly columns: TableColumn[] = [
    { key: 'name', header: 'Name', sortable: true },
    { key: 'email', header: 'Email', sortable: true },
    { key: 'phone', header: 'Phone', sortable: false },
    { key: 'organization', header: 'Organization', sortable: false },
    { key: 'title', header: 'Title', sortable: false },
  ];

  readonly rowActions: TableRowAction[] = [
    { action: 'edit', label: 'Edit', icon: 'edit' },
    { action: 'delete', label: 'Delete', icon: 'delete', danger: true },
  ];

  readonly tableRows = computed<ContactTableRow[]>(() =>
    this.service.contacts().map((c) => this.toRow(c)),
  );

  private currentSort = 'lastName,asc';
  /** Header of the sorted column, for the list-view meta line ("Sorted by …"). */
  private readonly sortLabel = signal(DEFAULT_SORT_LABEL);
  readonly listMeta = computed(() =>
    listViewMeta(
      Math.max(this.service.pagination().totalElements ?? 0, this.tableRows().length),
      this.sortLabel(),
    ),
  );

  ngOnInit(): void {
    this.service.list(0, 20, this.currentSort);
  }

  onSearch(q: string): void {
    const query = q.trim();
    this.searchQuery.set(query);
    if (query) {
      this.service.search(query);
    } else {
      this.service.list(0, 20, this.currentSort);
    }
  }

  onPageChange(e: PageEvent): void {
    this.service.list(e.pageIndex, e.pageSize, this.currentSort);
  }

  onSort(s: SortChangeEvent): void {
    const field = s.active === 'name' ? 'lastName' : s.active;
    this.currentSort = field && s.direction ? `${field},${s.direction}` : 'lastName,asc';
    this.sortLabel.set(
      s.active && s.direction && s.active !== 'name'
        ? (this.columns.find((c) => c.key === s.active)?.header ?? DEFAULT_SORT_LABEL)
        : DEFAULT_SORT_LABEL,
    );
    this.service.list(0, this.service.pagination().size, this.currentSort);
  }

  onCreate(): void {
    this.router.navigate(['/contacts', 'new']);
  }

  onRowClick(row: ContactTableRow): void {
    this.router.navigate(['/contacts', row.id]);
  }

  onEdit(row: ContactTableRow): void {
    this.router.navigate(['/contacts', row.id, 'edit']);
  }

  onRowAction(event: RowActionEvent<ContactTableRow>): void {
    if (event.action === 'edit') {
      this.onEdit(event.row);
      return;
    }
    if (event.action === 'delete') {
      this.onDelete(event.row);
    }
  }

  clearError(): void {
    this.service.error.set(null);
  }

  retry(): void {
    this.service.list(
      this.service.pagination().page,
      this.service.pagination().size || 20,
      this.currentSort,
    );
  }

  onDelete(c: ContactTableRow | ContactDto): void {
    const firstName = 'firstName' in c ? c.firstName : '';
    const lastName = 'lastName' in c ? c.lastName : '';
    const dialogRef = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Delete contact',
        message: `Delete "${firstName} ${lastName}"?`,
        confirmText: 'Delete',
        cancelText: 'Cancel',
        confirmColor: 'warn' as const,
      },
    });

    dialogRef.afterClosed().subscribe((confirmed: boolean) => {
      if (!confirmed) return;
      this.service.delete(c.id).subscribe(() => {
        this.service.list(this.service.pagination().page, this.service.pagination().size, this.currentSort);
      });
    });
  }

  private toRow(c: ContactDto): ContactTableRow {
    return {
      id: c.id,
      name: `${c.firstName} ${c.lastName}`.trim(),
      email: c.email || '—',
      phone: c.phone || '—',
      organization: c.organizationName || '—',
      title: c.jobTitle || '—',
      firstName: c.firstName,
      lastName: c.lastName,
    };
  }
}

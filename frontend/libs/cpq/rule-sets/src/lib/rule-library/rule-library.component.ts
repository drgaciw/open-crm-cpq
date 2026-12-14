import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { PageEvent } from '@angular/material/paginator';
import {
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  RULE_READINESS_LABELS,
  RULE_STATUS_LABELS,
  RULE_TYPE_LABELS,
  RuleReadiness,
  RuleStatus,
  RuleType,
} from '@frontend/shared-models';
import {
  RuleLibraryQuery,
  RuleService,
} from '@frontend/cpq-pricing-data-access';
import { RuleInspectDialogComponent } from '../rule-inspect-dialog/rule-inspect-dialog.component';

const STATUSES: RuleStatus[] = ['DRAFT', 'ACTIVE', 'DISABLED'];
const TYPES: RuleType[] = [
  'PRICING',
  'CONFIGURATION',
  'APPROVAL',
  'RENEWAL',
  'RISK',
];
const READINESS: RuleReadiness[] = ['READY', 'NOT_READY', 'INERT'];

interface LibraryTableRow {
  id: number;
  name: string;
  ruleSetName: string;
  setCounts: string;
  status: string;
  readiness: string;
  ruleType: string;
}

@Component({
  selector: 'cpq-rule-library',
  standalone: true,
  imports: [
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="pricing-rule" tone="info" icon="rule" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="All pricing rules"
        subtitle="Search rules across sets at /api/v1/rules/library"
      />

      <div listViewControls class="list-filters">
        <mat-form-field appearance="outline" class="filter-field search-field" subscriptSizing="dynamic">
          <mat-label>Search</mat-label>
          <input
            matInput
            aria-label="Search pricing rules"
            [value]="queryText()"
            (input)="onSearch($event)"
          />
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Status</mat-label>
          <mat-select
            [value]="statusFilter()"
            (selectionChange)="onStatus($event.value)"
            aria-label="Filter by stored status"
          >
            <mat-option value="">All statuses</mat-option>
            @for (status of statuses; track status) {
              <mat-option [value]="status">{{ statusLabels[status] }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Type</mat-label>
          <mat-select
            [value]="typeFilter()"
            (selectionChange)="onType($event.value)"
            aria-label="Filter by rule type"
          >
            <mat-option value="">All types</mat-option>
            @for (type of types; track type) {
              <mat-option [value]="type">{{ typeLabels[type] }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Readiness</mat-label>
          <mat-select
            [value]="readinessFilter()"
            (selectionChange)="onReadiness($event.value)"
            aria-label="Filter by readiness"
          >
            <mat-option value="">All readiness</mat-option>
            @for (readiness of readinessValues; track readiness) {
              <mat-option [value]="readiness">{{ readinessLabels[readiness] }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Rule set id</mat-label>
          <input
            matInput
            type="number"
            aria-label="Filter by rule set id"
            [value]="ruleSetIdFilter() ?? ''"
            (input)="onRuleSetId($event)"
          />
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Applicability</mat-label>
          <input matInput aria-label="Applicability" [value]="applicability()"
            (input)="setFilter('applicability', $event)" />
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Owner</mat-label>
          <input matInput aria-label="Owner" [value]="owner()" (input)="setFilter('owner', $event)" />
        </mat-form-field>
        <mat-form-field appearance="outline" class="filter-field" subscriptSizing="dynamic">
          <mat-label>Effective on</mat-label>
          <input matInput type="date" aria-label="Effective on" [value]="effectiveDate()"
            (input)="setFilter('effectiveDate', $event)" />
        </mat-form-field>
        @if (hasActiveFilters()) {
          <button mat-button type="button" (click)="clearFilters()">Clear</button>
        }
      </div>

      <p class="count-note" data-testid="library-set-counts">
        {{ countLine() }} Counts are rules in each set, not rules changed by the row you open.
      </p>

      @if (error()) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ error() }}</span>
        </div>
      }

      @if (!loading() && !error() && isEmpty()) {
        <app-empty-state
          icon="rule"
          [title]="hasActiveFilters() ? 'No matching pricing rules' : 'No pricing rules yet'"
          [message]="
            hasActiveFilters()
              ? 'Try another search or filter.'
              : 'Pricing rules from every set will show up here.'
          "
        />
      } @else if (!isEmpty()) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="loading()"
          [pagination]="pagination()"
          (pageChange)="onPageChange($event)"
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
        gap: 8px;
        align-items: center;
        width: 100%;
      }

      .filter-field {
        width: 180px;
      }

      .search-field {
        width: 240px;
      }

      .count-note {
        margin: 0 16px 12px;
        color: #616161;
        font-size: 0.875rem;
      }

      .error-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin: 0 16px 12px;
        padding: 8px 12px;
        border-radius: 8px;
        background: #feded8;
        color: #ba0517;
      }
    `,
  ],
})
export class RuleLibraryComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly service = inject(RuleService);
  private readonly dialog = inject(MatDialog);

  readonly statuses = STATUSES;
  readonly types = TYPES;
  readonly readinessValues = READINESS;
  readonly statusLabels = RULE_STATUS_LABELS;
  readonly typeLabels = RULE_TYPE_LABELS;
  readonly readinessLabels = RULE_READINESS_LABELS;

  readonly columns: TableColumn[] = [
    { key: 'name', header: 'Rule', sortable: false },
    { key: 'ruleSetName', header: 'Rule set', sortable: false },
    { key: 'setCounts', header: 'Rules in set', sortable: false },
    { key: 'status', header: 'Stored status', sortable: false },
    { key: 'readiness', header: 'Readiness', sortable: false },
    { key: 'ruleType', header: 'Type', sortable: false },
  ];

  readonly queryText = signal('');
  readonly owner = signal('');
  readonly applicability = signal('');
  readonly effectiveDate = signal('');
  readonly statusFilter = signal<RuleStatus | ''>('');
  readonly typeFilter = signal<RuleType | ''>('');
  readonly readinessFilter = signal<RuleReadiness | ''>('');
  readonly ruleSetIdFilter = signal<number | null>(null);

  readonly loading = computed(() => this.service.libraryLoading());
  readonly error = computed(() => this.service.libraryError());
  readonly pagination = computed(() => this.service.libraryPagination());
  readonly isEmpty = computed(
    () => this.service.libraryEntries().length === 0 && !this.loading(),
  );

  readonly tableRows = computed<LibraryTableRow[]>(() =>
    this.service.libraryEntries().map((entry) => ({
      id: entry.id,
      name: entry.name,
      ruleSetName: entry.ruleSetName || `Set ${entry.ruleSetId}`,
      setCounts: `${entry.rulesInSet} total · ${entry.activeRulesInSet} active · ${entry.readyRulesInSet} ready`,
      status: RULE_STATUS_LABELS[entry.status] ?? entry.status,
      readiness: RULE_READINESS_LABELS[entry.readiness] ?? entry.readiness,
      ruleType: entry.ruleType
        ? (RULE_TYPE_LABELS[entry.ruleType] ?? entry.ruleType)
        : '—',
    })),
  );

  readonly listMeta = computed(() =>
    listViewMeta(this.pagination().totalElements ?? 0, 'Name'),
  );

  readonly countLine = computed(() => {
    const rules = this.pagination().totalElements ?? 0;
    const sets = this.service.libraryDistinctRuleSets();
    const ruleLabel = rules === 1 ? 'rule' : 'rules';
    const setLabel = sets === 1 ? 'rule set' : 'rule sets';
    return `${rules} ${ruleLabel} across ${sets} ${setLabel}.`;
  });

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      const id = Number(params.get('ruleSetId'));
      this.ruleSetIdFilter.set(Number.isSafeInteger(id) && id > 0 ? id : null);
      this.reload();
    });
  }

  setFilter(key: 'owner' | 'applicability' | 'effectiveDate', event: Event): void {
    this[key].set((event.target as HTMLInputElement).value);
    this.reload(0);
  }

  hasActiveFilters(): boolean {
    return (
      this.queryText().trim() !== '' ||
      this.owner().trim() !== '' ||
      this.applicability().trim() !== '' ||
      this.effectiveDate() !== '' ||
      this.statusFilter() !== '' ||
      this.typeFilter() !== '' ||
      this.readinessFilter() !== '' ||
      this.ruleSetIdFilter() != null
    );
  }

  onSearch(event: Event): void {
    this.queryText.set((event.target as HTMLInputElement).value);
    this.reload(0);
  }

  onStatus(value: RuleStatus | ''): void {
    this.statusFilter.set(value);
    this.reload(0);
  }

  onType(value: RuleType | ''): void {
    this.typeFilter.set(value);
    this.reload(0);
  }

  onReadiness(value: RuleReadiness | ''): void {
    this.readinessFilter.set(value);
    this.reload(0);
  }

  onRuleSetId(event: Event): void {
    const raw = (event.target as HTMLInputElement).value.trim();
    if (raw === '') {
      this.ruleSetIdFilter.set(null);
    } else {
      const parsed = Number(raw);
      this.ruleSetIdFilter.set(Number.isFinite(parsed) ? parsed : null);
    }
    this.reload(0);
  }

  clearFilters(): void {
    this.queryText.set('');
    this.owner.set('');
    this.applicability.set('');
    this.effectiveDate.set('');
    this.statusFilter.set('');
    this.typeFilter.set('');
    this.readinessFilter.set('');
    this.ruleSetIdFilter.set(null);
    if (this.route.snapshot.queryParamMap.has('ruleSetId')) {
      void this.router.navigate([], {
        relativeTo: this.route,
        queryParams: { ruleSetId: null },
        queryParamsHandling: 'merge',
      });
      return;
    }
    this.reload(0);
  }

  onPageChange(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  onRowClick(row: LibraryTableRow): void {
    const entry = this.service.libraryEntries().find((item) => item.id === row.id);
    if (!entry) {
      return;
    }
    this.dialog.open(RuleInspectDialogComponent, {
      width: '640px',
      data: { entry },
    });
  }

  private reload(page = 0, size = this.pagination().size || 20): void {
    const query: RuleLibraryQuery = {
      q: this.queryText(),
      owner: this.owner(),
      applicability: this.applicability(),
      effectiveDate: this.effectiveDate(),
      status: this.statusFilter(),
      ruleType: this.typeFilter(),
      readiness: this.readinessFilter(),
      ruleSetId: this.ruleSetIdFilter(),
      page,
      size,
    };
    this.service.searchLibrary(query);
  }
}

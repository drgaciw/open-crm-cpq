import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { PageEvent } from '@angular/material/paginator';
import { Subject, takeUntil } from 'rxjs';
import {
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  PageHeaderComponent,
  StatusBadgeComponent,
  TableColumn,
  listViewMeta,
} from '@frontend/shared-ui';
import { PaginationMeta } from '@frontend/shared-models';
import { AmendmentApiError, AmendmentSummaryDto } from '../lifecycle-amendment.models';
import { LifecycleAmendmentService, extractAmendmentError } from '../lifecycle-amendment.service';

interface AmendmentRow {
  id: string;
  provisionalNumber: string;
  amendmentNumber: string;
  documentKind: string;
  status: string;
  signaturePolicy: string;
  actionDate: string;
  contractEffectiveDate: string;
}

const SIGNATURE_POLICY_LABELS: Record<string, string> = {
  CLICK_THROUGH: 'Click-through',
  NOT_REQUIRED: 'Not required',
};

/**
 * DRG-537 amend-first amendment document list for a contract (`/contracts/:id/amendments`).
 * Fail-closed on 401/403/404/503 without inventing fallback rows.
 */
@Component({
  selector: 'cpq-amendment-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatIconModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    StatusBadgeComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="contract" tone="teal" icon="description" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Contract Amendments"
        [subtitle]="headerSubtitle()"
      >
        <div actions class="header-actions">
          <button
            mat-flat-button
            color="primary"
            type="button"
            data-testid="start-amendment-btn"
            [disabled]="!canStart()"
            [attr.aria-describedby]="startReasonId()"
            (click)="startAmendment()"
          >
            <mat-icon aria-hidden="true">add</mat-icon>
            Start amendment
          </button>
          <button mat-stroked-button type="button" (click)="backToContract()">
            <mat-icon aria-hidden="true">arrow_back</mat-icon>
            Back to contract
          </button>
        </div>
      </app-page-header>

      <div #region class="list-region" role="region" tabindex="-1" aria-label="Amendment documents">
      <p
        class="loading-status"
        role="status"
        id="amendment-list-status"
        data-testid="amendment-list-status"
      >{{ loading() ? 'Loading amendment documents…' : '' }}</p>

      @if (error(); as err) {
        <div class="error-banner" role="alert" data-testid="amendment-list-error">
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <div class="error-copy" id="amendment-list-error-copy">
            @if (err.errorCode) {
              <strong>{{ err.errorCode }}</strong>
            }
            <span>{{ err.message }}</span>
          </div>
          <button mat-button type="button" (click)="retry()">Retry</button>
        </div>
      }

      @if (!loading() && !error() && rows().length === 0) {
        <app-empty-state
          icon="description"
          title="No amendment documents"
          message="This contract has no original and no amendments in the document list."
          actionLabel="Start amendment"
          (action)="startAmendment()"
        />
      } @else if (!error() && rows().length > 0) {
        <div class="summary-status-strip" aria-label="Document summary">
          <span class="summary-count">{{ rows().length }} document(s) shown</span>
          @if (latestStatus(); as status) {
            <app-status-badge [status]="status" type="quote" />
          }
        </div>
        <app-data-table
          [columns]="columns"
          [data]="rows()"
          [loading]="loading()"
          [pagination]="pagination()"
          tableLabel="Amendment documents"
          (pageChange)="onPage($event)"
          (rowClick)="openAmendment($event)"
        />
      }
      </div>
    </app-list-view>
  `,
  styles: [
    `
      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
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
      .error-copy {
        display: flex;
        flex-wrap: wrap;
        gap: 6px;
        flex: 1;
      }
      .loading-status {
        margin: var(--crm-space-lg, 16px) var(--crm-space-xl, 24px);
      }
      .loading-status:empty {
        margin: 0;
      }
      .summary-status-strip {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-sm, 8px);
        font-size: 13px;
        color: var(--crm-color-muted, #5c5c5c);
      }
    `,
  ],
})
export class AmendmentListComponent implements OnInit {
  private readonly service = inject(LifecycleAmendmentService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly superseded = new Subject<void>();

  readonly columns: TableColumn[] = [
    { key: 'provisionalNumber', header: 'Provisional #', sortable: false },
    { key: 'amendmentNumber', header: 'Amendment #', sortable: false },
    { key: 'documentKind', header: 'Document kind', sortable: false },
    { key: 'status', header: 'Status', type: 'badge', badgeType: 'quote', sortable: false },
    { key: 'signaturePolicy', header: 'Signature policy', sortable: false },
    { key: 'actionDate', header: 'Action date', sortable: false },
    { key: 'contractEffectiveDate', header: 'Effective date', sortable: false },
  ];

  readonly contractId = signal<string>('');
  readonly amendments = signal<AmendmentSummaryDto[]>([]);
  readonly loading = signal(false);
  readonly error = signal<AmendmentApiError | null>(null);
  readonly canStart = computed(() => !!this.contractId() && !this.loading() && !this.error());
  readonly startReasonId = computed(() => {
    if (this.error()) {
      return 'amendment-list-error-copy';
    }
    return this.loading() ? 'amendment-list-status' : null;
  });
  private readonly region = viewChild.required<ElementRef<HTMLElement>>('region');
  readonly pagination = signal<PaginationMeta>({
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });

  readonly rows = computed<AmendmentRow[]>(() => this.amendments().map((item) => this.toRow(item)));
  readonly latestStatus = computed<string | null>(() => this.amendments()[0]?.status ?? null);
  readonly headerSubtitle = computed(() =>
    this.contractId()
      ? `Contract ${this.contractId()} · Amend-first lifecycle documents`
      : 'Amend-first lifecycle documents',
  );
  /** Blank while the count is unknown, so the live meta line never claims "0 items". */
  readonly listMeta = computed(() =>
    this.error() || (this.loading() && this.rows().length === 0)
      ? ''
      : listViewMeta(Math.max(this.pagination().totalElements, this.rows().length)),
  );

  ngOnInit(): void {
    const id = this.route.snapshot.paramMap.get('id') ?? '';
    this.contractId.set(id);
    if (!id) {
      this.error.set({
        status: 400,
        errorCode: 'INVALID_CONTRACT_ID',
        message: 'A contract identifier is required to list amendments.',
      });
      return;
    }
    this.reload();
  }

  reload(page = this.pagination().page, size = this.pagination().size): void {
    const id = this.contractId();
    if (!id) {
      return;
    }
    this.superseded.next();
    this.loading.set(true);
    this.error.set(null);
    this.service
      .listByContract(id, page, size)
      .pipe(takeUntil(this.superseded), takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.amendments.set(res.content);
          this.pagination.set({
            page: res.page,
            size: res.size,
            totalElements: res.totalElements,
            totalPages: res.totalPages,
          });
          this.loading.set(false);
        },
        error: (err: unknown) => {
          this.amendments.set([]);
          this.error.set(extractAmendmentError(err, 'Amendment documents could not be loaded.'));
          this.loading.set(false);
        },
      });
  }

  retry(): void {
    // The Retry button is removed with the error banner; keep focus in the list.
    this.region().nativeElement.focus();
    this.reload();
  }

  onPage(event: PageEvent): void {
    this.reload(event.pageIndex, event.pageSize);
  }

  openAmendment(row: AmendmentRow): void {
    void this.router.navigate(['/contracts', this.contractId(), 'amendments', row.id], { queryParamsHandling: 'preserve' });
  }

  startAmendment(): void {
    if (!this.canStart()) {
      return;
    }
    void this.router.navigate(['/contracts', this.contractId(), 'amendments', 'new'], { queryParamsHandling: 'preserve' });
  }

  /** Contract detail is keyed by the numeric subscription id, not the contract header UUID. */
  backToContract(): void {
    const raw = this.route.snapshot.queryParamMap.get('subscriptionId') ?? '';
    const id = /^[1-9]\d*$/.test(raw) ? Number(raw) : NaN;
    void this.router.navigate(Number.isSafeInteger(id) ? ['/contracts', id] : ['/contracts']);
  }

  private toRow(item: AmendmentSummaryDto): AmendmentRow {
    const dash = (value: string | null | undefined) => (value && value.trim() ? value : '—');
    const policy = item.signaturePolicy
      ? (SIGNATURE_POLICY_LABELS[item.signaturePolicy] ?? item.signaturePolicy)
      : '—';
    return {
      id: item.id,
      provisionalNumber: dash(item.provisionalNumber),
      amendmentNumber: dash(item.amendmentNumber),
      documentKind: dash(item.documentKind ?? 'AMENDMENT'),
      status: item.status,
      signaturePolicy: policy,
      actionDate: dash(item.actionDate),
      contractEffectiveDate: dash(item.contractEffectiveDate),
    };
  }
}

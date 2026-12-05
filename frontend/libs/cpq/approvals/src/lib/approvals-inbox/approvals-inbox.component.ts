import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import {
  ConfirmDialogComponent,
  DataTableCellDefDirective,
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  APPROVAL_TIER_LABELS,
  ApprovalRequestDto,
  ApprovalTier,
  CRM_STATUS_TONES,
  CrmStatusTone,
  CrmStatusToneName,
} from '@frontend/shared-models';
import { ApprovalService } from '../approval.service';
import {
  ApprovalRejectDialogComponent,
  ApprovalRejectDialogData,
  ApprovalRejectResult,
} from '../approval-reject-dialog/approval-reject-dialog.component';

/** Tier pill tones: escalation reads info → warning → accent (CRM_STATUS_TONES, contract §4). */
const TIER_TONES: Record<ApprovalTier, CrmStatusToneName> = {
  DEAL_DESK: 'info',
  SALES_VP: 'warning',
  CFO: 'accent',
};

/** One inbox row; `request` is the DTO the row actions act on. */
interface ApprovalTableRow {
  id: number;
  quoteId: number;
  tier: string;
  tierTone: CrmStatusTone;
  requestedBy: string;
  requestedAt: string | null;
  comments: string;
  actions: string;
  request: ApprovalRequestDto;
}

function httpErrorMessage(err: unknown): string {
  const e = err as {
    errorCode?: string;
    error?: { message?: string; errorCode?: string };
    message?: string;
  } | null;
  const code = e?.errorCode || e?.error?.errorCode;
  const message = e?.error?.message || e?.message || 'An error occurred';
  if (code) {
    return `${message} [${code}]`;
  }
  return message;
}

@Component({
  selector: 'cpq-approvals-inbox',
  standalone: true,
  imports: [
    DatePipe,
    RouterLink,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    ListViewComponent,
    PageHeaderComponent,
    DataTableComponent,
    DataTableCellDefDirective,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="quote" tone="warning" icon="fact_check" [meta]="listMeta()">
      <app-page-header
        listViewHeader
        title="Approvals"
        subtitle="Pending quote approvals via quote-service BFF"
      >
        <div actions>
          <button
            mat-stroked-button
            type="button"
            (click)="refresh()"
            [disabled]="loading() || actionBusy()"
          >
            <mat-icon>refresh</mat-icon>
            Refresh
          </button>
        </div>
      </app-page-header>

      @if (error(); as err) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ err }}</span>
          <button mat-button type="button" (click)="clearError()">Dismiss</button>
          <button mat-button type="button" (click)="refresh()">Retry</button>
        </div>
      }

      @if (actionError(); as actionErr) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ actionErr }}</span>
          <button mat-button type="button" (click)="clearActionError()">
            Dismiss
          </button>
        </div>
      }

      @if (loading() && pending().length === 0) {
        <div class="loading" role="status" aria-live="polite">
          <mat-spinner diameter="40" aria-label="Loading approvals" />
        </div>
      } @else if (!loading() && isEmpty()) {
        <app-empty-state
          icon="fact_check"
          title="No pending approvals"
          message="Approvals waiting for a decision will appear here."
        />
      } @else if (pending().length > 0) {
        <app-data-table
          [columns]="columns"
          [data]="tableRows()"
          [loading]="loading()"
          [clickable]="false"
          tableLabel="Pending approvals"
        >
          <ng-template appDataTableCell="quoteId" let-row>
            <a
              class="quote-link"
              [routerLink]="['/quotes', row.quoteId]"
              (click)="$event.stopPropagation()"
            >
              Quote {{ row.quoteId }}
            </a>
          </ng-template>

          <ng-template appDataTableCell="tier" let-row>
            <span
              class="tier-pill"
              [style.--tier-pill-fill]="row.tierTone.container"
              [style.--tier-pill-tone]="row.tierTone.ink"
              >{{ row.tier }}</span
            >
          </ng-template>

          <ng-template appDataTableCell="requestedAt" let-row>
            {{ row.requestedAt ? (row.requestedAt | date: 'medium') : '—' }}
          </ng-template>

          <ng-template appDataTableCell="actions" let-row>
            <div class="row-actions">
              <button
                mat-flat-button
                color="primary"
                type="button"
                (click)="onApprove(row.request)"
                [disabled]="actionBusy()"
                [attr.aria-label]="'Approve approval #' + row.id + ' for quote ' + row.quoteId"
                aria-haspopup="dialog"
              >
                <mat-icon>check</mat-icon>
                Approve
              </button>
              <button
                mat-flat-button
                color="warn"
                type="button"
                (click)="onReject(row.request)"
                [disabled]="actionBusy()"
                [attr.aria-label]="'Reject approval #' + row.id + ' for quote ' + row.quoteId"
                aria-haspopup="dialog"
              >
                <mat-icon>close</mat-icon>
                Reject
              </button>
              <button
                mat-button
                type="button"
                (click)="openQuote(row.quoteId)"
                [disabled]="actionBusy()"
                [attr.aria-label]="'Open quote ' + row.quoteId"
              >
                <mat-icon>open_in_new</mat-icon>
                Open quote
              </button>
            </div>
          </ng-template>
        </app-data-table>
      }
    </app-list-view>
  `,
  styles: [
    `
      /* SLDS 2 contract (docs/design/UI-CRM-SLDS-design-contract.md): tokens only (§2, §3). */
      .error-banner {
        display: flex;
        align-items: center;
        flex-wrap: wrap;
        gap: var(--crm-space-sm, 8px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .loading {
        display: flex;
        justify-content: center;
        padding: var(--crm-space-xxl, 32px) var(--crm-space-lg, 16px);
        border-top: 1px solid var(--crm-color-line, #e5e5e5);
      }

      /* Record-link cell (§5.4): brand, brand-strong + underline on hover. */
      .quote-link {
        color: var(--crm-color-brand, #066afe);
        text-decoration: none;
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .quote-link:hover {
        color: var(--crm-color-brand-strong, #0250d9);
        text-decoration: underline;
      }

      /* Status pill per §5.8: 22px, badge radius, sm(8) sides, 12px / 600 ink, tone fill + 35% tone inset. */
      .tier-pill {
        display: inline-flex;
        align-items: center;
        height: 22px;
        padding: 0 var(--crm-space-sm, 8px);
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--tier-pill-fill);
        box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--tier-pill-tone) 35%, transparent);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        line-height: 18px;
        color: var(--crm-color-ink, #181818);
        white-space: nowrap;
      }

      /* Row actions (§5.5): Approve brand, Reject destructive, Open quote text; sm(8) gap. */
      .row-actions {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        padding: var(--crm-space-xs, 4px) 0;
      }
    `,
  ],
})
export class ApprovalsInboxComponent implements OnInit {
  readonly approvalService = inject(ApprovalService);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);

  /** Headers are fixed by the UAT spec (e2e/uat/specs/approvals.mjs `tables[0].columns`). */
  readonly columns: TableColumn[] = [
    { key: 'id', header: 'ID', sortable: false },
    { key: 'quoteId', header: 'Quote', sortable: false },
    { key: 'tier', header: 'Tier', sortable: false },
    { key: 'requestedBy', header: 'Requested by', sortable: false },
    { key: 'requestedAt', header: 'Requested', sortable: false },
    { key: 'comments', header: 'Comments', sortable: false },
    { key: 'actions', header: 'Actions', sortable: false },
  ];

  readonly actionBusy = signal(false);
  readonly actionError = signal<string | null>(null);

  readonly pending = computed(() => this.approvalService.pending());
  readonly loading = computed(() => this.approvalService.loading());
  readonly error = computed(() => this.approvalService.error());
  readonly isEmpty = computed(() => this.approvalService.isEmpty());

  readonly tableRows = computed<ApprovalTableRow[]>(() =>
    this.pending().map((request) => this.toRow(request)),
  );

  readonly listMeta = computed(() => listViewMeta(this.pending().length));

  ngOnInit(): void {
    this.refresh();
  }

  refresh(): void {
    this.clearActionError();
    this.approvalService.listPending();
  }

  clearError(): void {
    this.approvalService.error.set(null);
  }

  clearActionError(): void {
    this.actionError.set(null);
  }

  tierLabel(tier: ApprovalTier): string {
    return APPROVAL_TIER_LABELS[tier] ?? tier;
  }

  openQuote(quoteId: number): void {
    void this.router.navigate(['/quotes', quoteId]);
  }

  onApprove(row: ApprovalRequestDto): void {
    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Approve request',
        message: `Approve approval #${row.id} for quote ${row.quoteId} (${this.tierLabel(row.tier)})?`,
        confirmText: 'Approve',
        cancelText: 'Cancel',
        confirmColor: 'primary' as const,
      },
    });
    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.runAction(() => this.approvalService.approve(row.id));
    });
  }

  onReject(row: ApprovalRequestDto): void {
    const ref = this.dialog.open(ApprovalRejectDialogComponent, {
      width: '440px',
      data: { approvalId: row.id, quoteId: row.quoteId } satisfies ApprovalRejectDialogData,
    });
    ref.afterClosed().subscribe((result?: ApprovalRejectResult) => {
      if (!result) {
        return;
      }
      const trimmed = result.comments.trim();
      this.runAction(() =>
        this.approvalService.reject(
          row.id,
          trimmed ? { comments: trimmed } : {},
        ),
      );
    });
  }

  private toRow(request: ApprovalRequestDto): ApprovalTableRow {
    return {
      id: request.id,
      quoteId: request.quoteId,
      tier: this.tierLabel(request.tier),
      tierTone: CRM_STATUS_TONES[TIER_TONES[request.tier] ?? 'neutral'],
      requestedBy: request.requestedBy || '—',
      requestedAt: request.requestedAt || request.createdAt || null,
      comments: request.comments || '—',
      actions: '',
      request,
    };
  }

  private runAction(
    factory: () => ReturnType<ApprovalService['approve']>,
  ): void {
    this.clearActionError();
    this.actionBusy.set(true);
    factory().subscribe({
      next: () => this.actionBusy.set(false),
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }
}

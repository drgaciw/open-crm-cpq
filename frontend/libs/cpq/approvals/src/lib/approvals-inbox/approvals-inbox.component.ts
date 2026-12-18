import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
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
  ApprovalHistoryEntryDto,
  ApprovalRequestDto,
  ApprovalTier,
  CRM_STATUS_TONES,
  CrmStatusTone,
  CrmStatusToneName,
  isApprovalTier,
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
  slaDeadline: string | null;
  slaOverdue: boolean;
  escalatedFromLabel: string | null;
  escalationTooltip: string | null;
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

function formatTierName(tier: string): string {
  return isApprovalTier(tier) ? APPROVAL_TIER_LABELS[tier] : tier;
}

function isPastDeadline(iso: string | null | undefined, nowMs: number): boolean {
  if (!iso) {
    return false;
  }
  const parsed = Date.parse(iso);
  return Number.isFinite(parsed) && parsed < nowMs;
}

@Component({
  selector: 'cpq-approvals-inbox',
  standalone: true,
  imports: [
    DatePipe,
    FormsModule,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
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
            <div class="tier-cell">
              <span
                class="tier-pill"
                [style.--tier-pill-fill]="row.tierTone.container"
                [style.--tier-pill-tone]="row.tierTone.ink"
                >{{ row.tier }}</span
              >
              @if (row.escalatedFromLabel) {
                <span
                  class="escalation-badge"
                  data-testid="escalation-badge"
                  [attr.title]="row.escalationTooltip"
                >
                  Escalated from {{ row.escalatedFromLabel }}
                </span>
              }
            </div>
          </ng-template>

          <ng-template appDataTableCell="requestedAt" let-row>
            <div class="requested-cell">
              <span>{{ row.requestedAt ? (row.requestedAt | date: 'medium') : '—' }}</span>
              @if (row.slaDeadline) {
                <span class="sla-meta" data-testid="sla-deadline">
                  SLA: {{ row.slaDeadline | date: 'short' }}
                  @if (row.slaOverdue) {
                    <span class="sla-overdue-badge" data-testid="sla-overdue-badge">
                      Overdue
                    </span>
                  }
                </span>
              }
            </div>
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
              <button
                mat-button
                type="button"
                data-testid="toggle-approval-details"
                (click)="toggleDetails(row.request)"
                [disabled]="actionBusy()"
                [attr.aria-label]="'History and comments for approval #' + row.id + ' for quote ' + row.quoteId"
                [attr.aria-expanded]="selectedApproval()?.id === row.id"
              >
                <mat-icon>forum</mat-icon>
                History
              </button>
            </div>
          </ng-template>
        </app-data-table>

        @if (selectedApproval(); as selected) {
          <section
            class="detail-panel"
            data-testid="approval-detail-panel"
            aria-label="Approval history and comments"
          >
            <div class="detail-panel-header">
              <div>
                <h2 class="detail-title">
                  Approval #{{ selected.id }} · Quote {{ selected.quoteId }} ({{ tierLabel(selected.tier) }})
                </h2>
                <div class="detail-meta">
                  @if (selected.slaDeadline) {
                    <span>
                      SLA deadline: {{ selected.slaDeadline | date: 'medium' }}
                    </span>
                  }
                  @if (selected.escalatedFromTier) {
                    <span>
                      · Escalated from {{ formatTier(selected.escalatedFromTier) }}
                      @if (selected.escalationPath) {
                        ({{ selected.escalationPath }})
                      }
                    </span>
                  }
                </div>
              </div>
              <button
                mat-button
                type="button"
                data-testid="close-approval-details"
                (click)="closeDetails()"
              >
                <mat-icon>close</mat-icon>
                Close
              </button>
            </div>

            @if (historyError(); as histErr) {
              <div class="error-banner" role="alert" data-testid="approval-history-error">
                <mat-icon>error_outline</mat-icon>
                <span>{{ histErr }}</span>
              </div>
            }

            @if (historyLoading()) {
              <div class="detail-loading" role="status">
                <mat-spinner diameter="24" aria-label="Loading approval history" />
                <span>Loading approval history…</span>
              </div>
            } @else if (historyEntries().length === 0) {
              <p class="empty-history" data-testid="approval-history-empty">
                No history or comments recorded yet for Quote {{ selected.quoteId }}.
              </p>
            } @else {
              <ol class="history-list" data-testid="approval-history-list">
                @for (entry of historyEntries(); track entry.id) {
                  <li class="history-item" data-testid="approval-history-item">
                    <div class="history-item-head">
                      <span class="history-kind">{{ entry.eventName || entry.kind }}</span>
                      @if (entry.fromTier && entry.toTier) {
                        <span class="history-tiers">
                          {{ formatTier(entry.fromTier) }} → {{ formatTier(entry.toTier) }}
                        </span>
                      }
                      <span class="history-actor">{{ entry.actorId || 'Reviewer' }}</span>
                      <span class="history-time">{{ entry.occurredAt | date: 'short' }}</span>
                    </div>
                    @if (entry.body) {
                      <p class="history-body">{{ entry.body }}</p>
                    }
                  </li>
                }
              </ol>
            }

            <form
              class="comment-form"
              (ngSubmit)="submitComment()"
              data-testid="approval-comment-form"
            >
              <mat-form-field appearance="outline" class="comment-field">
                <mat-label>Add deal-desk comment</mat-label>
                <textarea
                  matInput
                  rows="2"
                  name="approvalComment"
                  data-testid="approval-comment-input"
                  [ngModel]="commentDraft()"
                  (ngModelChange)="commentDraft.set($event)"
                  placeholder="Share pricing context or ask a question…"
                  [disabled]="commentSubmitting()"
                ></textarea>
              </mat-form-field>
              @if (commentError(); as cErr) {
                <div class="error-banner" role="alert" data-testid="approval-comment-error">
                  <mat-icon>error_outline</mat-icon>
                  <span>{{ cErr }}</span>
                </div>
              }
              <div class="comment-actions">
                <button
                  mat-flat-button
                  color="primary"
                  type="submit"
                  data-testid="approval-comment-submit"
                  [disabled]="commentSubmitting() || !commentDraft().trim()"
                >
                  <mat-icon>send</mat-icon>
                  Post comment
                </button>
              </div>
            </form>
          </section>
        }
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

      .tier-cell,
      .requested-cell {
        display: flex;
        flex-direction: column;
        align-items: flex-start;
        gap: var(--crm-space-xs, 4px);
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

      .escalation-badge {
        display: inline-flex;
        align-items: center;
        padding: 1px var(--crm-space-sm, 8px);
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--crm-color-warning-container, #fff3cd);
        color: var(--crm-color-ink, #181818);
        font-size: var(--crm-font-size-xs, 0.75rem);
        font-weight: var(--crm-font-weight-semibold, 600);
        white-space: nowrap;
      }

      .sla-meta {
        display: inline-flex;
        align-items: center;
        gap: var(--crm-space-xs, 4px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
        white-space: nowrap;
      }

      .sla-overdue-badge {
        display: inline-flex;
        align-items: center;
        padding: 0 6px;
        border-radius: var(--crm-radius-badge, 15rem);
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      /* Row actions (§5.5): Approve brand, Reject destructive, Open quote text; sm(8) gap. */
      .row-actions {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        padding: var(--crm-space-xs, 4px) 0;
      }

      .detail-panel {
        margin: var(--crm-space-md, 12px) var(--crm-space-lg, 16px) var(--crm-space-lg, 16px);
        padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
        border: 1px solid var(--crm-color-line, #e5e5e5);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-surface, #ffffff);
      }

      .detail-panel-header {
        display: flex;
        justify-content: space-between;
        align-items: flex-start;
        gap: var(--crm-space-md, 12px);
        margin-bottom: var(--crm-space-md, 12px);
      }

      .detail-title {
        margin: 0;
        font-size: var(--crm-font-size-md, 1rem);
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .detail-meta {
        margin-top: var(--crm-space-xs, 4px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .detail-loading {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        padding: var(--crm-space-sm, 8px) 0;
      }

      .empty-history {
        color: var(--crm-color-ink-muted, #5c5c5c);
        font-size: var(--crm-font-size-sm, 0.8125rem);
        margin: var(--crm-space-sm, 8px) 0;
      }

      .history-list {
        list-style: none;
        padding: 0;
        margin: 0 0 var(--crm-space-md, 12px);
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-sm, 8px);
      }

      .history-item {
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-sm, 4px);
        background: var(--crm-color-surface-subtle, #f7f8fa);
      }

      .history-item-head {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-xs, 0.75rem);
        color: var(--crm-color-ink-muted, #5c5c5c);
      }

      .history-kind {
        font-weight: var(--crm-font-weight-semibold, 600);
        color: var(--crm-color-ink, #181818);
      }

      .history-tiers {
        font-weight: var(--crm-font-weight-semibold, 600);
      }

      .history-body {
        margin: var(--crm-space-xs, 4px) 0 0;
        font-size: var(--crm-font-size-sm, 0.8125rem);
      }

      .comment-form {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-sm, 8px);
      }

      .comment-field {
        width: 100%;
      }

      .comment-actions {
        display: flex;
        justify-content: flex-end;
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

  readonly selectedApproval = signal<ApprovalRequestDto | null>(null);
  readonly historyEntries = signal<ApprovalHistoryEntryDto[]>([]);
  readonly historyLoading = signal(false);
  readonly historyError = signal<string | null>(null);
  readonly commentDraft = signal('');
  readonly commentSubmitting = signal(false);
  readonly commentError = signal<string | null>(null);

  readonly pending = computed(() => this.approvalService.pending());
  readonly loading = computed(() => this.approvalService.loading());
  readonly error = computed(() => this.approvalService.error());
  readonly isEmpty = computed(() => this.approvalService.isEmpty());

  readonly tableRows = computed<ApprovalTableRow[]>(() => {
    const nowMs = Date.now();
    return this.pending().map((request) => this.toRow(request, nowMs));
  });

  readonly listMeta = computed(() => {
    const count = this.pending().length;
    return count > 0 || this.isEmpty() ? listViewMeta(count) : '';
  });

  ngOnInit(): void {
    this.refresh();
  }

  refresh(): void {
    this.clearActionError();
    if (typeof this.approvalService.listInbox === 'function') {
      this.approvalService.listInbox();
    } else {
      this.approvalService.listPending();
    }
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

  formatTier(tier: string): string {
    return formatTierName(tier);
  }

  openQuote(quoteId: number): void {
    void this.router.navigate(['/quotes', quoteId]);
  }

  toggleDetails(row: ApprovalRequestDto): void {
    if (this.selectedApproval()?.id === row.id) {
      this.closeDetails();
      return;
    }
    this.selectedApproval.set(row);
    this.historyEntries.set([]);
    this.historyError.set(null);
    this.commentError.set(null);
    this.commentDraft.set('');
    this.loadHistory(row.quoteId);
  }

  closeDetails(): void {
    this.selectedApproval.set(null);
    this.historyEntries.set([]);
    this.historyError.set(null);
    this.commentError.set(null);
    this.commentDraft.set('');
  }

  submitComment(): void {
    const selected = this.selectedApproval();
    const body = this.commentDraft().trim();
    if (!selected || !body || this.commentSubmitting()) {
      return;
    }
    this.commentError.set(null);
    this.commentSubmitting.set(true);
    this.approvalService.addComment(selected.quoteId, selected.id, body).subscribe({
      next: (entry) => {
        this.commentSubmitting.set(false);
        this.commentDraft.set('');
        this.historyEntries.update((existing) => [...existing, entry]);
      },
      error: (err) => {
        this.commentSubmitting.set(false);
        this.commentError.set(httpErrorMessage(err));
      },
    });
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
      this.runAction(() => this.approvalService.approve(row.id), row.id);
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
      this.runAction(
        () =>
          this.approvalService.reject(
            row.id,
            trimmed ? { comments: trimmed } : {},
          ),
        row.id,
      );
    });
  }

  private loadHistory(quoteId: number): void {
    this.historyLoading.set(true);
    this.approvalService.getHistory(quoteId).subscribe({
      next: (entries) => {
        this.historyLoading.set(false);
        this.historyEntries.set(entries ?? []);
      },
      error: (err) => {
        this.historyLoading.set(false);
        this.historyError.set(httpErrorMessage(err));
      },
    });
  }

  private toRow(request: ApprovalRequestDto, nowMs: number): ApprovalTableRow {
    const slaDeadline = request.slaDeadline ?? null;
    const escalatedFromLabel = request.escalatedFromTier
      ? formatTierName(request.escalatedFromTier)
      : null;
    const escalationTooltip = request.escalationPath
      ? `Escalation path: ${request.escalationPath}`
      : escalatedFromLabel
        ? `Escalated from ${escalatedFromLabel}`
        : null;

    return {
      id: request.id,
      quoteId: request.quoteId,
      tier: this.tierLabel(request.tier),
      tierTone: CRM_STATUS_TONES[TIER_TONES[request.tier] ?? 'neutral'],
      requestedBy: request.requestedBy || '—',
      requestedAt: request.requestedAt || request.createdAt || null,
      slaDeadline,
      slaOverdue: isPastDeadline(slaDeadline, nowMs),
      escalatedFromLabel,
      escalationTooltip,
      comments: request.comments || '—',
      actions: '',
      request,
    };
  }

  private runAction(
    factory: () => ReturnType<ApprovalService['approve']>,
    decidedId: number,
  ): void {
    this.clearActionError();
    this.actionBusy.set(true);
    factory().subscribe({
      next: () => {
        this.actionBusy.set(false);
        if (this.selectedApproval()?.id === decidedId) {
          this.closeDetails();
        }
      },
      error: (err) => {
        this.actionBusy.set(false);
        this.actionError.set(httpErrorMessage(err));
      },
    });
  }
}

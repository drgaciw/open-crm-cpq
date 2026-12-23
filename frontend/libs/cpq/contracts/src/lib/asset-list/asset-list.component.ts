import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Router } from '@angular/router';
import { catchError, forkJoin, of } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import {
  ConfirmDialogComponent,
  ConfirmDialogData,
  DataTableCellDefDirective,
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import {
  ASSET_STATUS_LABELS,
  AssetDto,
  SubscriptionDto,
  SubscriptionStatus,
} from '@frontend/shared-models';
import {
  ContractService,
  SubscriptionLifecycleAction,
  extractLifecycleError,
  isAccessDenied,
} from '../contract.service';
import { AssetHistoryDrawerComponent } from '../asset-history-drawer/asset-history-drawer.component';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Flat row for DataTable; carries linked subscription metadata for lifecycle & amendment actions. */
interface AssetRow {
  id: AssetDto['id'];
  asset: AssetDto;
  productRef: string;
  accountId: string;
  quantity: string;
  status: string;
  effectiveStart: string;
  effectiveEnd: string;
  subscriptionId: number | null;
  subscriptionStatus: SubscriptionStatus | null;
  contractId: string | null;
}

interface PendingRowAction {
  subscriptionId: number;
  action: SubscriptionLifecycleAction;
}

const ROW_ACTION_META: Record<
  SubscriptionLifecycleAction,
  {
    verb: string;
    title: string;
    message: (subId: number) => string;
    confirmText: string;
    confirmColor: 'primary' | 'warn';
    successMessage: (subId: number) => string;
  }
> = {
  activate: {
    verb: 'activate',
    title: 'Activate linked subscription',
    message: (subId) => `Activate subscription #${subId}? Billing and assets on this contract will become active.`,
    confirmText: 'Activate',
    confirmColor: 'primary',
    successMessage: (subId) => `Subscription #${subId} activated.`,
  },
  suspend: {
    verb: 'suspend',
    title: 'Suspend linked subscription',
    message: (subId) =>
      `Suspend subscription #${subId}? This applies to the linked subscription (per-asset suspend awaits DRG-903).`,
    confirmText: 'Suspend',
    confirmColor: 'warn',
    successMessage: (subId) => `Subscription #${subId} suspended.`,
  },
  cancel: {
    verb: 'terminate',
    title: 'Terminate linked subscription',
    message: (subId) =>
      `Cancel and terminate subscription #${subId}? This lifecycle transition cannot be undone.`,
    confirmText: 'Terminate',
    confirmColor: 'warn',
    successMessage: (subId) => `Subscription #${subId} terminated.`,
  },
};

/**
 * Installed base (`/assets`, DRG-761 + DRG-904).
 * Requires InstalledBase.Read (403 otherwise). Lifecycle controls (`Activate`, `Suspend`, `Terminate`)
 * operate on the linked subscription (`POST /api/v1/subscriptions/{id}/{activate,suspend,cancel}`);
 * per-asset suspend awaits DRG-903. Includes direct Amendments navigation via `contractId` and
 * read-only Asset History & Supersede-Chain inspection drawer.
 */
@Component({
  selector: 'cpq-asset-list',
  standalone: true,
  imports: [
    MatButtonModule,
    MatIconModule,
    DataTableCellDefDirective,
    DataTableComponent,
    EmptyStateComponent,
    ListViewComponent,
    PageHeaderComponent,
    AssetHistoryDrawerComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="asset" tone="warning" icon="inventory_2" [meta]="listMeta()">
      <app-page-header listViewHeader title="Assets" subtitle="Installed base: what customers own under their contracts" />

      <div role="status" data-testid="asset-lifecycle-status">
        @if (lifecycleFeedback(); as feedback) {
          <div class="status-banner" data-testid="asset-lifecycle-feedback">
            <mat-icon aria-hidden="true">check_circle</mat-icon>
            <span>{{ feedback }}</span>
          </div>
        }
      </div>

      @if (lifecycleError(); as errMsg) {
        <div class="error-banner" role="alert" data-testid="asset-lifecycle-error">
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <span>{{ errMsg }}</span>
        </div>
      }

      <div #assetContent role="group" aria-label="Asset list" tabindex="-1">
      <div role="status" data-testid="asset-load-status">
        @if (state() === 'loading') {
          <p class="note">Loading assets…</p>
        }
      </div>
      @switch (state()) {
        @case ('loading') {}
        @case ('denied') {
          <div class="notice" role="status">
            <mat-icon aria-hidden="true">lock</mat-icon>
            <div>
              <p><strong>Viewing assets requires the InstalledBase.Read role.</strong></p>
              <p>Your account does not have it. Ask an administrator to assign it.</p>
            </div>
          </div>
        }
        @case ('failed') {
          <div class="error-banner" role="alert">
            <mat-icon aria-hidden="true">error_outline</mat-icon>
            <span>Assets could not be loaded.</span>
            <button mat-button type="button" (click)="retry()">Retry</button>
          </div>
        }
        @default {
          @if (rows().length === 0) {
            <app-empty-state
              icon="inventory_2"
              title="No assets yet"
              message="Assets are created when a contract is activated."
            />
          } @else {
            <p class="helper-note" data-testid="asset-lifecycle-helper">
              Lifecycle actions apply to the linked subscription; per-asset suspend awaits DRG-903.
            </p>
            @if (hasUnlinkedRow()) {
              <p class="helper-note" id="asset-amendments-reason">
                Amendments require a linked CAM contract header UUID.
              </p>
            }
            @for (reason of rowActionReasons(); track reason.id) {
              <p class="helper-note" [id]="reason.id">{{ reason.text }}</p>
            }
            <app-data-table
              [columns]="columns"
              [data]="rows()"
              [clickable]="false"
              tableLabel="Assets"
              scrollRegionLabel="Asset columns"
            >
              <ng-template appDataTableCell="subscriptionId" let-row>
                @if (row.subscriptionId !== null) {
                  <button
                    mat-button
                    type="button"
                    [attr.aria-label]="'Open contract ' + row.subscriptionId"
                    (click)="openContract(row.subscriptionId)"
                  >
                    Contract {{ row.subscriptionId }}
                  </button>
                } @else {
                  —
                }
              </ng-template>

              <ng-template appDataTableCell="actions" let-row>
                <div
                  class="row-actions"
                  [attr.aria-busy]="isRowBusy(row) ? 'true' : null"
                >
                  <button
                    mat-button
                    type="button"
                    data-testid="asset-history-btn"
                    [attr.aria-label]="'View history and supersede chain for ' + row.productRef"
                    (click)="openHistory(row.asset)"
                  >
                    History
                  </button>
                  <button
                    mat-button
                    type="button"
                    data-testid="asset-amendments-btn"
                    [attr.aria-label]="'Open amendments for ' + row.productRef"
                    [disabled]="!row.contractId"
                    [attr.aria-describedby]="row.contractId ? null : 'asset-amendments-reason'"
                    [title]="
                      row.contractId
                        ? 'Open contract amendments'
                        : 'Amendments require a linked CAM contract header UUID'
                    "
                    (click)="openAmendments(row.contractId, row.subscriptionId)"
                  >
                    Amendments
                  </button>
                  <button
                    mat-button
                    type="button"
                    data-testid="asset-action-activate"
                    [attr.aria-label]="'Activate subscription for ' + row.productRef"
                    [disabled]="!canRunAction(row, 'activate')"
                    [attr.aria-describedby]="reasonId(row, 'activate')"
                    [title]="actionTooltip(row, 'activate')"
                    (click)="requestLifecycleAction(row, 'activate')"
                  >
                    {{ isActionBusy(row, 'activate') ? 'Activating…' : 'Activate' }}
                  </button>
                  <button
                    mat-button
                    type="button"
                    data-testid="asset-action-suspend"
                    [attr.aria-label]="'Suspend subscription for ' + row.productRef"
                    [disabled]="!canRunAction(row, 'suspend')"
                    [attr.aria-describedby]="reasonId(row, 'suspend')"
                    [title]="actionTooltip(row, 'suspend')"
                    (click)="requestLifecycleAction(row, 'suspend')"
                  >
                    {{ isActionBusy(row, 'suspend') ? 'Suspending…' : 'Suspend' }}
                  </button>
                  <button
                    mat-button
                    color="warn"
                    type="button"
                    data-testid="asset-action-cancel"
                    [attr.aria-label]="'Terminate subscription for ' + row.productRef"
                    [disabled]="!canRunAction(row, 'cancel')"
                    [attr.aria-describedby]="reasonId(row, 'cancel')"
                    [title]="actionTooltip(row, 'cancel')"
                    (click)="requestLifecycleAction(row, 'cancel')"
                  >
                    {{ isActionBusy(row, 'cancel') ? 'Terminating…' : 'Terminate' }}
                  </button>
                </div>
              </ng-template>
            </app-data-table>
          }
        }
      }
      </div>

      <cpq-asset-history-drawer [asset]="selectedAsset()" (closed)="closeHistory()" />
    </app-list-view>
  `,
  styles: [
    `
      .notice {
        display: flex;
        gap: var(--crm-space-md, 12px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
        padding: var(--crm-space-lg, 16px);
        border-radius: var(--crm-radius-md, 8px);
        background: var(--crm-color-neutral-container, #f3f3f3);
        color: var(--crm-color-ink, #181818);
      }
      .notice p {
        margin: 0 0 var(--crm-space-xs, 4px);
      }
      .note {
        margin: 0;
        padding: var(--crm-space-xl, 24px) var(--crm-space-lg, 16px);
        font-size: var(--crm-font-size-sm, 13px);
        color: var(--crm-color-muted, #5c5c5c);
      }
      .helper-note {
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-sm, 8px);
        font-size: var(--crm-font-size-xs, 12px);
        color: var(--crm-color-muted, #5c5c5c);
      }
      .row-actions {
        display: flex;
        flex-wrap: nowrap;
        gap: 4px;
        align-items: center;
      }
      .status-banner {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm, 8px);
        margin: 0 var(--crm-space-lg, 16px) var(--crm-space-md, 12px);
        padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
        border-radius: var(--crm-radius-md, 8px);
        background: #e8f5e9;
        color: #1b5e20;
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
    `,
  ],
})
export class AssetListComponent implements OnInit {
  private readonly service = inject(ContractService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  /** Focus target that outlives the Retry and row buttons which disable or remove themselves. */
  private readonly assetContent = viewChild<ElementRef<HTMLElement>>('assetContent');

  /** Installed-base columns plus lifecycle & history actions. */
  readonly columns: TableColumn[] = [
    { key: 'productRef', header: 'Product', sortable: false },
    { key: 'accountId', header: 'Account', sortable: false },
    { key: 'quantity', header: 'Quantity', sortable: false },
    { key: 'status', header: 'Status', sortable: false },
    { key: 'effectiveStart', header: 'Start', sortable: false },
    { key: 'effectiveEnd', header: 'End', sortable: false },
    { key: 'subscriptionId', header: 'Contract', sortable: false },
    { key: 'actions', header: 'Actions', sortable: false },
  ];

  readonly assets = signal<AssetDto[]>([]);
  readonly subscriptionsById = signal<Record<number, SubscriptionDto>>({});
  readonly state = signal<'loading' | 'ready' | 'denied' | 'failed'>('loading');
  readonly pendingRowAction = signal<PendingRowAction | null>(null);
  readonly lifecycleFeedback = signal<string | null>(null);
  readonly lifecycleError = signal<string | null>(null);
  readonly selectedAsset = signal<AssetDto | null>(null);

  readonly rows = computed<AssetRow[]>(() => this.assets().map((a) => this.toRow(a)));

  /** Item count once the read succeeds; nothing while loading or when the read is refused / fails. */
  readonly listMeta = computed(() => (this.state() === 'ready' ? listViewMeta(this.rows().length) : ''));

  readonly hasUnlinkedRow = computed(() => this.rows().some((row) => !row.contractId));

  /** Visible reasons referenced by disabled row actions, each rendered once. */
  readonly rowActionReasons = computed(() => {
    const reasons = new Map<string, string>();
    for (const row of this.rows()) {
      for (const action of ['activate', 'suspend', 'cancel'] as const) {
        const id = this.reasonId(row, action);
        if (id) {
          reasons.set(id, this.actionTooltip(row, action));
        }
      }
    }
    return Array.from(reasons, ([id, text]) => ({ id, text }));
  });

  ngOnInit(): void {
    this.load();
  }

  retry(): void {
    this.assetContent()?.nativeElement.focus();
    this.load();
  }

  load(): void {
    this.state.set('loading');
    this.service.assets().subscribe({
      next: (rows) => {
        const list = rows ?? [];
        this.assets.set(list);
        this.state.set('ready');
        this.loadLinkedSubscriptions(list);
      },
      error: (err: unknown) => this.state.set(isAccessDenied(err) ? 'denied' : 'failed'),
    });
  }

  status(a: AssetDto): string {
    return ASSET_STATUS_LABELS[a.status] ?? a.status;
  }

  openContract(id: number): void {
    void this.router.navigate(['/contracts', id]);
  }

  openAmendments(contractId: string | null, subscriptionId: number | null): void {
    if (!contractId) {
      return;
    }
    void this.router.navigate(['/contracts', contractId, 'amendments'], {
      queryParams: { subscriptionId },
    });
  }

  openHistory(asset: AssetDto): void {
    this.selectedAsset.set(asset);
  }

  closeHistory(): void {
    this.selectedAsset.set(null);
  }

  isRowBusy(row: AssetRow): boolean {
    const pending = this.pendingRowAction();
    return pending !== null && row.subscriptionId !== null && pending.subscriptionId === row.subscriptionId;
  }

  isActionBusy(row: AssetRow, action: SubscriptionLifecycleAction): boolean {
    const pending = this.pendingRowAction();
    return (
      pending !== null &&
      row.subscriptionId !== null &&
      pending.subscriptionId === row.subscriptionId &&
      pending.action === action
    );
  }

  canRunAction(row: AssetRow, action: SubscriptionLifecycleAction): boolean {
    if (row.subscriptionId === null || this.pendingRowAction() !== null) {
      return false;
    }
    const subStatus = row.subscriptionStatus;
    if (subStatus === null) {
      return false;
    }
    if (action === 'activate') {
      return subStatus === 'PENDING';
    }
    if (action === 'suspend') {
      return subStatus === 'ACTIVE';
    }
    return subStatus === 'PENDING' || subStatus === 'ACTIVE' || subStatus === 'SUSPENDED';
  }

  /** Id of the note explaining why the action is disabled; null exactly when it is enabled. */
  reasonId(row: AssetRow, action: SubscriptionLifecycleAction): string | null {
    if (this.canRunAction(row, action)) {
      return null;
    }
    if (this.pendingRowAction() !== null) {
      return 'asset-reason-busy';
    }
    if (row.subscriptionId === null) {
      return 'asset-reason-unlinked';
    }
    return row.subscriptionStatus === null ? 'asset-reason-unknown' : `asset-reason-${action}`;
  }

  actionTooltip(row: AssetRow, action: SubscriptionLifecycleAction): string {
    if (this.pendingRowAction() !== null) {
      return 'A subscription change is in progress.';
    }
    if (row.subscriptionId === null) {
      return 'No linked subscription; per-asset lifecycle writes await DRG-903.';
    }
    if (row.subscriptionStatus === null) {
      return 'Linked subscription status is unavailable.';
    }
    if (action === 'activate') {
      return row.subscriptionStatus === 'PENDING'
        ? 'Activate linked subscription'
        : 'Only PENDING subscriptions can be activated.';
    }
    if (action === 'suspend') {
      return row.subscriptionStatus === 'ACTIVE'
        ? 'Suspend linked subscription (per-asset suspend awaits DRG-903)'
        : 'Only ACTIVE subscriptions can be suspended (per-asset suspend awaits DRG-903).';
    }
    return this.canRunAction(row, 'cancel')
      ? 'Cancel and terminate linked subscription'
      : 'Only PENDING, ACTIVE or SUSPENDED subscriptions can be terminated.';
  }

  requestLifecycleAction(row: AssetRow, action: SubscriptionLifecycleAction): void {
    if (row.subscriptionId === null || !this.canRunAction(row, action)) {
      return;
    }
    const subId = row.subscriptionId;
    const meta = ROW_ACTION_META[action];
    const dialogData: ConfirmDialogData = {
      title: meta.title,
      message: meta.message(subId),
      confirmText: meta.confirmText,
      cancelText: 'Cancel',
      confirmColor: meta.confirmColor,
    };
    const dialogRef = this.dialog.open(ConfirmDialogComponent, {
      width: '420px',
      data: dialogData,
    });
    dialogRef.afterClosed().subscribe((confirmed) => {
      if (confirmed === true) {
        this.executeLifecycleAction(subId, action);
      }
    });
  }

  private executeLifecycleAction(subscriptionId: number, action: SubscriptionLifecycleAction): void {
    const meta = ROW_ACTION_META[action];
    this.assetContent()?.nativeElement.focus();
    this.pendingRowAction.set({ subscriptionId, action });
    this.lifecycleFeedback.set(null);
    this.lifecycleError.set(null);

    const request$ =
      action === 'activate'
        ? this.service.activate(subscriptionId)
        : action === 'suspend'
          ? this.service.suspend(subscriptionId)
          : this.service.cancel(subscriptionId);

    request$.subscribe({
      next: (updated) => {
        this.subscriptionsById.update((map) => ({ ...map, [subscriptionId]: updated }));
        this.pendingRowAction.set(null);
        this.lifecycleFeedback.set(meta.successMessage(subscriptionId));
        this.refreshAssetsSilently();
      },
      error: (err: unknown) => {
        this.pendingRowAction.set(null);
        this.lifecycleError.set(extractLifecycleError(err, meta.verb));
      },
    });
  }

  private refreshAssetsSilently(): void {
    this.service.assets().subscribe({
      next: (rows) => this.assets.set(rows ?? []),
      error: () => {
        // Keep current rows and lifecycle feedback if background refresh fails.
      },
    });
  }

  private loadLinkedSubscriptions(assets: AssetDto[]): void {
    if (typeof this.service.get !== 'function') {
      return;
    }
    const uniqueSubIds = Array.from(
      new Set(
        assets
          .map((a) => a.subscriptionId)
          .filter((id): id is number => typeof id === 'number' && Number.isFinite(id)),
      ),
    );
    if (uniqueSubIds.length === 0) {
      this.subscriptionsById.set({});
      return;
    }
    const requests = uniqueSubIds.map((id) =>
      this.service.get(id).pipe(catchError(() => of<SubscriptionDto | null>(null))),
    );
    forkJoin(requests).subscribe((results) => {
      const nextMap: Record<number, SubscriptionDto> = {};
      results.forEach((sub, idx) => {
        if (sub) {
          nextMap[uniqueSubIds[idx]] = sub;
        }
      });
      this.subscriptionsById.set(nextMap);
    });
  }

  private toRow(a: AssetDto): AssetRow {
    const subId = a.subscriptionId ?? null;
    const sub = subId !== null ? this.subscriptionsById()[subId] : undefined;
    const rawContractId = sub?.contractId?.trim() ?? '';
    return {
      id: a.id,
      asset: a,
      productRef: a.productRef ?? '—',
      accountId: a.accountId,
      quantity: a.quantity === undefined || a.quantity === null ? '—' : String(a.quantity),
      status: this.status(a),
      effectiveStart: a.effectiveStart ?? '—',
      effectiveEnd: a.effectiveEnd ?? '—',
      subscriptionId: subId,
      subscriptionStatus: sub?.status ?? null,
      contractId: UUID_PATTERN.test(rawContractId) ? rawContractId : null,
    };
  }
}

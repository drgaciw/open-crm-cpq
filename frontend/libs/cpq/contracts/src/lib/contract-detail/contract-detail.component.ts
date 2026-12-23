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
import { ActivatedRoute, Router } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import {
  ConfirmDialogComponent,
  ConfirmDialogData,
  CurrencyFormatPipe,
  PageHeaderComponent,
} from '@frontend/shared-ui';
import {
  ASSET_STATUS_LABELS,
  AssetDto,
  SUBSCRIPTION_STATUS_LABELS,
  SubscriptionDto,
} from '@frontend/shared-models';
import {
  ContractService,
  SubscriptionLifecycleAction,
  extractLifecycleError,
  isAccessDenied,
} from '../contract.service';
import { AssetHistoryDrawerComponent } from '../asset-history-drawer/asset-history-drawer.component';

/** ERP sync states of SubscriptionDto.erpSyncStatus, by label. */
const ERP_SYNC_LABELS: Record<string, string> = {
  PENDING: 'Pending',
  SYNCED: 'Synced',
  FAILED: 'Failed',
};

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

type SubscriptionWithContractHeader = SubscriptionDto & { contractId?: string | null };

interface LifecycleActionMeta {
  verb: string;
  busyLabel: string;
  successLabel: string;
  confirmTitle: string;
  confirmMessage: string;
  confirmText: string;
  confirmColor: 'primary' | 'warn';
}

const LIFECYCLE_ACTION_META: Record<SubscriptionLifecycleAction, LifecycleActionMeta> = {
  activate: {
    verb: 'activate',
    busyLabel: 'Activating…',
    successLabel: 'Subscription activated.',
    confirmTitle: 'Activate subscription',
    confirmMessage: 'Activate this pending subscription? Billing and installed-base assets will become active.',
    confirmText: 'Activate',
    confirmColor: 'primary',
  },
  suspend: {
    verb: 'suspend',
    busyLabel: 'Suspending…',
    successLabel: 'Subscription suspended.',
    confirmTitle: 'Suspend subscription',
    confirmMessage:
      'Suspend this active subscription? This applies at the subscription level (per-asset suspend awaits DRG-903).',
    confirmText: 'Suspend',
    confirmColor: 'warn',
  },
  cancel: {
    verb: 'terminate',
    busyLabel: 'Terminating…',
    successLabel: 'Subscription terminated.',
    confirmTitle: 'Terminate subscription',
    confirmMessage: 'Cancel and terminate this subscription? This lifecycle transition cannot be undone.',
    confirmText: 'Terminate',
    confirmColor: 'warn',
  },
};

/**
 * Contract detail with subscription lifecycle actions (`activate`, `suspend`, `cancel` — DRG-904),
 * direct Amendments navigation, and read-only Asset History & Supersede-Chain drawer.
 */
@Component({
  selector: 'cpq-contract-detail',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, PageHeaderComponent, AssetHistoryDrawerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div #contractContent role="group" aria-label="Contract" tabindex="-1">
    <div role="status" data-testid="contract-load-status">
      @if (!contract() && !error()) {
        <p class="loading">Loading contract…</p>
      }
    </div>
    @if (contract(); as c) {
      <app-page-header [title]="c.subscriptionNumber ?? 'Contract ' + c.id" subtitle="Contract">
        <div
          actions
          #headerActions
          class="header-actions"
          role="group"
          aria-label="Contract actions"
          tabindex="-1"
          [attr.aria-busy]="pendingAction() !== null ? 'true' : null"
        >
          <button
            mat-stroked-button
            color="primary"
            type="button"
            data-testid="contract-action-activate"
            aria-label="Activate subscription"
            [disabled]="!canActivate()"
            [attr.aria-describedby]="canActivate() ? null : 'contract-activate-reason-text'"
            (click)="requestLifecycleAction('activate')"
          >
            <mat-icon aria-hidden="true">play_arrow</mat-icon>
            {{ pendingAction() === 'activate' ? 'Activating…' : 'Activate' }}
          </button>
          <button
            mat-stroked-button
            type="button"
            data-testid="contract-action-suspend"
            aria-label="Suspend subscription"
            title="Suspends this subscription (per-asset suspend awaits DRG-903)"
            [disabled]="!canSuspend()"
            [attr.aria-describedby]="canSuspend() ? null : 'contract-suspend-reason-text'"
            (click)="requestLifecycleAction('suspend')"
          >
            <mat-icon aria-hidden="true">pause</mat-icon>
            {{ pendingAction() === 'suspend' ? 'Suspending…' : 'Suspend' }}
          </button>
          <button
            mat-stroked-button
            color="warn"
            type="button"
            data-testid="contract-action-cancel"
            aria-label="Terminate subscription"
            [disabled]="!canCancel()"
            [attr.aria-describedby]="canCancel() ? null : 'contract-cancel-reason-text'"
            (click)="requestLifecycleAction('cancel')"
          >
            <mat-icon aria-hidden="true">cancel</mat-icon>
            {{ pendingAction() === 'cancel' ? 'Terminating…' : 'Terminate' }}
          </button>
          <button
            mat-flat-button
            color="primary"
            type="button"
            data-testid="open-contract-amendments"
            [disabled]="!amendmentContractId()"
            [attr.aria-describedby]="amendmentContractId() ? null : 'amendment-contract-id-reason'"
            (click)="openAmendments()"
          >
            <mat-icon aria-hidden="true">description</mat-icon>
            Amendments
          </button>
          <button mat-stroked-button type="button" (click)="back()">
            <mat-icon aria-hidden="true">arrow_back</mat-icon>
            Back to contracts
          </button>
        </div>
      </app-page-header>

      @for (reason of actionReasons(); track reason.action) {
        <p class="action-reason">
          {{ reason.label }}: <span [id]="'contract-' + reason.action + '-reason-text'">{{ reason.text }}</span>
        </p>
      }

      <div role="status" data-testid="lifecycle-status">
        @if (lifecycleFeedback(); as feedback) {
          <div class="status-banner" data-testid="lifecycle-feedback">
            <mat-icon aria-hidden="true">check_circle</mat-icon>
            <span>{{ feedback }}</span>
          </div>
        }
      </div>

      @if (lifecycleError(); as errMessage) {
        <div class="error-banner" role="alert" data-testid="lifecycle-error">
          <mat-icon aria-hidden="true">error_outline</mat-icon>
          <span>{{ errMessage }}</span>
        </div>
      }

      @if (!amendmentContractId()) {
        <p
          class="amendment-notice"
          id="amendment-contract-id-reason"
          role="status"
          data-testid="amendment-contract-id-missing">
          Amendments are unavailable until a CAM contract header UUID is linked to this subscription.
        </p>
      }

      <section class="card" aria-labelledby="terms-heading">
        <h2 id="terms-heading">Terms</h2>
        <dl class="terms">
          @for (term of terms(); track term.label) {
            <div class="term">
              <dt>{{ term.label }}</dt>
              <dd>{{ term.value }}</dd>
            </div>
          }
        </dl>
      </section>

      <section class="card" aria-labelledby="assets-heading">
        <h2 #assetsHeading id="assets-heading" tabindex="-1">Assets</h2>
        <div role="status" data-testid="assets-status">
          @if (assetState() === 'loading') {
            <p>Loading assets…</p>
          } @else if (assetState() === 'denied') {
            <p>Viewing assets requires the InstalledBase.Read role.</p>
          }
        </div>
        @switch (assetState()) {
          @case ('loading') {}
          @case ('denied') {}
          @case ('failed') {
            <div class="assets-failed">
              <span role="alert">Assets could not be loaded.</span>
              <button mat-button type="button" (click)="retryAssets()">Retry</button>
            </div>
          }
          @default {
            @if (assets().length === 0) {
              <p>No assets yet. Assets are created when the contract is activated.</p>
            } @else {
              <div class="assets-scroll" role="region" aria-label="Contract asset columns" tabindex="0">
                <table class="assets" aria-label="Assets on this contract">
                  <thead>
                    <tr>
                      <th scope="col">Product</th>
                      <th scope="col">Quantity</th>
                      <th scope="col">Status</th>
                      <th scope="col">Start</th>
                      <th scope="col">End</th>
                      <th scope="col">History</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (a of assets(); track a.id) {
                      <tr>
                        <td>{{ a.productRef ?? '—' }}</td>
                        <td>{{ a.quantity ?? '—' }}</td>
                        <td>{{ assetStatus(a) }}</td>
                        <td>{{ a.effectiveStart ?? '—' }}</td>
                        <td>{{ a.effectiveEnd ?? '—' }}</td>
                        <td>
                          <button
                            mat-button
                            type="button"
                            data-testid="open-asset-history"
                            [attr.aria-label]="'View history and supersede chain for ' + (a.productRef ?? a.uuid)"
                            (click)="openHistory(a)"
                          >
                            History
                          </button>
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          }
        }
      </section>

      <cpq-asset-history-drawer [asset]="selectedAsset()" (closed)="closeHistory()" />
    } @else if (error(); as message) {
      <app-page-header title="Contract" />
      <div class="error-banner" role="alert">
        <mat-icon aria-hidden="true">error_outline</mat-icon>
        <span>{{ message }}</span>
        <button mat-button type="button" (click)="retryContract()">Retry</button>
        <button mat-button type="button" (click)="back()">Back to contracts</button>
      </div>
    }
    </div>
  `,
  styles: [
    `
      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        align-items: center;
      }
      .card {
        margin: 0 32px 16px;
        padding: 16px 24px;
        border-radius: 8px;
        background: var(--mat-sys-surface-container-low, #fafafa);
      }
      .terms {
        display: grid;
        grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
        gap: 12px 24px;
        margin: 0;
      }
      dt {
        font-size: 12px;
        color: var(--mat-sys-on-surface-variant, #555);
      }
      dd {
        margin: 2px 0 0;
      }
      .assets-failed {
        display: flex;
        align-items: center;
        gap: 8px;
        color: #c62828;
      }
      .assets-scroll {
        overflow-x: auto;
      }
      .assets {
        width: 100%;
        border-collapse: collapse;
      }
      .assets th,
      .assets td {
        text-align: left;
        padding: 8px;
        border-bottom: 1px solid var(--mat-sys-outline-variant, #ddd);
      }
      .status-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin: 0 32px 16px;
        padding: 12px 16px;
        border-radius: 8px;
        background: #e8f5e9;
        color: #1b5e20;
      }
      .error-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin: 0 32px 16px;
        padding: 12px 16px;
        border-radius: 8px;
        background: #ffebee;
        color: #c62828;
      }
      .loading {
        margin: 32px;
      }
      .action-reason {
        margin: 0 32px 8px;
        font-size: 12px;
        color: var(--mat-sys-on-surface-variant, #555);
      }
      .amendment-notice {
        margin: 0 32px 16px;
        padding: 10px 16px;
        border-radius: 8px;
        background: var(--mat-sys-surface-container, #f1f3f4);
        color: var(--mat-sys-on-surface-variant, #555);
        font-size: 13px;
      }
    `,
  ],
})
export class ContractDetailComponent implements OnInit {
  private readonly service = inject(ContractService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly money = new CurrencyFormatPipe();

  // Focus targets that outlive the controls which disable or remove themselves.
  private readonly headerActions = viewChild<ElementRef<HTMLElement>>('headerActions');
  private readonly contractContent = viewChild<ElementRef<HTMLElement>>('contractContent');
  private readonly assetsHeading = viewChild<ElementRef<HTMLElement>>('assetsHeading');

  readonly contract = signal<SubscriptionWithContractHeader | null>(null);
  readonly error = signal<string | null>(null);
  readonly assets = signal<AssetDto[]>([]);
  readonly assetState = signal<'loading' | 'ready' | 'denied' | 'failed'>('loading');
  readonly pendingAction = signal<SubscriptionLifecycleAction | null>(null);
  readonly lifecycleFeedback = signal<string | null>(null);
  readonly lifecycleError = signal<string | null>(null);
  readonly selectedAsset = signal<AssetDto | null>(null);

  readonly amendmentContractId = computed<string | null>(() => {
    const raw = this.contract()?.contractId?.trim() ?? '';
    return UUID_PATTERN.test(raw) ? raw : null;
  });

  readonly canActivate = computed(
    () => this.pendingAction() === null && this.contract()?.status === 'PENDING',
  );

  readonly canSuspend = computed(
    () => this.pendingAction() === null && this.contract()?.status === 'ACTIVE',
  );

  readonly canCancel = computed(() => {
    const status = this.contract()?.status;
    return (
      this.pendingAction() === null &&
      (status === 'PENDING' || status === 'ACTIVE' || status === 'SUSPENDED')
    );
  });

  /** One visible reason per disabled lifecycle action; mirrors the can* rules above. */
  readonly actionReasons = computed(() =>
    [
      { action: 'activate', label: 'Activate', enabled: this.canActivate(), rule: 'Only PENDING subscriptions can be activated.' },
      { action: 'suspend', label: 'Suspend', enabled: this.canSuspend(), rule: 'Only ACTIVE subscriptions can be suspended.' },
      {
        action: 'cancel',
        label: 'Terminate',
        enabled: this.canCancel(),
        rule: 'Only PENDING, ACTIVE or SUSPENDED subscriptions can be terminated.',
      },
    ]
      .filter((a) => !a.enabled)
      .map(({ action, label, rule }) => ({
        action,
        label,
        text: this.pendingAction() === null ? rule : 'A subscription change is in progress.',
      })),
  );

  readonly terms = computed(() => {
    const c = this.contract();
    if (!c) {
      return [];
    }
    const dash = (v: string | undefined | null) => (v ? v : '—');
    const amount = (v: number | undefined | null) =>
      v === undefined || v === null ? '—' : this.money.transform(v, c.currencyCode || 'USD');
    return [
      { label: 'Status', value: SUBSCRIPTION_STATUS_LABELS[c.status] ?? c.status },
      { label: 'Customer', value: dash(c.customerId) },
      { label: 'Plan', value: dash(c.planName) },
      { label: 'Source quote', value: dash(c.quoteId) },
      { label: 'Start date', value: dash(c.startDate) },
      { label: 'End date', value: dash(c.endDate) },
      { label: 'Renewal date', value: dash(c.renewalDate) },
      { label: 'MRR', value: amount(c.mrr) },
      { label: 'ARR', value: amount(c.arr) },
      { label: 'Currency', value: dash(c.currencyCode) },
      { label: 'ERP sync', value: c.erpSyncStatus ? (ERP_SYNC_LABELS[c.erpSyncStatus] ?? c.erpSyncStatus) : '—' },
    ];
  });

  ngOnInit(): void {
    this.load();
  }

  retryContract(): void {
    this.contractContent()?.nativeElement.focus();
    this.load();
  }

  private load(): void {
    this.error.set(null);
    const id = Number(this.route.snapshot.paramMap.get('id'));
    this.service.get(id).subscribe({
      next: (c) => this.contract.set(c),
      error: (err: unknown) => {
        const notFound = err instanceof HttpErrorResponse && err.status === 404;
        this.error.set(notFound ? 'Contract not found.' : 'The contract could not be loaded.');
      },
    });
    this.loadAssets(id);
  }

  requestLifecycleAction(action: SubscriptionLifecycleAction): void {
    const current = this.contract();
    if (!current || this.pendingAction() !== null) {
      return;
    }
    const meta = LIFECYCLE_ACTION_META[action];
    const dialogData: ConfirmDialogData = {
      title: meta.confirmTitle,
      message: meta.confirmMessage,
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
        this.executeLifecycleAction(current.id, action);
      }
    });
  }

  assetStatus(a: AssetDto): string {
    return ASSET_STATUS_LABELS[a.status] ?? a.status;
  }

  openHistory(asset: AssetDto): void {
    this.selectedAsset.set(asset);
  }

  closeHistory(): void {
    this.selectedAsset.set(null);
  }

  retryAssets(): void {
    const id = this.contract()?.id;
    if (id === undefined) {
      return;
    }
    this.assetsHeading()?.nativeElement.focus();
    this.loadAssets(id);
  }

  openAmendments(): void {
    const contractId = this.amendmentContractId();
    if (!contractId) {
      return;
    }
    // The amendment list needs the numeric subscription id to navigate back here.
    void this.router.navigate(['/contracts', contractId, 'amendments'], {
      queryParams: { subscriptionId: this.contract()?.id },
    });
  }

  back(): void {
    void this.router.navigate(['/contracts']);
  }

  private executeLifecycleAction(id: number, action: SubscriptionLifecycleAction): void {
    const meta = LIFECYCLE_ACTION_META[action];
    this.headerActions()?.nativeElement.focus();
    this.pendingAction.set(action);
    this.lifecycleFeedback.set(null);
    this.lifecycleError.set(null);

    const request$ =
      action === 'activate'
        ? this.service.activate(id)
        : action === 'suspend'
          ? this.service.suspend(id)
          : this.service.cancel(id);

    request$.subscribe({
      next: (updated) => {
        this.contract.set(updated);
        this.pendingAction.set(null);
        this.lifecycleFeedback.set(meta.successLabel);
        this.loadAssets(id);
      },
      error: (err: unknown) => {
        this.pendingAction.set(null);
        this.lifecycleError.set(extractLifecycleError(err, meta.verb));
      },
    });
  }

  private loadAssets(subscriptionId: number): void {
    this.assetState.set('loading');
    this.service.assets({ subscriptionId }).subscribe({
      next: (rows) => {
        this.assets.set(rows ?? []);
        this.assetState.set('ready');
      },
      error: (err: unknown) => this.assetState.set(isAccessDenied(err) ? 'denied' : 'failed'),
    });
  }
}

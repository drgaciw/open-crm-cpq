import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import {
  DataTableCellDefDirective,
  DataTableComponent,
  EmptyStateComponent,
  ListViewComponent,
  listViewMeta,
  PageHeaderComponent,
  TableColumn,
} from '@frontend/shared-ui';
import { ASSET_STATUS_LABELS, AssetDto } from '@frontend/shared-models';
import { ContractService, isAccessDenied } from '../contract.service';

/** Flat row for DataTable; keeps the contract id for the in-cell "Contract" link. */
interface AssetRow {
  id: AssetDto['id'];
  productRef: string;
  accountId: string;
  quantity: string;
  status: string;
  effectiveStart: string;
  effectiveEnd: string;
  subscriptionId: number | null;
}

/**
 * Read-only installed base (DRG-761). The API requires InstalledBase.Read and answers 403 otherwise,
 * including to anonymous dev-mode requests (docs/runbooks/asset-read-access.md); the page says so.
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
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-list-view object="asset" tone="warning" icon="inventory_2" [meta]="listMeta()">
      <app-page-header listViewHeader title="Assets" subtitle="Installed base: what customers own under their contracts" />

      @switch (state()) {
        @case ('loading') {
          <p class="note">Loading assets…</p>
        }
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
            <button mat-button type="button" (click)="load()">Retry</button>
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
            </app-data-table>
          }
        }
      }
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

  /** Same columns as the former native table; the API returns one unpaged, unsorted list. */
  readonly columns: TableColumn[] = [
    { key: 'productRef', header: 'Product', sortable: false },
    { key: 'accountId', header: 'Account', sortable: false },
    { key: 'quantity', header: 'Quantity', sortable: false },
    { key: 'status', header: 'Status', sortable: false },
    { key: 'effectiveStart', header: 'Start', sortable: false },
    { key: 'effectiveEnd', header: 'End', sortable: false },
    { key: 'subscriptionId', header: 'Contract', sortable: false },
  ];

  readonly assets = signal<AssetDto[]>([]);
  readonly state = signal<'loading' | 'ready' | 'denied' | 'failed'>('loading');

  readonly rows = computed<AssetRow[]>(() => this.assets().map((a) => this.toRow(a)));

  /** Item count once the read succeeds; nothing while loading or when the read is refused / fails. */
  readonly listMeta = computed(() => (this.state() === 'ready' ? listViewMeta(this.rows().length) : ''));

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.state.set('loading');
    this.service.assets().subscribe({
      next: (rows) => {
        this.assets.set(rows ?? []);
        this.state.set('ready');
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

  private toRow(a: AssetDto): AssetRow {
    return {
      id: a.id,
      productRef: a.productRef ?? '—',
      accountId: a.accountId,
      quantity: a.quantity === undefined || a.quantity === null ? '—' : String(a.quantity),
      status: this.status(a),
      effectiveStart: a.effectiveStart ?? '—',
      effectiveEnd: a.effectiveEnd ?? '—',
      subscriptionId: a.subscriptionId ?? null,
    };
  }
}

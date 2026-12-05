import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { CdkTreeModule } from '@angular/cdk/tree';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import {
  ConfirmDialogComponent,
  EmptyStateComponent,
  PageHeaderComponent,
} from '@frontend/shared-ui';
import { NotificationService } from '@frontend/shared-data-access';
import { ProductBundleCreateDialogComponent } from '../product-bundle-create-dialog/product-bundle-create-dialog.component';
import { ProductBundleDto, BundleItemDto } from '../product-bundle.model';
import { ProductBundleService } from '../product-bundle.service';
import { bundleHttpErrorMessage } from '../bundle-http-error';
import {
  BundleItemDialogComponent,
  BundleItemDialogData,
} from '../bundle-item-dialog/bundle-item-dialog.component';

interface ItemTableRow {
  id: number;
  productId: number;
  quantity: number;
  optional: string;
  sortOrder: number;
}

export interface BundleTreeNode {
  id: string;
  label: string;
  meta: string;
  kind: 'bundle' | 'group' | 'option';
  children?: BundleTreeNode[];
}

@Component({
  selector: 'cpq-product-bundle-detail',
  standalone: true,
  imports: [
    CdkTreeModule,
    MatButtonModule,
    MatCardModule,
    MatIconModule,
    MatProgressSpinnerModule,
    PageHeaderComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (loading() && !bundle()) {
      <div class="loading" role="status" aria-live="polite">
        <mat-spinner diameter="40" aria-label="Loading bundle details" />
      </div>
    } @else if (bundle(); as bundle) {
      <app-page-header [title]="bundle.name" [subtitle]="subtitle(bundle)">
        <div actions class="header-actions">
          <button mat-stroked-button type="button" [disabled]="mutating()" (click)="openEditBundle()">
            <mat-icon>edit</mat-icon>
            Edit bundle
          </button>
          <button
            mat-stroked-button
            color="warn"
            type="button"
            class="delete-bundle-btn"
            [disabled]="mutating()"
            (click)="confirmDeleteBundle()"
          >
            <mat-icon>delete</mat-icon>
            Delete
          </button>
          <button mat-stroked-button type="button" (click)="goBack()">
            <mat-icon>arrow_back</mat-icon>
            Back to bundles
          </button>
        </div>
      </app-page-header>

      @if (bannerError(); as err) {
        <div class="error-banner" role="alert">
          <mat-icon>error_outline</mat-icon>
          <span>{{ err }}</span>
          <button mat-button type="button" (click)="clearError()">
            Dismiss
          </button>
        </div>
      }

      <div class="detail-body">
        <mat-card>
          <mat-card-header>
            <mat-card-title>Bundle details</mat-card-title>
          </mat-card-header>
          <mat-card-content>
            <div class="info-grid">
              <div class="info-item">
                <span class="label">Product ID</span>
                <span class="value">{{ bundle.productId }}</span>
              </div>
              <div class="info-item">
                <span class="label">Status</span>
                <span class="value">{{ bundle.status || '—' }}</span>
              </div>
              <div class="info-item">
                <span class="label">Discount type</span>
                <span class="value">{{ bundle.discountType || 'NONE' }}</span>
              </div>
              <div class="info-item">
                <span class="label">Discount value</span>
                <span class="value">{{
                  bundle.discountValue ?? '—'
                }}</span>
              </div>
              <div class="info-item">
                <span class="label">Min items</span>
                <span class="value">{{
                  bundle.minItems ?? '—'
                }}</span>
              </div>
              <div class="info-item">
                <span class="label">Max items</span>
                <span class="value">{{
                  bundle.maxItems ?? '—'
                }}</span>
              </div>
              <div class="info-item full">
                <span class="label">Description</span>
                <span class="value">{{ bundle.description || '—' }}</span>
              </div>
            </div>
          </mat-card-content>
        </mat-card>

        <section class="structure-section" aria-labelledby="structure-heading">
          <h3 id="structure-heading" class="items-title">Bundle hierarchy</h3>
          <cdk-tree
            #bundleTree
            class="bundle-tree"
            data-testid="bundle-tree"
            role="tree"
            aria-label="Bundle hierarchy"
            [dataSource]="treeData()"
            [childrenAccessor]="treeChildrenAccessor"
            [trackBy]="trackTreeNode"
            [expansionKey]="treeExpansionKey"
          >
            <cdk-nested-tree-node
              *cdkTreeNodeDef="let node"
              class="bundle-tree-node bundle-tree-leaf"
              role="treeitem"
              [attr.data-node-kind]="node.kind"
            >
              <div class="tree-node-row">
                <span class="tree-toggle-spacer" aria-hidden="true"></span>
                <mat-icon class="tree-node-icon" aria-hidden="true">inventory_2</mat-icon>
                <span class="tree-node-label">{{ node.label }}</span>
                <span class="tree-node-meta">{{ node.meta }}</span>
              </div>
            </cdk-nested-tree-node>

            <cdk-nested-tree-node
              *cdkTreeNodeDef="let node; when: hasChild"
              class="bundle-tree-node bundle-tree-branch"
              role="treeitem"
              [isExpandable]="true"
              [attr.data-node-kind]="node.kind"
            >
              <div class="tree-node-row">
                <button
                  mat-icon-button
                  type="button"
                  cdkTreeNodeToggle
                  class="tree-toggle-btn"
                  [attr.aria-label]="'Toggle ' + node.label"
                >
                  <mat-icon aria-hidden="true">
                    {{ bundleTree.isExpanded(node) ? 'expand_more' : 'chevron_right' }}
                  </mat-icon>
                </button>
                <mat-icon class="tree-node-icon" aria-hidden="true">
                  {{ node.kind === 'bundle' ? 'category' : 'folder_open' }}
                </mat-icon>
                <span class="tree-node-label">{{ node.label }}</span>
                <span class="tree-node-meta">{{ node.meta }}</span>
              </div>
              <div
                class="tree-node-children"
                role="group"
                [class.tree-node-collapsed]="!bundleTree.isExpanded(node)"
              >
                <ng-container cdkTreeNodeOutlet></ng-container>
              </div>
            </cdk-nested-tree-node>
          </cdk-tree>
        </section>

        <section class="items-section" aria-labelledby="items-heading">
          <div class="items-header">
            <h3 id="items-heading" class="items-title">Items</h3>
            <button
              mat-stroked-button
              type="button"
              class="add-item-btn"
              [disabled]="mutating()"
              (click)="openAddItem()"
            >
              <mat-icon>add</mat-icon>
              Add item
            </button>
          </div>

          @if (itemRows().length === 0) {
            <app-empty-state
              icon="list_alt"
              title="No items"
              message="This bundle has no items yet."
            />
          } @else {
            <div class="items-table-wrap">
              <table class="items-table">
                <thead>
                  <tr>
                    <th scope="col">Product ID</th>
                    <th scope="col">Quantity</th>
                    <th scope="col">Optional</th>
                    <th scope="col">Sort</th>
                    <th scope="col" class="actions-col">Actions</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of itemRows(); track row.id) {
                    <tr>
                      <td>{{ row.productId }}</td>
                      <td>{{ row.quantity }}</td>
                      <td>{{ row.optional }}</td>
                      <td>{{ row.sortOrder }}</td>
                      <td class="actions-col">
                        <button mat-button type="button" [disabled]="mutating()" (click)="openEditItem(row)">
                          Edit
                        </button>
                        <button
                          mat-button
                          color="warn"
                          type="button"
                          class="row-remove-btn"
                          [disabled]="mutating()"
                          (click)="confirmRemoveItem(row)"
                        >
                          Remove
                        </button>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </section>
      </div>
    } @else if (detailLoadError(); as message) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>Bundle could not be loaded. {{ message }}</span>
        <button mat-button type="button" (click)="retryDetail()">Retry</button>
        <button mat-button type="button" (click)="goBack()">Back to bundles</button>
      </div>
    } @else {
      <app-empty-state
        icon="search_off"
        title="Bundle not found"
        [message]="
          bannerError() ||
          'This bundle could not be loaded from /api/v1/product-bundles.'
        "
        actionLabel="Back to bundles"
        (action)="goBack()"
      />
    }
  `,
  styles: [
    `
      .loading {
        display: flex;
        justify-content: center;
        padding: 48px;
      }

      .header-actions {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        align-items: center;
      }

      .error-banner {
        display: flex;
        align-items: center;
        gap: 8px;
        margin: 0 32px 16px;
        padding: 10px 12px;
        border-radius: 8px;
        background: #ffebee;
        color: #c62828;
        font-size: 0.875rem;
      }

      .detail-body {
        padding: 0 32px 32px;
        display: flex;
        flex-direction: column;
        gap: 24px;
      }

      .info-grid {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 20px;
        margin-top: 16px;
      }

      .info-item {
        display: flex;
        flex-direction: column;
        gap: 6px;
      }

      .info-item.full {
        grid-column: 1 / -1;
      }

      .label {
        font-size: 12px;
        font-weight: 600;
        text-transform: uppercase;
        letter-spacing: 0.4px;
        color: #757575;
      }

      .value {
        font-size: 15px;
        color: #212121;
      }

      .items-header {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 12px;
        margin-bottom: 12px;
        flex-wrap: wrap;
      }

      .items-title {
        margin: 0;
        font-size: var(--crm-font-size-title, 1.125rem);
        font-weight: 600;
      }

      .items-table-wrap {
        border: 1px solid #e0e0e0;
        border-radius: 8px;
        overflow: auto;
        background: #fff;
      }

      .items-table {
        width: 100%;
        border-collapse: collapse;
        font-size: 0.875rem;
      }

      .items-table th,
      .items-table td {
        padding: 12px 16px;
        text-align: left;
        border-bottom: 1px solid #eee;
      }

      .items-table th {
        font-weight: 600;
        color: #424242;
        background: #fafafa;
      }

      .actions-col {
        white-space: nowrap;
        text-align: right;
      }

      .structure-section {
        display: flex;
        flex-direction: column;
        gap: var(--crm-space-sm);
      }

      .bundle-tree {
        display: block;
        border: 1px solid var(--crm-color-line);
        border-radius: var(--crm-radius-sm);
        background: var(--crm-color-surface);
        padding: var(--crm-space-sm);
      }

      .bundle-tree-node {
        display: block;
      }

      .tree-node-row {
        display: flex;
        align-items: center;
        gap: var(--crm-space-sm);
        min-height: 36px;
        padding: var(--crm-space-xs) var(--crm-space-sm);
        border-radius: var(--crm-radius-sm);
        color: var(--crm-color-ink);
      }

      .tree-node-row:hover {
        background: var(--crm-color-canvas);
      }

      .tree-toggle-btn {
        width: 28px;
        height: 28px;
        line-height: 28px;
        padding: 0;
        color: var(--crm-color-brand);
      }

      .tree-toggle-spacer {
        width: 28px;
        height: 28px;
        flex-shrink: 0;
      }

      .tree-node-icon {
        font-size: 18px;
        width: 18px;
        height: 18px;
        color: var(--crm-color-muted);
      }

      .tree-node-label {
        font-weight: 500;
        font-size: 0.875rem;
        color: var(--crm-color-ink);
      }

      .tree-node-meta {
        margin-left: auto;
        font-size: 0.75rem;
        color: var(--crm-color-muted);
      }

      .tree-node-children {
        padding-left: var(--crm-space-lg);
        border-left: 1px solid var(--crm-color-line);
        margin-left: 14px;
      }

      .tree-node-collapsed {
        display: none;
      }

      @media (max-width: 768px) {
        .detail-body {
          padding: 0 16px 24px;
        }

        .error-banner {
          margin: 0 16px 16px;
        }

        .info-grid {
          grid-template-columns: 1fr;
        }
      }
    `,
  ],
})
export class ProductBundleDetailComponent implements OnInit {
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly notification = inject(NotificationService);
  readonly service = inject(ProductBundleService);

  /** Route param `:id` (string from Angular router). */
  readonly id = input.required<string>();

  readonly mutating = signal(false);
  readonly actionError = signal<string | null>(null);

  readonly loading = computed(() => this.service.loading() && !this.bundle());
  readonly bannerError = computed(
    () => this.actionError() ?? this.service.error(),
  );
  protected readonly detailLoadError = computed(() => {
    const failure = this.service.detailReadFailure();
    return failure && failure.id === Number(this.id()) && failure.status !== 404 ? failure.message : null;
  });

  readonly bundle = computed<ProductBundleDto | null>(() => {
    const selected = this.service.selectedBundle();
    if (!selected) {
      return null;
    }
    const numericId = Number(this.id());
    if (!Number.isFinite(numericId) || selected.id !== numericId) {
      return null;
    }
    return selected;
  });

  readonly itemRows = computed<ItemTableRow[]>(() =>
    [...(this.bundle()?.items ?? [])]
      .sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id)
      .map((item) => this.toItemRow(item)),
  );

  readonly treeChildrenAccessor = (node: BundleTreeNode): BundleTreeNode[] =>
    node.children ?? [];

  readonly hasChild = (_index: number, node: BundleTreeNode): boolean =>
    (node.children?.length ?? 0) > 0;

  // Nested CDK views read child snapshots when created. Expansion follows the stable node ID.
  readonly trackTreeNode = (_index: number, node: BundleTreeNode): BundleTreeNode => node;

  readonly treeExpansionKey = (node: BundleTreeNode): string => node.id;

  readonly treeData = computed<BundleTreeNode[]>(() => {
    const bundle = this.bundle();
    if (!bundle) {
      return [];
    }
    const items = [...(bundle.items ?? [])].sort(
      (a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0),
    );
    const requiredItems = items.filter((item) => !item.optional);
    const optionalItems = items.filter((item) => item.optional);
    const groups: BundleTreeNode[] = [];

    if (requiredItems.length > 0) {
      groups.push({
        id: `bundle-${bundle.id}-group-required`,
        label: 'Required options',
        meta: `${requiredItems.length} ${requiredItems.length === 1 ? 'item' : 'items'}`,
        kind: 'group',
        children: requiredItems.map((item) => ({
          id: `bundle-${bundle.id}-item-${item.id}`,
          label: `Product #${item.productId}`,
          meta: `Qty ${item.quantity} · Sort ${item.sortOrder ?? 0}`,
          kind: 'option',
        })),
      });
    }

    if (optionalItems.length > 0) {
      groups.push({
        id: `bundle-${bundle.id}-group-optional`,
        label: 'Optional options',
        meta: `${optionalItems.length} ${optionalItems.length === 1 ? 'item' : 'items'}`,
        kind: 'group',
        children: optionalItems.map((item) => ({
          id: `bundle-${bundle.id}-item-${item.id}`,
          label: `Product #${item.productId}`,
          meta: `Qty ${item.quantity} · Sort ${item.sortOrder ?? 0}`,
          kind: 'option',
        })),
      });
    }

    return [
      {
        id: `bundle-${bundle.id}`,
        label: bundle.name,
        meta: `Product #${bundle.productId} · ${items.length} ${items.length === 1 ? 'option' : 'options'}`,
        kind: 'bundle',
        children: groups,
      },
    ];
  });

  ngOnInit(): void {
    const numericId = Number(this.id());
    if (!Number.isFinite(numericId)) {
      this.service.selectedBundle.set(null);
      this.service.error.set('Invalid bundle id');
      this.service.loading.set(false);
      return;
    }
    this.service.getById(numericId);
  }

  protected retryDetail(): void {
    this.service.getById(Number(this.id()));
  }

  subtitle(bundle: ProductBundleDto): string {
    const parts = [
      `Product ${bundle.productId}`,
      bundle.status,
      bundle.minItems != null || bundle.maxItems != null
        ? `items ${bundle.minItems ?? '—'}-${bundle.maxItems ?? '—'}`
        : null,
    ].filter(Boolean);
    return parts.length > 0 ? parts.join(' · ') : `ID ${bundle.id}`;
  }

  clearError(): void {
    this.actionError.set(null);
    this.service.error.set(null);
  }

  goBack(): void {
    void this.router.navigate(['/product-bundles']);
  }

  openEditBundle(): void {
    const bundle = this.bundle();
    if (!bundle || this.mutating()) {
      return;
    }

    const ref = this.dialog.open(ProductBundleCreateDialogComponent, {
      width: '520px',
      disableClose: true,
      data: { bundle },
    });
    ref.afterClosed().subscribe((saved: ProductBundleDto | undefined) => {
      if (saved) {
        this.actionError.set(null);
        this.service.selectedBundle.set(saved);
        this.notification.success('Bundle updated');
      }
    });
  }

  openAddItem(): void {
    const bundle = this.bundle();
    if (!bundle || this.mutating()) {
      return;
    }
    this.openItemDialog({ bundleId: bundle.id });
  }

  openEditItem(row: ItemTableRow): void {
    const bundle = this.bundle();
    const item = bundle?.items?.find(({ id }) => id === row.id);
    if (!bundle || !item || this.mutating()) {
      return;
    }
    this.openItemDialog({ bundleId: bundle.id, item });
  }

  private openItemDialog(data: BundleItemDialogData): void {
    const ref = this.dialog.open(BundleItemDialogComponent, {
      width: '520px',
      disableClose: true,
      data,
    });
    ref.afterClosed().subscribe((saved: ProductBundleDto | undefined) => {
      if (saved) {
        this.actionError.set(null);
        this.service.selectedBundle.set(saved);
        this.notification.success(data.item ? 'Bundle item updated' : 'Bundle item added');
      }
    });
  }

  confirmRemoveItem(row: ItemTableRow): void {
    if (this.mutating()) {
      return;
    }
    const bundle = this.bundle();
    if (!bundle) {
      return;
    }

    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Remove item',
        message: `Remove product ${row.productId} from this bundle?`,
        confirmText: 'Remove',
        cancelText: 'Cancel',
        confirmColor: 'warn' as const,
      },
    });

    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.actionError.set(null);
      this.mutating.set(true);
      this.service.removeItem(bundle.id, row.id).subscribe({
        next: () => {
          this.mutating.set(false);
          this.service.getById(bundle.id);
          this.notification.success('Bundle item removed');
        },
        error: (err: unknown) => {
          this.mutating.set(false);
          this.actionError.set(
            bundleHttpErrorMessage(err, 'Failed to remove bundle item'),
          );
        },
      });
    });
  }

  confirmDeleteBundle(): void {
    if (this.mutating()) {
      return;
    }
    const bundle = this.bundle();
    if (!bundle) {
      return;
    }

    const ref = this.dialog.open(ConfirmDialogComponent, {
      width: '400px',
      data: {
        title: 'Delete bundle',
        message: `Soft-delete "${bundle.name}"? It will be removed from the active bundle list.`,
        confirmText: 'Delete',
        cancelText: 'Cancel',
        confirmColor: 'warn' as const,
      },
    });

    ref.afterClosed().subscribe((confirmed) => {
      if (confirmed !== true) {
        return;
      }
      this.actionError.set(null);
      this.mutating.set(true);
      this.service.delete(bundle.id).subscribe({
        next: () => {
          this.mutating.set(false);
          this.service.selectedBundle.set(null);
          this.notification.success('Bundle deleted');
          void this.router.navigate(['/product-bundles']);
        },
        error: (err: unknown) => {
          this.mutating.set(false);
          this.actionError.set(
            bundleHttpErrorMessage(err, 'Failed to delete product bundle'),
          );
        },
      });
    });
  }

  private toItemRow(item: BundleItemDto): ItemTableRow {
    return {
      id: item.id,
      productId: item.productId,
      quantity: item.quantity,
      optional: item.optional ? 'Yes' : 'No',
      sortOrder: item.sortOrder,
    };
  }
}

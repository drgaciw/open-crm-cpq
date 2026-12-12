import {
  ChangeDetectionStrategy,
  Component,
  HostListener,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { forkJoin } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import {
  ASSET_STATUS_LABELS,
  AssetDto,
  AssetHistoryEntryDto,
  SupersedeChainDto,
} from '@frontend/shared-models';
import { ContractService, isAccessDenied } from '../contract.service';

/**
 * Read-only Asset History & Supersede-Chain drawer (DRG-904).
 * Wired strictly to existing CAM OHS read endpoints:
 * - `GET /api/v1/assets/{id}/history`
 * - `GET /api/v1/assets/{id}/supersede-chain?direction=both`
 */
@Component({
  selector: 'cpq-asset-history-drawer',
  standalone: true,
  imports: [MatButtonModule, MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (asset(); as a) {
      <div class="drawer-backdrop" (click)="close()" aria-hidden="true"></div>
      <aside
        class="drawer"
        role="dialog"
        aria-modal="true"
        aria-labelledby="asset-history-drawer-title"
        data-testid="asset-history-drawer"
      >
        <header class="drawer-header">
          <div>
            <h2 id="asset-history-drawer-title">
              {{ a.productRef ?? 'Asset ' + a.uuid }}
            </h2>
            <p class="drawer-subtitle">
              Asset ID: <code>{{ a.uuid }}</code> · Status: {{ statusLabel() }}
            </p>
          </div>
          <button
            mat-icon-button
            type="button"
            aria-label="Close asset history drawer"
            data-testid="close-asset-history-drawer"
            (click)="close()"
          >
            <mat-icon aria-hidden="true">close</mat-icon>
          </button>
        </header>

        <div class="drawer-body">
          @switch (state()) {
            @case ('loading') {
              <p class="drawer-note" role="status" aria-busy="true" data-testid="asset-history-loading">
                Loading asset history and supersede chain…
              </p>
            }
            @case ('denied') {
              <div class="drawer-notice" role="status" data-testid="asset-history-denied">
                <mat-icon aria-hidden="true">lock</mat-icon>
                <div>
                  <p><strong>Viewing asset history requires the InstalledBase.Read role.</strong></p>
                  <p>Ask an administrator to assign it.</p>
                </div>
              </div>
            }
            @case ('failed') {
              <div class="drawer-error" role="alert" data-testid="asset-history-error">
                <mat-icon aria-hidden="true">error_outline</mat-icon>
                <span>Asset history and supersede chain could not be loaded.</span>
                <button mat-button type="button" (click)="reload()">Retry</button>
              </div>
            }
            @default {
              <section class="drawer-section" aria-labelledby="supersede-chain-heading">
                <h3 id="supersede-chain-heading">Supersede Chain</h3>
                @if (hasSupersedeHops()) {
                  <div class="chain-grid" data-testid="supersede-chain-content">
                    <div>
                      <h4>Predecessors</h4>
                      @if (predecessors().length === 0) {
                        <p class="drawer-muted">None</p>
                      } @else {
                        <ul class="chain-list">
                          @for (hop of predecessors(); track hop.assetId + '-' + hop.distance) {
                            <li>
                              <code>{{ hop.assetId }}</code>
                              <span class="hop-meta">
                                (step -{{ hop.distance }}{{ hop.effectiveDate ? ', ' + hop.effectiveDate : '' }})
                              </span>
                            </li>
                          }
                        </ul>
                      }
                    </div>
                    <div>
                      <h4>Successors</h4>
                      @if (successors().length === 0) {
                        <p class="drawer-muted">None</p>
                      } @else {
                        <ul class="chain-list">
                          @for (hop of successors(); track hop.assetId + '-' + hop.distance) {
                            <li>
                              <code>{{ hop.assetId }}</code>
                              <span class="hop-meta">
                                (step +{{ hop.distance }}{{ hop.effectiveDate ? ', ' + hop.effectiveDate : '' }})
                              </span>
                            </li>
                          }
                        </ul>
                      }
                    </div>
                  </div>
                } @else {
                  <p class="drawer-muted" data-testid="supersede-chain-empty">
                    No predecessors or successors in supersede chain.
                  </p>
                }
              </section>

              <section class="drawer-section" aria-labelledby="asset-history-heading">
                <h3 id="asset-history-heading">Asset History</h3>
                @if (history().length === 0) {
                  <p class="drawer-muted" data-testid="asset-history-empty">
                    No history entries recorded for this asset yet.
                  </p>
                } @else {
                  <ol class="history-list" data-testid="asset-history-list">
                    @for (entry of history(); track $index) {
                      <li class="history-item">
                        <div class="history-item-head">
                          <strong>{{ entry.eventType ?? 'EVENT' }}</strong>
                          <span>{{ entry.effectiveDate ?? '—' }}</span>
                        </div>
                        <div class="history-item-meta">
                          @if (entry.quantity !== undefined && entry.quantity !== null) {
                            <span>Qty: {{ entry.quantity }}</span>
                          }
                          @if (entry.effectiveEnd) {
                            <span>End: {{ entry.effectiveEnd }}</span>
                          }
                          @if (entry.sourceAmendmentId) {
                            <span>Amendment: <code>{{ entry.sourceAmendmentId }}</code></span>
                          }
                        </div>
                      </li>
                    }
                  </ol>
                }
              </section>
            }
          }
        </div>
      </aside>
    }
  `,
  styles: [
    `
      .drawer-backdrop {
        position: fixed;
        inset: 0;
        background: rgba(0, 0, 0, 0.32);
        z-index: 900;
      }
      .drawer {
        position: fixed;
        top: 0;
        right: 0;
        bottom: 0;
        width: min(460px, 100vw);
        background: var(--mat-sys-surface, #ffffff);
        color: var(--crm-color-ink, #181818);
        box-shadow: -4px 0 24px rgba(0, 0, 0, 0.16);
        z-index: 901;
        display: flex;
        flex-direction: column;
      }
      .drawer-header {
        display: flex;
        align-items: flex-start;
        justify-content: space-between;
        gap: 12px;
        padding: 16px 20px;
        border-bottom: 1px solid var(--mat-sys-outline-variant, #e0e0e0);
      }
      .drawer-header h2 {
        margin: 0;
        font-size: 18px;
      }
      .drawer-subtitle {
        margin: 4px 0 0;
        font-size: 12px;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .drawer-body {
        flex: 1;
        overflow-y: auto;
        padding: 16px 20px;
      }
      .drawer-section {
        margin-bottom: 20px;
      }
      .drawer-section h3 {
        margin: 0 0 8px;
        font-size: 14px;
        text-transform: uppercase;
        letter-spacing: 0.04em;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .drawer-section h4 {
        margin: 0 0 6px;
        font-size: 13px;
      }
      .chain-grid {
        display: grid;
        grid-template-columns: 1fr 1fr;
        gap: 12px;
      }
      .chain-list,
      .history-list {
        list-style: none;
        margin: 0;
        padding: 0;
        display: flex;
        flex-direction: column;
        gap: 8px;
      }
      .history-item {
        padding: 10px 12px;
        border-radius: 6px;
        border: 1px solid var(--mat-sys-outline-variant, #e0e0e0);
        background: var(--mat-sys-surface-container-low, #fafafa);
      }
      .history-item-head {
        display: flex;
        justify-content: space-between;
        gap: 8px;
        font-size: 13px;
      }
      .history-item-meta {
        margin-top: 4px;
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        font-size: 12px;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .hop-meta {
        font-size: 12px;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .drawer-note,
      .drawer-muted {
        margin: 0;
        font-size: 13px;
        color: var(--crm-color-muted, #5c5c5c);
      }
      .drawer-notice {
        display: flex;
        gap: 10px;
        padding: 12px;
        border-radius: 8px;
        background: var(--crm-color-neutral-container, #f3f3f3);
      }
      .drawer-notice p {
        margin: 0 0 4px;
      }
      .drawer-error {
        display: flex;
        align-items: center;
        gap: 8px;
        padding: 10px 12px;
        border-radius: 8px;
        background: var(--crm-color-danger-container, #feded8);
        color: var(--crm-color-danger, #ba0517);
        font-size: 13px;
      }
    `,
  ],
})
export class AssetHistoryDrawerComponent {
  private readonly service = inject(ContractService);

  readonly asset = input<AssetDto | null>(null);
  readonly closed = output<void>();

  readonly state = signal<'loading' | 'ready' | 'denied' | 'failed'>('loading');
  readonly history = signal<AssetHistoryEntryDto[]>([]);
  readonly chain = signal<SupersedeChainDto | null>(null);

  readonly statusLabel = computed(() => {
    const a = this.asset();
    if (!a) {
      return '';
    }
    return ASSET_STATUS_LABELS[a.status] ?? a.status;
  });

  readonly predecessors = computed(() => this.chain()?.predecessors ?? []);
  readonly successors = computed(() => this.chain()?.successors ?? []);
  readonly hasSupersedeHops = computed(
    () => this.predecessors().length > 0 || this.successors().length > 0,
  );

  constructor() {
    effect(() => {
      const current = this.asset();
      if (current) {
        this.load(current.uuid);
      }
    });
  }

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.asset()) {
      this.close();
    }
  }

  reload(): void {
    const current = this.asset();
    if (current) {
      this.load(current.uuid);
    }
  }

  close(): void {
    this.closed.emit();
  }

  private load(assetId: string): void {
    this.state.set('loading');
    this.history.set([]);
    this.chain.set(null);
    forkJoin({
      history: this.service.assetHistory(assetId),
      chain: this.service.assetSupersedeChain(assetId, 'both'),
    }).subscribe({
      next: ({ history, chain }) => {
        this.history.set(history ?? []);
        this.chain.set(chain ?? null);
        this.state.set('ready');
      },
      error: (err: unknown) => {
        this.state.set(isAccessDenied(err) ? 'denied' : 'failed');
      },
    });
  }
}

import { Component, inject, OnInit, signal, computed, ChangeDetectionStrategy } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { LiveAnnouncer } from '@angular/cdk/a11y';
import {
  CdkDrag,
  CdkDragDrop,
  CdkDropList,
  DragDropModule,
} from '@angular/cdk/drag-drop';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatMenuModule } from '@angular/material/menu';
import { MatDialog } from '@angular/material/dialog';
import { CurrencyPipe } from '@angular/common';
import { DealService } from '../deal.service';
import {
  CRM_STATUS_TONES,
  CrmStatusToneName,
  DEFAULT_BASE_CURRENCY,
  DealDto,
  DealStage,
} from '@frontend/shared-models';
import { PageHeaderComponent } from '@frontend/shared-ui';
import { DealLoseReasonDialogComponent } from '../lose-reason-dialog/lose-reason-dialog.component';
import { dealActionErrorMessage } from '../deal-action-error';
import {
  DEAL_STAGE_ORDER,
  canAdvanceDeal,
  canCloseDeal,
  dealStageLabel,
  dealStageTone,
  isOpenDealStage,
} from '../deal-stage';

interface KanbanColumn {
  stage: DealStage;
  label: string;
  /** Status tone of the stage (same family as the stage badge). */
  tone: CrmStatusToneName;
  /** Lane accent: the tone ink as a `var(--crm-*)` reference, never a hex. */
  color: string;
  deals: DealDto[];
  /** Sum of base amounts in the board's base currency (ADR-032). */
  totalValue: number;
  /** Deals with an amount but no base amount in that currency. */
  unconverted: number;
}

@Component({
  selector: 'app-deal-kanban',
  standalone: true,
  imports: [
    RouterLink,
    DragDropModule,
    MatCardModule, MatButtonModule, MatIconModule, MatProgressSpinnerModule,
    MatMenuModule, CurrencyPipe, PageHeaderComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header
      variant="page"
      title="Opportunity pipeline"
      subtitle="Open opportunities by stage"
      icon="view_kanban"
      iconTone="warning"
    >
      <div actions>
        <button mat-icon-button type="button" (click)="router.navigate(['/deals'])" aria-label="Back to deals list">
          <mat-icon>arrow_back</mat-icon>
        </button>
        <button mat-flat-button color="primary" type="button" (click)="router.navigate(['/deals/new'])">
          <mat-icon>add</mat-icon> New opportunity
        </button>
      </div>
    </app-page-header>

    @if (hasBoardResult() && !service.loading() && pipelineTotals(); as totals) {
      <div class="pipeline-totals" aria-label="Pipeline summary">
        <span class="total-chip">{{ totals.count }} open</span>
        <span class="total-chip amount">{{ totals.amount | currency:baseCurrency():'symbol':'1.0-0' }}</span>
        <span class="total-chip weighted">{{ totals.weighted | currency:baseCurrency():'symbol':'1.0-0' }} weighted</span>
        @if (totals.unconverted > 0) {
          <span class="total-chip unconverted" data-testid="unconverted-chip">{{ totals.unconverted }} not converted</span>
        }
      </div>
    }

    @if (service.error()) {
      <div class="error-banner crm-dialog-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span class="banner-text">{{ service.error() }}</span>
        <button mat-button type="button" (click)="onRetry()">Retry</button>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
      </div>
    }

    @if (actionError(); as message) {
      <!-- A refused action is not a load failure: the board stays, and Retry (which reloads) is not offered. -->
      <div class="error-banner crm-dialog-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span class="banner-text">{{ message }}</span>
        <button mat-button type="button" (click)="actionError.set(null)">Dismiss</button>
      </div>
    }

    @if (service.loading()) {
      <div class="loading" role="status" aria-live="polite"><mat-spinner diameter="40"></mat-spinner></div>
    } @else if (hasBoardResult()) {
      <div class="kanban-board" cdkDropListGroup>
        @for (col of columns(); track col.stage) {
          <div
            class="kanban-column"
            [attr.data-tone]="col.tone"
            [style.--kanban-lane-tone]="col.color"
          >
            <div class="column-header">
              <div class="column-heading">
                <span class="column-title">{{ col.label }}</span>
                <span class="column-count">{{ col.deals.length }}</span>
              </div>
              <div class="column-summary">
                {{ col.totalValue | currency:baseCurrency():'symbol':'1.0-0' }}
                @if (col.unconverted > 0) {
                  <span class="column-unconverted">+{{ col.unconverted }} not converted</span>
                }
              </div>
            </div>
            <div
              class="column-cards"
              cdkDropList
              [id]="'kanban-stage-' + col.stage"
              [cdkDropListData]="col.stage"
              [cdkDropListEnterPredicate]="canEnterStage"
              (cdkDropListDropped)="onDrop($event)"
            >
              @for (deal of col.deals; track deal.id) {
                <mat-card
                  class="deal-card"
                  cdkDrag
                  [cdkDragData]="deal"
                  [cdkDragDisabled]="!canClose(deal.stage) || actionLoading()"
                  (click)="router.navigate(['/deals', deal.id])"
                >
                  <div *cdkDragPlaceholder class="deal-card-placeholder" aria-hidden="true"></div>
                  <div class="card-top">
                    <a
                      class="card-title card-title-link"
                      [routerLink]="['/deals', deal.id]"
                      draggable="false"
                      (click)="$event.stopPropagation()"
                    >{{ deal.name }}</a>
                    @if (canClose(deal.stage)) {
                      <button
                        mat-icon-button
                        class="card-menu-btn"
                        [matMenuTriggerFor]="cardMenu"
                        [disabled]="actionLoading()"
                        (click)="$event.stopPropagation()"
                        aria-label="Deal stage actions"
                      >
                        <mat-icon>more_vert</mat-icon>
                      </button>
                      <mat-menu #cardMenu="matMenu">
                        @if (canAdvance(deal.stage)) {
                          <button mat-menu-item (click)="onAdvance(deal); $event.stopPropagation()" [disabled]="actionLoading()">
                            <mat-icon>arrow_forward</mat-icon><span>Advance Stage</span>
                          </button>
                        }
                        <button mat-menu-item (click)="onWin(deal); $event.stopPropagation()" [disabled]="actionLoading()">
                          <mat-icon>emoji_events</mat-icon><span>Mark Won</span>
                        </button>
                        <button mat-menu-item (click)="onLose(deal); $event.stopPropagation()" [disabled]="actionLoading()">
                          <mat-icon>cancel</mat-icon><span>Mark Lost</span>
                        </button>
                      </mat-menu>
                    }
                  </div>
                  @if (deal.amount) {
                    <div class="card-amount">{{ deal.amount | currency:(deal.currency || 'USD'):'symbol':'1.0-0' }}</div>
                  }
                  @if (deal.primaryContactName) {
                    <div class="card-contact card-meta">
                      <mat-icon class="card-icon" aria-hidden="true">person</mat-icon>
                      {{ deal.primaryContactName }}
                    </div>
                  }
                  @if (deal.organizationName) {
                    <div class="card-org card-meta">
                      <mat-icon class="card-icon" aria-hidden="true">business</mat-icon>
                      {{ deal.organizationName }}
                    </div>
                  }
                </mat-card>
              }
              @if (col.deals.length === 0) {
                <div class="empty-column">No deals</div>
              }
            </div>
          </div>
        }
      </div>
    }
  `,
  styles: `
    :host { display: block; }

    /* Open-pipeline summary: neutral pills (§5.8 shape), warning tone only for unconverted deals. */
    .pipeline-totals {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
      margin: 0 0 var(--crm-space-md, 12px);
    }
    .total-chip {
      display: inline-flex;
      align-items: center;
      height: 22px;
      padding: 0 var(--crm-space-sm, 8px);
      border-radius: var(--crm-radius-badge, 15rem);
      background: var(--crm-color-surface, #fff);
      box-shadow: inset 0 0 0 1px var(--crm-color-line, #e5e5e5);
      color: var(--crm-color-ink, #181818);
      font-size: var(--crm-font-size-xs, 0.75rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      line-height: 18px;
      white-space: nowrap;
    }
    .total-chip.unconverted {
      background: var(--crm-color-warning-container, #fef1cd);
      box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--crm-color-warning-ink, #8c4b02) 35%, transparent);
    }

    .loading { display: flex; justify-content: center; padding: var(--crm-space-xxl, 32px); }
    .banner-text { flex: 1; min-width: 0; }

    /* Board: lanes scroll horizontally; each lane is a neutral band with a 1px line. */
    .kanban-board {
      display: flex;
      gap: var(--crm-space-md, 12px);
      overflow-x: auto;
      padding-bottom: var(--crm-space-lg, 16px);
      min-height: 500px;
      align-items: stretch;
    }
    .kanban-column {
      flex: 0 0 272px;
      display: flex;
      flex-direction: column;
      min-width: 0;
      background: var(--crm-color-neutral-container, #f3f3f3);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-md, 8px);
      overflow: hidden;
    }
    .column-header {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xxs, 2px);
      padding: var(--crm-space-sm, 8px) var(--crm-space-md, 12px);
      background: var(--crm-color-neutral-container, #f3f3f3);
      border-top: 4px solid var(--kanban-lane-tone, var(--crm-color-line-strong, #c9c9c9));
      border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .column-heading {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--crm-space-sm, 8px);
    }
    .column-title {
      font-size: var(--crm-font-size-sm, 0.8125rem);
      font-weight: var(--crm-font-weight-bold, 700);
      color: var(--crm-color-ink, #181818);
      overflow-wrap: anywhere;
    }
    .column-count {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      min-width: 24px;
      height: 22px;
      padding: 0 var(--crm-space-sm, 8px);
      border-radius: var(--crm-radius-badge, 15rem);
      background: var(--crm-color-surface, #fff);
      box-shadow: inset 0 0 0 1px var(--crm-color-line, #e5e5e5);
      color: var(--crm-color-ink, #181818);
      font-size: var(--crm-font-size-xs, 0.75rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      line-height: 18px;
    }
    .column-summary {
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-muted, #5c5c5c);
    }
    .column-unconverted {
      margin-left: var(--crm-space-xs, 4px);
      color: var(--crm-color-warning-ink, #8c4b02);
    }

    .column-cards {
      flex: 1;
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-sm, 8px);
      padding: var(--crm-space-sm, 8px);
      overflow-y: auto;
    }

    /* Card (§5.7 surface, kanban radius md). */
    .deal-card {
      cursor: pointer;
      padding: var(--crm-space-md, 12px);
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-md, 8px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      color: var(--crm-color-ink, #181818);
      font-size: var(--crm-font-size-sm, 0.8125rem);
    }
    .deal-card:hover { border-color: var(--crm-color-line-strong, #c9c9c9); }
    .card-top { display: flex; align-items: flex-start; gap: var(--crm-space-xs, 4px); }
    .card-title {
      flex: 1;
      min-width: 0;
      margin-bottom: var(--crm-space-xs, 4px);
      font-size: var(--crm-font-size-sm, 0.8125rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      line-height: 1.4;
      overflow-wrap: anywhere;
    }
    .card-title-link {
      color: var(--crm-color-brand, #066afe);
      text-decoration: none;
      border-radius: var(--crm-radius-xs, 4px);
    }
    .card-title-link:hover { color: var(--crm-color-brand-strong, #0250d9); text-decoration: underline; }
    .card-title-link:focus-visible { text-decoration: underline; }
    .deal-card:has(.card-title-link:focus-visible) {
      border-color: var(--crm-color-brand, #066afe);
    }
    .card-menu-btn {
      width: 32px;
      height: 32px;
      padding: var(--crm-space-xs, 4px);
      margin: calc(-1 * var(--crm-space-xs, 4px)) calc(-1 * var(--crm-space-sm, 8px)) 0 0;
      color: var(--crm-color-muted, #5c5c5c);
    }
    .card-amount {
      margin-bottom: var(--crm-space-xs, 4px);
      font-size: var(--crm-font-size-sm, 0.8125rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      color: var(--crm-color-ink, #181818);
    }
    .card-meta {
      display: flex;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-muted, #5c5c5c);
      overflow-wrap: anywhere;
    }
    .card-icon {
      flex-shrink: 0;
      width: 16px;
      height: 16px;
      font-size: 16px;
      color: var(--crm-color-weak, #747474);
    }
    .empty-column {
      padding: var(--crm-space-xl, 24px) var(--crm-space-sm, 8px);
      border: 1px dashed var(--crm-color-line-strong, #c9c9c9);
      border-radius: var(--crm-radius-md, 8px);
      text-align: center;
      font-size: var(--crm-font-size-sm, 0.8125rem);
      color: var(--crm-color-muted, #5c5c5c);
    }

    /* Drag and drop. */
    .deal-card-placeholder {
      min-height: 76px;
      border-radius: var(--crm-radius-md, 8px);
      border: 1px dashed var(--crm-color-brand, #066afe);
      background: var(--crm-color-brand-container, #eef4ff);
    }
    .deal-card.cdk-drag-preview {
      border: 1px solid var(--crm-color-brand, #066afe);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-surface, #fff);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
    }
    .deal-card.cdk-drag-animating {
      transition: transform 200ms cubic-bezier(0, 0, 0.2, 1);
    }
    .column-cards.cdk-drop-list-dragging .deal-card:not(.cdk-drag-placeholder) {
      transition: transform 200ms cubic-bezier(0, 0, 0.2, 1);
    }
    .column-cards.cdk-drop-list-receiving {
      background: var(--crm-color-brand-container, #eef4ff);
    }
  `,
})
export class DealKanbanComponent implements OnInit {
  readonly service = inject(DealService);
  readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly liveAnnouncer = inject(LiveAnnouncer);
  // The shared array may still contain rows from the list route before the first board load.
  private readonly initialListResultVersion = this.service.listResultVersion();
  protected readonly hasBoardResult = computed(() => this.service.listResultVersion() !== this.initialListResultVersion);

  readonly actionLoading = signal(false);
  /** Error from Advance / Won / Lost; kept apart from the service's load error so the board stays visible. */
  readonly actionError = signal<string | null>(null);

  /** Enter predicate shared across all stage columns (stable reference for CDK). */
  readonly canEnterStage = (
    drag: CdkDrag<DealDto>,
    drop: CdkDropList<DealStage>,
  ): boolean => this.canTransition(drag.data, drop.data);

  /**
   * Currency for every total on the board. Prefer the base currency already on the deal,
   * then the pipeline summary, then the catalog default. Never inferred by summing `amount`.
   */
  baseCurrency = computed(() => {
    const fromDeal = this.service.deals().find((deal) => deal.baseCurrency)?.baseCurrency;
    if (fromDeal) {
      return fromDeal;
    }
    const fromSummary = this.service.pipelineSummary()?.find((stage) => stage.baseCurrency)?.baseCurrency;
    return fromSummary ?? DEFAULT_BASE_CURRENCY;
  });

  /** Single-pass O(stages + deals) bucketing; column totals add base amounts only. */
  columns = computed<KanbanColumn[]>(() => {
    const deals = this.service.deals();
    const base = this.baseCurrency();
    const stageMap = new Map<DealStage, { deals: DealDto[]; totalValue: number; unconverted: number }>();
    for (const stage of DEAL_STAGE_ORDER) {
      stageMap.set(stage, { deals: [], totalValue: 0, unconverted: 0 });
    }
    for (const d of deals) {
      const bucket = stageMap.get(d.stage);
      if (bucket) {
        bucket.deals.push(d);
        const contribution = baseAmountContribution(d, base);
        bucket.totalValue += contribution.amount;
        bucket.unconverted += contribution.unconverted;
      }
    }
    return DEAL_STAGE_ORDER.map((stage) => {
      const bucket = stageMap.get(stage) ?? { deals: [], totalValue: 0, unconverted: 0 };
      return {
        stage,
        label: dealStageLabel(stage),
        tone: dealStageTone(stage),
        color: CRM_STATUS_TONES[dealStageTone(stage)].ink,
        deals: bucket.deals,
        totalValue: bucket.totalValue,
        unconverted: bucket.unconverted,
      };
    });
  });

  /**
   * Open-pipeline header from deal DTO base-currency fields (BC-13-05).
   * `amount` in the deal currency is never added, so mixed currencies cannot be summed.
   */
  pipelineTotals = computed(() => {
    const base = this.baseCurrency();
    const open = this.service.deals().filter((deal) => isOpenDealStage(deal.stage));
    let amount = 0;
    let weighted = 0;
    let unconverted = 0;
    for (const deal of open) {
      const contribution = baseAmountContribution(deal, base);
      amount += contribution.amount;
      weighted += contribution.weighted;
      unconverted += contribution.unconverted;
    }
    return {
      count: open.length,
      amount,
      weighted,
      unconverted,
    };
  });

  ngOnInit(): void {
    this.service.list(0, 200, 'createdAt,desc');
    this.service.loadPipelineSummary();
  }

  clearError(): void {
    this.service.error.set(null);
  }

  onRetry(): void {
    this.refreshBoard();
  }

  canAdvance(stage: DealStage): boolean {
    return canAdvanceDeal(stage);
  }

  canClose(stage: DealStage): boolean {
    return canCloseDeal(stage);
  }

  canTransition(deal: DealDto | undefined, targetStage: DealStage): boolean {
    if (!deal || this.actionLoading()) {
      return false;
    }
    if (deal.stage === targetStage) {
      return true;
    }
    if (targetStage === 'WON' || targetStage === 'LOST') {
      return canCloseDeal(deal.stage);
    }
    if (!canAdvanceDeal(deal.stage)) {
      return false;
    }
    const sourceIndex = DEAL_STAGE_ORDER.indexOf(deal.stage);
    return sourceIndex >= 0 && DEAL_STAGE_ORDER[sourceIndex + 1] === targetStage;
  }

  onDrop(event: CdkDragDrop<DealStage, DealStage, DealDto>): void {
    if (!event.isPointerOverContainer || event.previousContainer === event.container) {
      return;
    }
    const deal = event.item.data;
    const targetStage = event.container.data;
    if (!deal || deal.stage === targetStage || !this.canTransition(deal, targetStage)) {
      return;
    }
    if (targetStage === 'LOST') {
      this.onLose(deal);
      return;
    }
    if (targetStage === 'WON') {
      this.executeWin(deal);
      return;
    }
    this.onAdvance(deal);
  }

  onAdvance(deal: DealDto): void {
    this.actionLoading.set(true);
    this.service.advanceStage(deal.id).subscribe({
      next: (updated) => this.commitStage(updated),
      error: (err) => this.failStage(err, 'Could not advance this opportunity'),
    });
  }

  onWin(deal: DealDto): void {
    if (!confirm(`Mark "${deal.name}" as Won?`)) return;
    this.executeWin(deal);
  }

  private executeWin(deal: DealDto): void {
    this.actionLoading.set(true);
    this.service.markWon(deal.id).subscribe({
      next: (updated) => this.commitStage(updated),
      error: (err) => this.failStage(err, 'Could not mark this opportunity as Won'),
    });
  }

  onLose(deal: DealDto): void {
    const dialogRef = this.dialog.open(DealLoseReasonDialogComponent, { width: '500px' });
    dialogRef.afterClosed().subscribe((reason: string | undefined) => {
      if (!reason) return;
      this.actionLoading.set(true);
      this.service.markLost(deal.id, reason).subscribe({
        next: (updated) => this.commitStage(updated),
        error: (err) => this.failStage(err, 'Could not mark this opportunity as Lost'),
      });
    });
  }

  private commitStage(updated: DealDto): void {
    this.actionError.set(null);
    this.service.applyStageChange(updated);
    this.actionLoading.set(false);
    this.refreshBoard();
    void this.liveAnnouncer.announce(
      `Moved "${updated.name}" to ${dealStageLabel(updated.stage)}`,
      'polite',
    );
  }

  private failStage(err: unknown, fallback: string): void {
    this.actionLoading.set(false);
    const message = dealActionErrorMessage(err, fallback);
    this.actionError.set(message);
    void this.liveAnnouncer.announce(message, 'assertive');
  }

  private refreshBoard(): void {
    this.service.list(0, 200, 'createdAt,desc');
    this.service.loadPipelineSummary();
  }
}

/** Adds base-currency fields only. A transaction `amount` never enters the total. */
function baseAmountContribution(
  deal: DealDto,
  baseCurrency: string,
): { amount: number; weighted: number; unconverted: number } {
  if (deal.baseAmount != null && deal.baseCurrency === baseCurrency) {
    return {
      amount: deal.baseAmount,
      weighted: deal.baseWeightedAmount ?? 0,
      unconverted: 0,
    };
  }
  if (deal.amount != null) {
    return { amount: 0, weighted: 0, unconverted: 1 };
  }
  return { amount: 0, weighted: 0, unconverted: 0 };
}

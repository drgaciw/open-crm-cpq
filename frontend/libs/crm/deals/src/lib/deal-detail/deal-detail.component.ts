import { Component, computed, effect, inject, input, signal, untracked, ChangeDetectionStrategy } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatChipsModule } from '@angular/material/chips';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatDividerModule } from '@angular/material/divider';
import { MatDialog } from '@angular/material/dialog';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { DealDto, DealStage } from '@frontend/shared-models';
import { DealService } from '../deal.service';
import { DealLoseReasonDialogComponent } from '../lose-reason-dialog/lose-reason-dialog.component';
import { SellerReadinessPanelComponent } from '../seller-readiness-panel/seller-readiness-panel.component';
import { dealActionErrorMessage } from '../deal-action-error';
import { AdvisoryChipComponent, AgentPanelComponent, PageHeaderComponent, StagePathComponent, StagePathItem, StagePathState } from '@frontend/shared-ui';
import { DEAL_STAGE_ORDER, canAdvanceDeal, canCloseDeal, dealStageColor, dealStageLabel } from '../deal-stage';

@Component({
  selector: 'app-deal-detail',
  standalone: true,
  imports: [
    RouterLink, MatCardModule, MatButtonModule, MatIconModule, MatChipsModule,
    MatProgressSpinnerModule, MatDividerModule, CurrencyPipe, DatePipe,
    AdvisoryChipComponent, AgentPanelComponent, StagePathComponent, PageHeaderComponent,
    SellerReadinessPanelComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (service.error()) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ service.error() }}</span>
        <button mat-button type="button" (click)="onRetry()">Retry</button>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
      </div>
    }

    @if (service.loading()) {
      <div class="loading" role="status" aria-live="polite"><mat-spinner diameter="40" aria-label="Loading opportunity"></mat-spinner></div>
    } @else if (service.selectedDeal(); as deal) {
      <app-page-header
        class="detail-header"
        variant="record"
        objectLabel="Opportunity"
        icon="monetization_on"
        iconTone="warning"
        [title]="deal.name"
      >
        <span status class="stage-badge" [style.background]="stageColor(deal.stage)">
          {{ stageLabel(deal.stage) }}
        </span>
        <div actions class="header-actions">
          <button mat-icon-button type="button" (click)="goBack()" aria-label="Go back to deals"><mat-icon>arrow_back</mat-icon></button>
          <button mat-stroked-button type="button" (click)="onEdit()" [disabled]="actionLoading()">
            <mat-icon>edit</mat-icon> Edit
          </button>
          @if (canStartQuoteWizard(deal)) {
            <button
              mat-stroked-button
              type="button"
              (click)="onStartQuoteWizard(deal)"
              [disabled]="actionLoading()"
              data-testid="start-quote-wizard"
              title="Start guided quote wizard for this opportunity"
            >
              <mat-icon>auto_fix_high</mat-icon> Start Quote Wizard
            </button>
          }
          @if (canAdvance(deal.stage)) {
            <button mat-flat-button color="primary" type="button" (click)="onAdvance()" [disabled]="actionLoading()">
              @if (actionLoading()) {
                <mat-spinner diameter="18" class="btn-spinner" aria-label="Updating opportunity stage"></mat-spinner>
              } @else {
                <mat-icon>arrow_forward</mat-icon>
              }
              Advance Stage
            </button>
          }
          @if (canClose(deal.stage)) {
            <button mat-flat-button class="win-btn" type="button" (click)="onWin()" [disabled]="actionLoading()">
              <mat-icon>emoji_events</mat-icon> Won
            </button>
            <button mat-stroked-button color="warn" type="button" (click)="onLose()" [disabled]="actionLoading()">
              <mat-icon>cancel</mat-icon> Lost
            </button>
          }
        </div>
        <div highlights class="record-highlights">
          <div class="highlight">
            <span class="highlight-label">Account</span>
            <span class="highlight-value">
              @if (deal.organizationId) {
                <a [routerLink]="['/organizations', deal.organizationId]">{{ deal.organizationName || ('Organization ' + deal.organizationId) }}</a>
              } @else {
                —
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Amount</span>
            <span class="highlight-value">{{ deal.amount !== null && deal.amount !== undefined ? (deal.amount | currency:(deal.currency || 'USD'):'symbol':'1.0-0') : '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Close Date</span>
            <span class="highlight-value">{{ deal.expectedCloseDate ? (deal.expectedCloseDate | date:'mediumDate') : '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Probability</span>
            <span class="highlight-value">{{ deal.probability !== null && deal.probability !== undefined ? deal.probability + '%' : '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Owner</span>
            <span class="highlight-value">{{ deal.ownerId || '—' }}</span>
          </div>
        </div>
      </app-page-header>

      <app-stage-path
        class="deal-stage-path"
        [stages]="stagePathItems()"
        [interactive]="false"
        [currentStageId]="deal.stage"
        ariaLabel="Opportunity stage progression"
      />

      <app-agent-panel
        title="Opportunity advisory"
        state="disabled"
      />

      <div class="detail-grid">
        <mat-card>
          <mat-card-header><mat-card-title>Opportunity</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="info-grid">
              <div class="info-item"><span class="label">Amount</span><span class="value">{{ deal.amount !== null && deal.amount !== undefined ? (deal.amount | currency:(deal.currency || 'USD'):'symbol':'1.0-0') : '—' }}</span></div>
              <div class="info-item" data-testid="deal-currency"><span class="label">Currency</span><span class="value">{{ deal.currency || '—' }}</span></div>
              <div class="info-item" data-testid="deal-stage"><span class="label">Stage</span><span class="value">{{ stageLabel(deal.stage) }}</span></div>
              <div class="info-item" data-testid="deal-owner"><span class="label">Owner</span><span class="value">{{ deal.ownerId || '—' }}</span></div>
              @if (deal.amount && deal.baseCurrency && deal.baseCurrency !== deal.currency) {
                <div class="info-item" data-testid="base-amount"><span class="label">Amount ({{ deal.baseCurrency }})</span><span class="value">{{ deal.baseAmount | currency:deal.baseCurrency:'symbol':'1.0-0' }} at {{ deal.fxRate }} ({{ deal.fxSource }}, {{ deal.fxRateAsOf | date:'mediumDate' }})</span></div>
              } @else if (deal.amount && !deal.baseCurrency) {
                <div class="info-item" data-testid="base-amount-missing"><span class="label">Base amount</span><span class="value">Not converted: no FX rate for {{ deal.currency }}</span></div>
              }
              <div class="info-item" data-testid="deal-probability"><span class="label">Probability</span><span class="value-row"><span class="value">{{ deal.probability !== null && deal.probability !== undefined ? deal.probability + '%' : '—' }}</span><app-advisory-chip [notActive]="true" /></span></div>
              <div class="info-item"><span class="label">Expected Close</span><span class="value">{{ deal.expectedCloseDate ? (deal.expectedCloseDate | date:'mediumDate') : '—' }}</span></div>
              <div class="info-item" data-testid="deal-term"><span class="label">Term</span><span class="value">{{ deal.termMonths ? deal.termMonths + (deal.termMonths === 1 ? ' month' : ' months') : '—' }}</span></div>
              <div class="info-item"><span class="label">Created</span><span class="value">{{ deal.createdAt | date:'mediumDate' }}</span></div>
            </div>
          </mat-card-content>
        </mat-card>

        <mat-card>
          <mat-card-header><mat-card-title>Relationships</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="relationship-list">
              @if (deal.primaryContactId) {
                <div class="rel-item">
                  <mat-icon>person</mat-icon>
                  <a [routerLink]="['/contacts', deal.primaryContactId]" class="link">
                    {{ deal.primaryContactName }}
                  </a>
                </div>
              }
              @if (deal.organizationId) {
                <div class="rel-item" data-testid="deal-organization">
                  <mat-icon>business</mat-icon>
                  <a [routerLink]="['/organizations', deal.organizationId]" class="link">
                    {{ deal.organizationName || ('Organization ' + deal.organizationId) }}
                  </a>
                </div>
              }
              @if (!deal.primaryContactId && !deal.organizationId) {
                <p class="no-relations">No linked contacts or organizations.</p>
              }
            </div>
          </mat-card-content>
        </mat-card>

        <app-seller-readiness-panel class="full-width" [dealId]="deal.id" />

        @if (deal.lostReason) {
          <mat-card class="full-width lost-card">
            <mat-card-header><mat-card-title>Lost Reason</mat-card-title></mat-card-header>
            <mat-card-content><p>{{ deal.lostReason }}</p></mat-card-content>
          </mat-card>
        }

        @if (deal.description) {
          <mat-card class="full-width">
            <mat-card-header><mat-card-title>Description</mat-card-title></mat-card-header>
            <mat-card-content><p>{{ deal.description }}</p></mat-card-content>
          </mat-card>
        }
      </div>
    }
  `,
  styles: `
    .loading { display: flex; justify-content: center; padding: var(--crm-space-xxl, 32px); }
    .error-banner {
      display: flex;
      align-items: center;
      gap: var(--crm-space-sm, 8px);
      margin: 0 0 var(--crm-space-lg, 16px);
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
      border-radius: var(--crm-radius-md, 8px);
      background: var(--crm-color-danger-container, #feded8);
      color: var(--crm-color-danger, #ba0517);
    }
    .deal-stage-path { display: block; margin-bottom: var(--crm-space-lg, 16px); }
    app-agent-panel { display: block; margin-bottom: var(--crm-space-lg, 16px); }
    .value-row { display: inline-flex; align-items: center; gap: var(--crm-space-sm, 8px); flex-wrap: wrap; }
    .stage-badge {
      display: inline-flex;
      align-items: center;
      color: var(--crm-color-on-brand, #fff);
      padding: var(--crm-space-xxs, 2px) var(--crm-space-md, 12px);
      border-radius: 15rem;
      font-size: 0.75rem;
      font-weight: 600;
      line-height: 1.5;
    }
    .win-btn {
      background: var(--crm-color-success, #2e844a);
      color: var(--crm-color-on-brand, #fff);
    }
    .btn-spinner { display: inline-block; margin-right: var(--crm-space-sm, 8px); }
    .record-highlights { display: contents; }
    .detail-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 380px), 1fr));
      gap: var(--crm-space-lg, 16px);
      overflow-wrap: anywhere;
    }
    .detail-grid mat-card {
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
    }
    .detail-grid mat-card-title {
      font-size: 0.875rem;
      font-weight: 600;
      line-height: 1.4;
      color: var(--crm-color-ink, #181818);
    }
    .full-width { grid-column: 1 / -1; }
    .info-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--crm-space-md, 12px) var(--crm-space-xl, 24px);
      padding: var(--crm-space-sm, 8px) 0;
    }
    .info-item {
      display: flex;
      flex-direction: column;
      gap: var(--crm-space-xxs, 2px);
      min-width: 0;
      padding-bottom: var(--crm-space-xs, 4px);
      border-bottom: 1px solid var(--crm-color-line, #e5e5e5);
    }
    .label { font-size: 0.75rem; line-height: 1.25; color: var(--crm-color-muted, #5c5c5c); }
    .value { font-size: 0.875rem; color: var(--crm-color-ink, #181818); }
    .relationship-list { padding: var(--crm-space-sm, 8px) 0; display: flex; flex-direction: column; gap: var(--crm-space-md, 12px); }
    .rel-item { display: flex; align-items: center; gap: var(--crm-space-sm, 8px); }
    .rel-item mat-icon { color: var(--crm-color-weak, #747474); }
    .link { color: var(--crm-color-brand, #066afe); text-decoration: none; }
    .link:hover { text-decoration: underline; }
    .no-relations { color: var(--crm-color-muted, #5c5c5c); font-style: italic; margin: 0; }
    .lost-card { border-left: 4px solid var(--crm-color-danger, #ba0517); }
    @media (max-width: 600px) {
      .info-grid { grid-template-columns: minmax(0, 1fr); }
    }
  `,
})
export class DealDetailComponent {
  readonly service = inject(DealService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  readonly stagePathItems = computed<StagePathItem[]>(() => {
    const deal = this.service.selectedDeal();
    if (!deal) {
      return [];
    }
    const currentIndex = DEAL_STAGE_ORDER.indexOf(deal.stage);
    return DEAL_STAGE_ORDER.map((stage, index): StagePathItem => {
      let state: StagePathState;
      if (deal.stage === 'LOST') {
        state = stage === 'LOST' ? 'danger' : 'upcoming';
      } else if (deal.stage === 'WON') {
        if (stage === 'WON') {
          state = 'active';
        } else if (stage === 'LOST') {
          state = 'upcoming';
        } else {
          state = 'completed';
        }
      } else if (index < currentIndex) {
        state = 'completed';
      } else if (index === currentIndex) {
        state = 'active';
      } else {
        state = 'upcoming';
      }
      return {
        id: stage,
        label: dealStageLabel(stage),
        state,
      };
    });
  });

  id = input.required<string>();
  readonly actionLoading = signal(false);

  stageColor(stage: DealStage): string {
    return dealStageColor(stage);
  }

  stageLabel(stage: DealStage): string {
    return dealStageLabel(stage);
  }

  canAdvance(stage: DealStage): boolean {
    return canAdvanceDeal(stage);
  }

  canClose(stage: DealStage): boolean {
    return canCloseDeal(stage);
  }

  constructor() {
    effect(() => {
      const recordId = Number(this.id());
      untracked(() => this.service.getById(recordId));
    });
  }

  clearError(): void {
    this.service.error.set(null);
  }

  onRetry(): void {
    this.service.getById(Number(this.id()));
  }

  goBack(): void {
    this.router.navigate(['/deals']);
  }

  onEdit(): void {
    this.router.navigate(['/deals', this.id(), 'edit']);
  }

  canStartQuoteWizard(deal: DealDto): boolean {
    return Number.isInteger(deal.id) && deal.id > 0 && deal.stage !== 'LOST';
  }

  onStartQuoteWizard(deal: DealDto): void {
    if (!this.canStartQuoteWizard(deal)) return;
    const customerName = deal.organizationName?.trim() || deal.name?.trim();
    const queryParams: Record<string, string> = {
      source: 'opportunity',
      dealId: String(deal.id),
    };
    if (deal.uuid?.trim()) {
      queryParams['dealUuid'] = deal.uuid.trim();
    }
    if (deal.organizationId && Number.isInteger(deal.organizationId) && deal.organizationId > 0) {
      queryParams['organizationId'] = String(deal.organizationId);
    }
    if (customerName) {
      queryParams['customerName'] = customerName;
    }
    void this.router.navigate(['/quotes', 'wizard'], { queryParams });
  }

  onAdvance(): void {
    this.actionLoading.set(true);
    this.service.advanceStage(Number(this.id())).subscribe({
      next: (updated) => this.commitStage(updated),
      error: (err) => this.failStage(err, 'Could not advance this opportunity'),
    });
  }

  onWin(): void {
    if (!confirm('Mark this deal as Won?')) return;
    this.actionLoading.set(true);
    this.service.markWon(Number(this.id())).subscribe({
      next: (updated) => this.commitStage(updated),
      error: (err) => this.failStage(err, 'Could not mark this opportunity as Won'),
    });
  }

  onLose(): void {
    const dialogRef = this.dialog.open(DealLoseReasonDialogComponent, { width: '500px' });
    dialogRef.afterClosed().subscribe((reason: string | undefined) => {
      if (!reason) return;
      this.actionLoading.set(true);
      this.service.markLost(Number(this.id()), reason).subscribe({
        next: (updated) => this.commitStage(updated),
        error: (err) => this.failStage(err, 'Could not mark this opportunity as Lost'),
      });
    });
  }

  private commitStage(updated: DealDto): void {
    const current = this.service.selectedDeal();
    const merged = current && current.id === updated.id ? { ...current, ...updated } : updated;
    this.service.applyStageChange(merged);
    this.service.selectedDeal.set(merged);
    this.actionLoading.set(false);
  }

  private failStage(err: unknown, fallback: string): void {
    this.actionLoading.set(false);
    this.service.error.set(dealActionErrorMessage(err, fallback));
  }
}

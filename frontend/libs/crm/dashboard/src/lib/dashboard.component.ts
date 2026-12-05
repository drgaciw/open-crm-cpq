import { ChangeDetectionStrategy, Component, inject, OnInit, signal, computed } from '@angular/core';
import { RouterLink } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTableModule } from '@angular/material/table';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { forkJoin } from 'rxjs';
import {
  CRM_STATUS_TONES,
  CrmStatusToneName,
  DEFAULT_BASE_CURRENCY,
  DealDto,
  DealStage,
  LeadDto,
  PipelineSummaryDto,
  SpringPageResponse,
  STAGE_LABELS,
} from '@frontend/shared-models';
import { LeadService } from '@frontend/crm-leads';
import { EmptyStateComponent, PageHeaderComponent, StatusBadgeComponent } from '@frontend/shared-ui';

/**
 * Stage -> tone, mirroring the deal pill in `StatusBadgeComponent` (spec-checked against it).
 * Local because `@frontend/crm-deals` only exports its routes; a shared stage-tone map in
 * `@frontend/shared-models` would let both use one source.
 */
export const DASHBOARD_STAGE_TONES: Readonly<Record<DealStage, CrmStatusToneName>> = {
  PROSPECTING: 'info',
  QUALIFICATION: 'infoStrong',
  NEEDS_ANALYSIS: 'teal',
  PROPOSAL: 'warning',
  NEGOTIATION: 'accent',
  WON: 'success',
  LOST: 'danger',
};

@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [
    RouterLink,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatTableModule,
    MatProgressSpinnerModule,
    CurrencyPipe,
    DatePipe,
    PageHeaderComponent,
    StatusBadgeComponent,
    EmptyStateComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-page-header
      variant="page"
      title="Dashboard"
      subtitle="Overview of your CRM pipeline"
      icon="dashboard"
      iconTone="brand"
    />

    @if (loading()) {
      <div class="loading" role="status" aria-live="polite">
        <mat-spinner diameter="40"></mat-spinner>
      </div>
    } @else if (loadError()) {
      <div class="error-banner crm-dialog-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span class="banner-text">{{ loadError() }}</span>
        <button mat-button type="button" (click)="retry()">Retry</button>
      </div>
    } @else {
      <!-- KPI Cards -->
      <div class="kpi-grid">
        <mat-card class="crm-card kpi-card">
          <span class="kpi-icon-tile kpi-icon-tile--info" aria-hidden="true">
            <mat-icon class="kpi-icon kpi-icon--info">handshake</mat-icon>
          </span>
          <div class="kpi-info">
            <span class="kpi-label">Total Deals</span>
            <span class="kpi-value">{{ totalDeals() }}</span>
          </div>
        </mat-card>
        <mat-card class="crm-card kpi-card">
          <span class="kpi-icon-tile kpi-icon-tile--success" aria-hidden="true">
            <mat-icon class="kpi-icon kpi-icon--success">attach_money</mat-icon>
          </span>
          <div class="kpi-info">
            <span class="kpi-label">Pipeline Value</span>
            <span class="kpi-value">{{ totalValue() | currency:baseCurrency():'symbol':'1.0-0' }}</span>
            @if (unconvertedCount() > 0) {
              <span class="kpi-note" data-testid="unconverted-note">
                {{ unconvertedCount() }} {{ unconvertedCount() === 1 ? 'deal' : 'deals' }} not converted to {{ baseCurrency() }}
              </span>
            }
          </div>
        </mat-card>
        <mat-card class="crm-card kpi-card">
          <span class="kpi-icon-tile kpi-icon-tile--warning" aria-hidden="true">
            <mat-icon class="kpi-icon kpi-icon--warning">leaderboard</mat-icon>
          </span>
          <div class="kpi-info">
            <span class="kpi-label">Total Leads</span>
            <span class="kpi-value">{{ totalLeadCount() }}</span>
          </div>
        </mat-card>
        <mat-card class="crm-card kpi-card">
          <span class="kpi-icon-tile kpi-icon-tile--brand" aria-hidden="true">
            <mat-icon class="kpi-icon kpi-icon--brand">emoji_events</mat-icon>
          </span>
          <div class="kpi-info">
            <span class="kpi-label">Won Value</span>
            <span class="kpi-value">{{ wonValue() | currency:baseCurrency():'symbol':'1.0-0' }}</span>
          </div>
        </mat-card>
      </div>

      <!-- Pipeline Breakdown -->
      @if (pipeline().length > 0) {
        <mat-card class="crm-card pipeline-card">
          <mat-card-header><mat-card-title>Pipeline Breakdown</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="pipeline-bars">
              @for (stage of pipelineStages; track stage) {
                <div class="pipeline-row" [attr.data-tone]="stageTone(stage)">
                  <span class="stage-name">{{ stageLabel(stage) }}</span>
                  <div class="bar-container">
                    <div class="bar" [style.width.%]="barWidth(stage)" [style.background]="stageColor(stage)"></div>
                  </div>
                  <span class="stage-stats">
                    {{ stageCount(stage) }} deals &middot; {{ stageValue(stage) | currency:baseCurrency():'symbol':'1.0-0' }}
                  </span>
                </div>
              }
            </div>
          </mat-card-content>
        </mat-card>
      }

      <!-- Recent Activity -->
      <div class="activity-grid">
        <mat-card class="crm-card">
          <mat-card-header>
            <mat-card-title>Recent Deals</mat-card-title>
            <span class="card-spacer"></span>
            <a mat-button [routerLink]="['/deals']">View All</a>
          </mat-card-header>
          <mat-card-content>
            @if (recentDeals().length === 0) {
              <app-empty-state
                class="empty-text"
                icon="handshake"
                title="No recent deals."
                message="New opportunities appear here as they are created."
              />
            } @else {
              <table mat-table [dataSource]="recentDeals()" [trackBy]="trackById" class="compact-table">
                <ng-container matColumnDef="name">
                  <th mat-header-cell *matHeaderCellDef>Name</th>
                  <td mat-cell *matCellDef="let d"><a [routerLink]="['/deals', d.id]" class="link">{{ d.name }}</a></td>
                </ng-container>
                <ng-container matColumnDef="amount">
                  <th mat-header-cell *matHeaderCellDef>Amount</th>
                  <td mat-cell *matCellDef="let d">{{ d.amount | currency:(d.currency || 'USD'):'symbol':'1.0-0' }}</td>
                </ng-container>
                <ng-container matColumnDef="stage">
                  <th mat-header-cell *matHeaderCellDef>Stage</th>
                  <td mat-cell *matCellDef="let d">
                    <app-status-badge class="stage-badge" [status]="d.stage" type="deal" />
                  </td>
                </ng-container>
                <tr mat-header-row *matHeaderRowDef="['name','amount','stage']"></tr>
                <tr mat-row *matRowDef="let row; columns: ['name','amount','stage']"></tr>
              </table>
            }
          </mat-card-content>
        </mat-card>

        <mat-card class="crm-card">
          <mat-card-header>
            <mat-card-title>Recent Leads</mat-card-title>
            <span class="card-spacer"></span>
            <a mat-button [routerLink]="['/leads']">View All</a>
          </mat-card-header>
          <mat-card-content>
            @if (recentLeads().length === 0) {
              <app-empty-state
                class="empty-text"
                icon="leaderboard"
                title="No recent leads."
                message="New leads appear here as they are captured."
              />
            } @else {
              <table mat-table [dataSource]="recentLeads()" [trackBy]="trackById" class="compact-table">
                <ng-container matColumnDef="title">
                  <th mat-header-cell *matHeaderCellDef>Title</th>
                  <td mat-cell *matCellDef="let l"><a [routerLink]="['/leads', l.id]" class="link">{{ l.title }}</a></td>
                </ng-container>
                <ng-container matColumnDef="status">
                  <th mat-header-cell *matHeaderCellDef>Status</th>
                  <td mat-cell *matCellDef="let l">
                    <app-status-badge class="stage-badge" [status]="l.status" type="lead" />
                  </td>
                </ng-container>
                <ng-container matColumnDef="createdAt">
                  <th mat-header-cell *matHeaderCellDef>Created</th>
                  <td mat-cell *matCellDef="let l">{{ l.createdAt | date:'shortDate' }}</td>
                </ng-container>
                <tr mat-header-row *matHeaderRowDef="['title','status','createdAt']"></tr>
                <tr mat-row *matRowDef="let row; columns: ['title','status','createdAt']"></tr>
              </table>
            }
          </mat-card-content>
        </mat-card>
      </div>
    }
  `,
  styles: [`
    :host { display: block; }

    .loading { display: flex; justify-content: center; padding: var(--crm-space-xxl, 32px); }
    .banner-text { flex: 1; min-width: 0; }

    /* §5.7 card: surface, 1px line, radius lg, shadow-card; title 16px / 700. */
    .crm-card {
      min-width: 0;
      background: var(--crm-color-surface, #fff);
      border: 1px solid var(--crm-color-line, #e5e5e5);
      border-radius: var(--crm-radius-lg, 20px);
      box-shadow: var(--crm-shadow-card, 0 2px 2px rgba(0, 0, 0, 0.1));
      color: var(--crm-color-ink, #181818);
    }
    .crm-card mat-card-header {
      align-items: center;
      padding: var(--crm-space-lg, 16px) var(--crm-space-lg, 16px) 0;
    }
    .crm-card mat-card-title {
      font-size: var(--crm-font-size-xl, 1rem);
      font-weight: var(--crm-font-weight-bold, 700);
      color: var(--crm-color-ink, #181818);
    }
    .crm-card mat-card-content {
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px) var(--crm-space-lg, 16px);
    }

    /* KPI tiles. */
    .kpi-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: var(--crm-space-lg, 16px);
      margin-bottom: var(--crm-space-lg, 16px);
    }
    .kpi-card {
      display: flex;
      flex-direction: row;
      align-items: center;
      gap: var(--crm-space-md, 12px);
      padding: var(--crm-space-lg, 16px);
    }
    .kpi-icon-tile {
      flex-shrink: 0;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 32px;
      height: 32px;
      border-radius: var(--crm-radius-md, 8px);
    }
    .kpi-icon-tile--info { background: var(--crm-color-info-container, #d8e6fe); }
    .kpi-icon-tile--success { background: var(--crm-color-success-container, #cdefc4); }
    .kpi-icon-tile--warning { background: var(--crm-color-warning-container, #fef1cd); }
    .kpi-icon-tile--brand { background: var(--crm-color-brand-container, #eef4ff); }
    .kpi-icon { width: 20px; height: 20px; font-size: 20px; line-height: 20px; }
    .kpi-icon--info { color: var(--crm-color-info, #0b5cab); }
    .kpi-icon--success { color: var(--crm-color-success-ink, #194e31); }
    .kpi-icon--warning { color: var(--crm-color-warning-ink, #8c4b02); }
    .kpi-icon--brand { color: var(--crm-color-brand-strong, #0250d9); }
    .kpi-info { display: flex; flex-direction: column; gap: var(--crm-space-xxs, 2px); min-width: 0; }
    .kpi-label {
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-muted, #5c5c5c);
    }
    .kpi-value {
      font-size: var(--crm-font-size-lg, 1.25rem);
      font-weight: var(--crm-font-weight-bold, 700);
      line-height: 1.25;
      color: var(--crm-color-ink, #181818);
      overflow-wrap: anywhere;
    }
    .kpi-note {
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-warning-ink, #8c4b02);
    }

    /* Pipeline breakdown: bars on the track token, fill in the stage tone ink. */
    .pipeline-card { margin-bottom: var(--crm-space-lg, 16px); }
    .pipeline-bars { display: flex; flex-direction: column; gap: var(--crm-space-md, 12px); }
    .pipeline-row {
      display: grid;
      grid-template-columns: 112px minmax(0, 1fr) auto;
      align-items: center;
      gap: var(--crm-space-md, 12px);
    }
    .stage-name {
      font-size: var(--crm-font-size-sm, 0.8125rem);
      font-weight: var(--crm-font-weight-semibold, 600);
      color: var(--crm-color-ink, #181818);
    }
    .bar-container {
      height: 8px;
      background: var(--crm-color-track, #e5e5e5);
      border-radius: var(--crm-radius-pill, 9999px);
      overflow: hidden;
    }
    .bar {
      height: 100%;
      min-width: 2px;
      border-radius: var(--crm-radius-pill, 9999px);
      transition: width 0.3s ease;
    }
    .stage-stats {
      font-size: var(--crm-font-size-xs, 0.75rem);
      color: var(--crm-color-muted, #5c5c5c);
      text-align: right;
      white-space: nowrap;
    }

    /* Recent activity. */
    .activity-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 400px), 1fr));
      gap: var(--crm-space-lg, 16px);
    }
    .card-spacer { flex: 1; }
    .compact-table { width: 100%; }
    .compact-table td { overflow-wrap: anywhere; }
    .link {
      color: var(--crm-color-brand, #066afe);
      text-decoration: none;
      font-weight: var(--crm-font-weight-semibold, 600);
    }
    .link:hover { color: var(--crm-color-brand-strong, #0250d9); text-decoration: underline; }

    @media (max-width: 600px) {
      .pipeline-row { grid-template-columns: minmax(0, 1fr) auto; row-gap: var(--crm-space-xs, 4px); }
      .bar-container { grid-column: 1 / -1; grid-row: 2; }
    }
  `],
})
export class DashboardComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly leadService = inject(LeadService);

  loading = signal(true);
  loadError = signal<string | null>(null);
  pipeline = signal<PipelineSummaryDto[]>([]);
  recentDeals = signal<DealDto[]>([]);
  recentLeads = signal<LeadDto[]>([]);
  /** Sum of per-status counts from GET /api/v1/leads/stats */
  totalLeadCount = signal(0);

  pipelineStages: DealStage[] = ['PROSPECTING', 'QUALIFICATION', 'NEEDS_ANALYSIS', 'PROPOSAL', 'NEGOTIATION', 'WON', 'LOST'];

  /** Tone of a pipeline stage; same family as the deal stage pill (`StatusBadgeComponent`). */
  stageTone(stage: string): CrmStatusToneName { return DASHBOARD_STAGE_TONES[stage as DealStage] ?? 'muted'; }
  /** Bar fill: the stage tone ink as a `var(--crm-*)` reference (UI-CRM-SLDS §2 MUST 3). */
  stageColor(stage: string): string { return CRM_STATUS_TONES[this.stageTone(stage)].ink; }
  stageLabel(stage: string): string { return STAGE_LABELS[stage] ?? stage; }

  trackById(index: number, item: { id?: string | number }): string | number {
    return item?.id ?? index;
  }

  // ⚡ Bolt: Use computed signals to memoize expensive array operations instead of re-evaluating on every change detection cycle
  totalDeals = computed(() => this.pipeline().reduce((sum, item) => sum + item.count, 0));
  totalValue = computed(() => this.pipeline().reduce((sum, item) => sum + item.totalAmount, 0));

  /** ADR-032: every pipeline amount is in this one currency. */
  baseCurrency = computed(() => this.pipeline().find((p) => p.baseCurrency)?.baseCurrency ?? DEFAULT_BASE_CURRENCY);
  /** Deals left out of the totals because no FX rate was available (ADR-032 D-04). */
  unconvertedCount = computed(() => this.pipeline().reduce((sum, item) => sum + (item.unconvertedCount ?? 0), 0));

  // ⚡ Bolt: Convert O(N) array search into O(1) map lookup for frequent stage lookups
  pipelineMap = computed(() => {
    const map = new Map<string, PipelineSummaryDto>();
    for (const item of this.pipeline()) {
      map.set(item.stage, item);
    }
    return map;
  });

  wonValue = computed(() => this.pipelineMap().get('WON')?.totalAmount ?? 0);

  maxPipelineValue = computed(() => Math.max(...this.pipeline().map((item) => item.totalAmount), 1));

  stageCount(stage: DealStage): number {
    return this.pipelineMap().get(stage)?.count ?? 0;
  }
  stageValue(stage: DealStage): number {
    return this.pipelineMap().get(stage)?.totalAmount ?? 0;
  }

  barWidth(stage: DealStage): number {
    return (this.stageValue(stage) / this.maxPipelineValue()) * 100;
  }

  ngOnInit(): void {
    this.loadDashboard();
  }

  retry(): void {
    this.loadDashboard();
  }

  private loadDashboard(): void {
    this.loading.set(true);
    this.loadError.set(null);

    forkJoin({
      pipeline: this.http.get<PipelineSummaryDto[]>('/api/v1/deals/pipeline'),
      deals: this.http.get<SpringPageResponse<DealDto>>('/api/v1/deals', { params: { page: '0', size: '5', sort: 'createdAt,desc' } }),
      leads: this.http.get<SpringPageResponse<LeadDto>>('/api/v1/leads', { params: { page: '0', size: '5', sort: 'createdAt,desc' } }),
      leadStats: this.leadService.getStatusCounts(),
    }).subscribe({
      next: ({ pipeline, deals, leads, leadStats }) => {
        this.pipeline.set(pipeline);
        this.recentDeals.set(deals.content ?? deals);
        this.recentLeads.set(leads.content ?? leads);
        const sum = Object.values(leadStats).reduce((a, n) => a + (typeof n === 'number' ? n : 0), 0);
        this.totalLeadCount.set(sum);
        this.loading.set(false);
      },
      error: (err: { error?: { message?: string }; message?: string }) => {
        this.loadError.set(
          err?.error?.message || err?.message || 'Failed to load dashboard data.',
        );
        this.loading.set(false);
      },
    });
  }
}

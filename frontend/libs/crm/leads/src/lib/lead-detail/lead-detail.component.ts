import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatDialog } from '@angular/material/dialog';
import { LeadService } from '../lead.service';
import { AdvisoryDecision, JevSuggestion, LeadDto, LeadStatus } from '@frontend/shared-models';
import { DecisionAuditService } from '@frontend/shared-data-access';
import {
  ADVISORY_CONFIDENCE_THRESHOLDS,
  AdvisoryActionsComponent,
  AdvisoryChipComponent,
  AdvisoryPromptComponent,
  AdvisorySuggestionComponent,
  AgentPanelComponent,
  AgentPanelState,
  PageHeaderComponent,
  advisoryNeedsPrompt,
  resolveAdvisoryThreshold,
  StatusBadgeComponent,
} from '@frontend/shared-ui';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { LoseReasonDialogComponent } from './lose-reason-dialog.component';

@Component({
  selector: 'lib-lead-detail',
  standalone: true,
  imports: [
    RouterLink, MatCardModule, MatButtonModule, MatIconModule,
    MatProgressSpinnerModule, MatSnackBarModule, CurrencyPipe, DatePipe,
    AdvisorySuggestionComponent, AdvisoryChipComponent, AdvisoryActionsComponent, AdvisoryPromptComponent,
    AgentPanelComponent,
    StatusBadgeComponent, PageHeaderComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (service.loading()) {
      <div class="loading" role="status" aria-live="polite"><mat-spinner diameter="40" aria-label="Loading lead details"></mat-spinner></div>
    } @else if (service.error(); as err) {
      <div class="error-banner" role="alert">
        <mat-icon>error_outline</mat-icon>
        <span>{{ err }}</span>
        <button mat-button type="button" (click)="clearError()">Dismiss</button>
        <button mat-button type="button" (click)="retry()">Retry</button>
      </div>
    } @else if (service.selectedLead(); as lead) {
      <app-page-header
        class="detail-header"
        variant="record"
        objectLabel="Lead"
        icon="person_search"
        iconTone="teal"
        [title]="lead.title"
      >
        <!-- H-CRM-020: same words and look as the list badge (was the raw enum). -->
        <app-status-badge status [status]="lead.status" type="lead" />
        <div actions class="header-actions action-bar">
          <button mat-icon-button type="button" (click)="goBack()" aria-label="Go back to leads"><mat-icon>arrow_back</mat-icon></button>
          @if (lead.status === 'NEW') {
            <button type="button" mat-flat-button color="primary" (click)="onMarkContacted()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'contact' ? 'Mark Contacted' : null">
              @if (pendingAction() === 'contact') {
                <mat-spinner diameter="20" aria-label="Marking lead contacted"></mat-spinner>
              } @else {
                <mat-icon>phone</mat-icon>
              }
              Mark Contacted
            </button>
            <button type="button" mat-stroked-button color="warn" (click)="onMarkLost()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'lose' ? 'Mark Lost' : null">
              @if (pendingAction() === 'lose') {
                <mat-spinner diameter="20" aria-label="Marking lead lost"></mat-spinner>
              } @else {
                <mat-icon>close</mat-icon>
              }
              Mark Lost
            </button>
          }
          @if (lead.status === 'CONTACTED') {
            <button type="button" mat-flat-button color="primary" (click)="onQualify()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'qualify' ? 'Qualify' : null">
              @if (pendingAction() === 'qualify') {
                <mat-spinner diameter="20" aria-label="Qualifying lead"></mat-spinner>
              } @else {
                <mat-icon>check_circle</mat-icon>
              }
              Qualify
            </button>
            <button type="button" mat-stroked-button color="warn" (click)="onMarkLost()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'lose' ? 'Mark Lost' : null">
              @if (pendingAction() === 'lose') {
                <mat-spinner diameter="20" aria-label="Marking lead lost"></mat-spinner>
              } @else {
                <mat-icon>close</mat-icon>
              }
              Mark Lost
            </button>
          }
          @if (lead.status === 'QUALIFIED') {
            <button type="button" mat-flat-button color="primary" (click)="onConvertToDeal()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'convert' ? 'Convert to Deal' : null">
              @if (pendingAction() === 'convert') {
                <mat-spinner diameter="20" aria-label="Converting lead to deal"></mat-spinner>
              } @else {
                <mat-icon>arrow_forward</mat-icon>
              }
              Convert to Deal
            </button>
            <button type="button" mat-stroked-button color="warn" (click)="onMarkLost()" [disabled]="actionLoading()"
              [attr.aria-label]="pendingAction() === 'lose' ? 'Mark Lost' : null">
              @if (pendingAction() === 'lose') {
                <mat-spinner diameter="20" aria-label="Marking lead lost"></mat-spinner>
              } @else {
                <mat-icon>close</mat-icon>
              }
              Mark Lost
            </button>
          }
          @if (canStartQuoteWizard(lead)) {
            <button
              mat-stroked-button
              type="button"
              (click)="onStartQuoteWizard(lead)"
              data-testid="start-quote-wizard"
              title="Start guided quote wizard for this lead"
            >
              <mat-icon>auto_fix_high</mat-icon> Start Quote Wizard
            </button>
          }
          @if (canEdit(lead.status)) {
            <button mat-stroked-button type="button" (click)="onEdit()">
              <mat-icon>edit</mat-icon> Edit
            </button>
          }
          @if (canDelete(lead.status)) {
            <button mat-stroked-button color="warn" type="button" (click)="onDelete()">
              <mat-icon>delete</mat-icon> Delete
            </button>
          }
        </div>
        <div highlights class="record-highlights">
          <div class="highlight" data-testid="lead-score">
            <span class="highlight-label">Score</span>
            <span class="highlight-value highlight-value--advisory">
              {{ lead.score ?? '—' }}
              <app-advisory-chip
                [suggestion]="lead.scoreSuggestion"
                [labels]="scoreLevelLabels"
                area="lead-score"
                [decision]="scoreDecision()?.outcome"
                (open)="agentPanel()?.reveal()" />
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Priority</span>
            <span class="highlight-value">{{ humanize(lead.priority) }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Estimated Value</span>
            <span class="highlight-value">{{ lead.estimatedValue ? (lead.estimatedValue | currency:(lead.currency || 'USD')) : '—' }}</span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Contact</span>
            <span class="highlight-value">
              @if (lead.contactId && lead.contactName) {
                <a [routerLink]="['/contacts', lead.contactId]">{{ lead.contactName }}</a>
              } @else {
                —
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Account</span>
            <span class="highlight-value">
              @if (lead.organizationId && lead.organizationName) {
                <a [routerLink]="['/organizations', lead.organizationId]">{{ lead.organizationName }}</a>
              } @else {
                —
              }
            </span>
          </div>
          <div class="highlight">
            <span class="highlight-label">Source</span>
            <span class="highlight-value">{{ lead.source || '—' }}</span>
          </div>
        </div>
      </app-page-header>

      @if (pendingPrompt(); as action) {
        <app-advisory-prompt
          [suggestion]="lead.scoreSuggestion"
          [labels]="scoreLevelLabels"
          heading="The lead score advisory disagrees"
          [message]="action === 'qualify' ? 'You are qualifying a lead that Jev rates unlikely to qualify.' : 'You are converting a lead that Jev rates unlikely to qualify.'"
          [proceedLabel]="action === 'qualify' ? 'Qualify anyway' : 'Convert anyway'"
          (proceed)="onPromptProceed()"
          (revise)="onPromptRevise()" />
      }

      <div class="status-banners">
        @if (lead.status === 'CONVERTED') {
          <div class="info-banner converted">
            <mat-icon>check_circle</mat-icon>
            <span>This lead has been converted to a deal</span>
            @if (lead.convertedDealId) {
              <a [routerLink]="['/deals', lead.convertedDealId]" class="deal-link">
                <mat-icon>open_in_new</mat-icon> View Deal
              </a>
            }
          </div>
        }
        @if (lead.status === 'LOST') {
          <div class="info-banner lost">
            <mat-icon>cancel</mat-icon>
            <span>This lead was marked as lost</span>
          </div>
        }
      </div>

      <app-agent-panel
        title="Lead scoring"
        [state]="agentPanelState(lead.scoreSuggestion)"
        emptyMessage="No score suggestion yet. When Jev is flag-off or still computing, this panel stays empty and labelled — never a silent failure."
        [evidence]="scoreEvidence(lead.scoreSuggestion)"
      >
        <app-advisory-suggestion
          [suggestion]="lead.scoreSuggestion"
          heading="Likelihood to qualify (0–100)"
          [labels]="scoreLevelLabels" />
        @if (lead.scoreSuggestion) {
          <app-advisory-actions
            subject="the lead score advisory"
            [recorded]="scoreDecision()?.outcome"
            [recordedReason]="scoreDecision()?.reason"
            (decided)="onAdvisoryDecided(lead, $event)" />
        }
      </app-agent-panel>

      <div class="detail-grid">
        <mat-card>
          <mat-card-header><mat-card-title>Lead Information</mat-card-title></mat-card-header>
          <mat-card-content>
            <div class="info-grid">
              <div class="info-item">
                <span class="label">Source</span>
                <span class="value">{{ lead.source || '—' }}</span>
              </div>
              <div class="info-item">
                <span class="label">Estimated Value</span>
                <span class="value">{{ lead.estimatedValue ? (lead.estimatedValue | currency) : '—' }}</span>
              </div>
              <div class="info-item">
                <span class="label">Created</span>
                <span class="value">{{ lead.createdAt | date: 'medium' }}</span>
              </div>
              <div class="info-item">
                <span class="label">Updated</span>
                <span class="value">{{ lead.updatedAt | date: 'medium' }}</span>
              </div>
            </div>
          </mat-card-content>
        </mat-card>

        @if (lead.contactId && lead.contactName) {
          <mat-card>
            <mat-card-header><mat-card-title>Contact</mat-card-title></mat-card-header>
            <mat-card-content>
              <div class="contact-link">
                <mat-icon>person</mat-icon>
                <a [routerLink]="['/contacts', lead.contactId]" class="link">
                  {{ lead.contactName }}
                </a>
              </div>
            </mat-card-content>
          </mat-card>
        }

        @if (lead.organizationId && lead.organizationName) {
          <mat-card>
            <mat-card-header><mat-card-title>Organization</mat-card-title></mat-card-header>
            <mat-card-content>
              <div class="org-link">
                <mat-icon>business</mat-icon>
                <a [routerLink]="['/organizations', lead.organizationId]" class="link">
                  {{ lead.organizationName }}
                </a>
              </div>
            </mat-card-content>
          </mat-card>
        }

        @if (lead.description) {
          <mat-card class="full-width">
            <mat-card-header><mat-card-title>Description</mat-card-title></mat-card-header>
            <mat-card-content><p>{{ lead.description }}</p></mat-card-content>
          </mat-card>
        }

        @if (lead.lostReason) {
          <mat-card class="full-width lost-reason-card">
            <mat-card-header><mat-card-title>Lost Reason</mat-card-title></mat-card-header>
            <mat-card-content><p>{{ lead.lostReason }}</p></mat-card-content>
          </mat-card>
        }
      </div>
    }
  `,
  styles: [`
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
    .record-highlights { display: contents; }
    app-agent-panel { display: block; margin-bottom: var(--crm-space-lg, 16px); }
    .highlight-value--advisory { display: inline-flex; align-items: center; gap: var(--crm-space-sm, 8px); flex-wrap: wrap; }
    .status-banners:empty { display: none; }
    .status-banners { margin-bottom: var(--crm-space-lg, 16px); }
    .detail-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 350px), 1fr));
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
    .contact-link, .org-link { display: flex; align-items: center; gap: var(--crm-space-sm, 8px); padding: var(--crm-space-sm, 8px) 0; }
    .contact-link mat-icon, .org-link mat-icon { color: var(--crm-color-weak, #747474); }
    .link { color: var(--crm-color-brand, #066afe); text-decoration: none; }
    .link:hover { text-decoration: underline; }
    .info-banner {
      display: flex;
      align-items: center;
      gap: var(--crm-space-md, 12px);
      padding: var(--crm-space-md, 12px) var(--crm-space-lg, 16px);
      border-radius: var(--crm-radius-md, 8px);
      font-weight: 600;
    }
    .info-banner.converted {
      background-color: var(--crm-color-success-container, #cdefc4);
      color: var(--crm-color-ink, #181818);
    }
    .info-banner.converted mat-icon { color: var(--crm-color-success, #2e844a); }
    .info-banner.lost {
      background-color: var(--crm-color-danger-container, #feded8);
      color: var(--crm-color-danger, #ba0517);
    }
    .deal-link { display: flex; align-items: center; gap: var(--crm-space-xs, 4px); margin-left: auto; color: var(--crm-color-brand, #066afe); text-decoration: none; }
    .deal-link:hover { text-decoration: underline; }
    .lost-reason-card { border-left: 4px solid var(--crm-color-danger, #ba0517); }
    @media (max-width: 600px) {
      .info-grid { grid-template-columns: minmax(0, 1fr); }
    }
  `],
})
export class LeadDetailComponent {
  /** Rubric lead-score-v1: probability keys are rubric levels, lowest first. */
  readonly scoreLevelLabels: Record<string, string> = {
    '0': 'Very unlikely', '1': 'Unlikely', '2': 'Uncertain', '3': 'Likely', '4': 'Very likely',
  };

  readonly service = inject(LeadService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(MatSnackBar);
  private readonly decisionAudit = inject(DecisionAuditService);
  protected readonly agentPanel = viewChild(AgentPanelComponent);

  private readonly scoreThreshold = resolveAdvisoryThreshold(inject(ADVISORY_CONFIDENCE_THRESHOLDS), 'lead-score');
  /** The gated action waiting behind the decision prompt, if any. */
  protected readonly pendingPrompt = signal<'qualify' | 'convert' | null>(null);

  /** The person's latest decision on the current score advisory (client telemetry). */
  readonly scoreDecision = computed(() => {
    const lead = this.service.selectedLead();
    return lead ? this.decisionAudit.latestFor('LEAD', lead.id, lead.scoreSuggestion) : null;
  });

  id = input.required<string>();
  protected readonly pendingAction = signal<'contact' | 'qualify' | 'convert' | 'lose' | null>(null);
  readonly actionLoading = computed(() => this.pendingAction() !== null);

  constructor() {
    effect(() => {
      const recordId = Number(this.id());
      untracked(() => {
        this.pendingPrompt.set(null);
        this.service.getById(recordId);
      });
    });
  }

  agentPanelState(suggestion: JevSuggestion | null | undefined): AgentPanelState {
    return suggestion ? 'ready' : 'empty';
  }

  scoreEvidence(suggestion: JevSuggestion | null | undefined): string[] {
    if (!suggestion) {
      return [];
    }
    return [
      `Model ${suggestion.model}`,
      `Rubric ${suggestion.rubricVersion}`,
      'Advisory only — does not change lead status or score authority',
    ];
  }

  /** Records the person's decision in client telemetry only; the lead and its score are not changed. */
  onAdvisoryDecided(lead: LeadDto, decision: AdvisoryDecision): void {
    if (!lead.scoreSuggestion) {
      return;
    }
    this.decisionAudit.record({
      recordType: 'LEAD',
      recordId: lead.id,
      area: 'lead-score',
      suggestion: lead.scoreSuggestion,
      decision,
    });
    this.snackBar.open('Decision recorded (no change to the lead)', undefined, { duration: 2500 });
  }

  clearError(): void {
    this.service.error.set(null);
  }

  retry(): void {
    this.service.getById(Number(this.id()));
  }

  goBack(): void {
    this.router.navigate(['/leads']);
  }

  onEdit(): void {
    this.router.navigate(['/leads', this.id(), 'edit']);
  }

  onDelete(): void {
    const lead = this.service.selectedLead();
    if (lead && confirm(`Delete lead "${lead.title}"?`)) {
      this.service.delete(lead.id).subscribe(() => this.router.navigate(['/leads']));
    }
  }

  onMarkContacted(): void {
    const lead = this.service.selectedLead();
    if (!lead || this.actionLoading()) return;

    this.pendingAction.set('contact');
    this.service.markContacted(lead.id).subscribe({
      next: (updated) => {
        this.service.selectedLead.set(updated);
        this.pendingAction.set(null);
      },
      error: () => this.pendingAction.set(null),
    });
  }

  /**
   * Whether qualifying or converting should first show the decision prompt: a confident, undecided score advisory
   * rates the lead unlikely or very unlikely to qualify (rubric levels 0 and 1).
   */
  private scoreAdvisoryDisagrees(lead: LeadDto): boolean {
    return advisoryNeedsPrompt({
      suggestion: lead.scoreSuggestion,
      decision: this.scoreDecision()?.outcome,
      threshold: this.scoreThreshold,
      disagrees: lead.scoreSuggestion?.value === '0' || lead.scoreSuggestion?.value === '1',
    });
  }

  onPromptProceed(): void {
    const action = this.pendingPrompt();
    this.pendingPrompt.set(null);
    if (action === 'qualify') this.onQualify(true);
    if (action === 'convert') this.onConvertToDeal(true);
  }

  onPromptRevise(): void {
    this.pendingPrompt.set(null);
    this.agentPanel()?.reveal();
  }

  onQualify(skipPrompt = false): void {
    const lead = this.service.selectedLead();
    if (!lead || this.actionLoading()) return;
    if (!skipPrompt && this.scoreAdvisoryDisagrees(lead)) {
      this.pendingPrompt.set('qualify');
      return;
    }

    this.pendingAction.set('qualify');
    this.service.qualify(lead.id).subscribe({
      next: (updated) => {
        this.service.selectedLead.set(updated);
        this.pendingAction.set(null);
      },
      error: () => this.pendingAction.set(null),
    });
  }

  onConvertToDeal(skipPrompt = false): void {
    const lead = this.service.selectedLead();
    if (!lead || this.actionLoading()) return;
    if (!skipPrompt && this.scoreAdvisoryDisagrees(lead)) {
      this.pendingPrompt.set('convert');
      return;
    }

    if (!confirm(`Convert "${lead.title}" to a deal?`)) return;

    this.pendingAction.set('convert');
    this.service.convertToDeal(lead.id).subscribe({
      next: (convertedLead) => {
        this.pendingAction.set(null);
        this.service.selectedLead.set(convertedLead);
        const dealId = convertedLead.convertedDealId;
        if (dealId != null) {
          this.router.navigate(['/deals', dealId]);
        }
      },
      error: () => this.pendingAction.set(null),
    });
  }

  onMarkLost(): void {
    const lead = this.service.selectedLead();
    if (!lead || this.actionLoading()) return;

    const dialogRef = this.dialog.open(LoseReasonDialogComponent, {
      width: '500px',
    });

    dialogRef.afterClosed().subscribe((reason: string) => {
      if (!reason || this.actionLoading()) return;

      this.pendingAction.set('lose');
      this.service.markLost(lead.id, reason).subscribe({
        next: (updated) => {
          this.service.selectedLead.set(updated);
          this.pendingAction.set(null);
        },
        error: () => this.pendingAction.set(null),
      });
    });
  }

  /** Enum value in words (e.g. HIGH -> High); em dash when absent. */
  humanize(value: string | null | undefined): string {
    if (!value) return '—';
    const words = value.toLowerCase().replace(/_/g, ' ');
    return words.charAt(0).toUpperCase() + words.slice(1);
  }

  canStartQuoteWizard(lead: LeadDto): boolean {
    return Number.isInteger(lead.id) && lead.id > 0 && lead.status !== 'LOST';
  }

  onStartQuoteWizard(lead: LeadDto): void {
    if (!this.canStartQuoteWizard(lead)) return;
    const customerName = lead.organizationName?.trim() || lead.title?.trim();
    const queryParams: Record<string, string> = {
      source: 'lead',
      leadId: String(lead.id),
    };
    if (lead.organizationId && Number.isInteger(lead.organizationId) && lead.organizationId > 0) {
      queryParams['organizationId'] = String(lead.organizationId);
    }
    if (customerName) {
      queryParams['customerName'] = customerName;
    }
    void this.router.navigate(['/quotes', 'wizard'], { queryParams });
  }

  canEdit(status: LeadStatus): boolean {
    return status !== 'CONVERTED' && status !== 'LOST';
  }

  canDelete(status: LeadStatus): boolean {
    return status !== 'CONVERTED';
  }
}

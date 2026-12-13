import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { PageHeaderComponent, WizardProgressComponent, type WizardProgress } from '@frontend/shared-ui';
import {
  CRM_LIFECYCLE_STAGES,
  CRM_STAGE_LABELS,
  CrmLifecycleStage,
  CrmWizardRefusalCode,
} from './crm-lifecycle-wizard.model';
import { CrmLifecycleWizardStore } from './crm-lifecycle-wizard.store';

const BLOCKING_REFUSAL_CODES = new Set<CrmWizardRefusalCode>([
  'IDENTITY_SUPPRESSED',
  'INVALID_CONTEXT',
]);

/**
 * Standalone SLDS2 Angular Material CRM Lifecycle Wizard (`DRG-684` / `[UI-CRM-01]`).
 * Guides Suspect -> Prospect -> Lead -> Contact & Account -> Opportunity using Angular signals (zero NgRx).
 */
@Component({
  selector: 'app-crm-lifecycle-wizard',
  standalone: true,
  imports: [
    FormsModule,
    RouterLink,
    MatButtonModule,
    MatCardModule,
    MatCheckboxModule,
    MatChipsModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    PageHeaderComponent,
    WizardProgressComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="crm-wizard-page">
      <app-page-header
        title="CRM Lifecycle Wizard"
        subtitle="Guide records from Suspect to Opportunity with live readiness checks"
        icon="auto_awesome"
      >
        <div actions>
          <button
            mat-stroked-button
            type="button"
            data-testid="crm-wizard-reset"
            (click)="onReset()"
          >
            <mat-icon>restart_alt</mat-icon>
            Reset
          </button>
        </div>
      </app-page-header>

      <app-wizard-progress [progress]="progress()" />

      <nav
        class="crm-path"
        aria-label="CRM lifecycle stages"
        data-testid="crm-wizard-path"
      >
        @for (step of stages; track step) {
          <div
            class="crm-path__step"
            [class.crm-path__step--active]="state().stage === step"
            [class.crm-path__step--completed]="isCompleted(step)"
            [attr.aria-current]="state().stage === step ? 'step' : null"
            [attr.data-testid]="'crm-wizard-stage-' + step"
          >
            <mat-icon class="crm-path__icon">
              {{ isCompleted(step) ? 'check_circle' : state().stage === step ? 'radio_button_checked' : 'radio_button_unchecked' }}
            </mat-icon>
            <span class="crm-path__label">{{ stageLabels[step] }}</span>
          </div>
        }
      </nav>

      @if (showRefusalBanner()) {
        <section
          class="crm-refusal-banner"
          [class.crm-refusal-banner--info]="!hasBlockingRefusal()"
          [attr.role]="hasBlockingRefusal() ? 'alert' : 'status'"
          data-testid="crm-wizard-refusal"
        >
          <mat-icon class="crm-refusal-banner__icon">
            {{ hasBlockingRefusal() ? 'warning' : 'info_outline' }}
          </mat-icon>
          <div class="crm-refusal-banner__content">
            <strong>
              @if (hasBlockingRefusal()) {
                Cannot advance from {{ state().stageLabel }}
              } @else {
                Next step to advance to {{ state().nextStageLabel }}
              }
            </strong>
            <ul class="crm-refusal-banner__list">
              @for (refusal of state().refusals; track refusal.code) {
                <li [attr.data-refusal-code]="refusal.code">
                  {{ refusal.message }}
                </li>
              }
            </ul>
          </div>
        </section>
      }

      <mat-card class="crm-wizard-card">
        <mat-card-header>
          <mat-card-title>
            Current Stage: {{ state().stageLabel }}
          </mat-card-title>
          <mat-card-subtitle>
            <div class="crm-wizard-subtitle-row">
              <mat-chip
                disableRipple
                data-testid="crm-wizard-stage-chip"
                [attr.data-stage]="state().stage"
              >
                {{ state().stageLabel }}
              </mat-chip>
              @if (!hasContext()) {
                <span class="crm-wizard-start-hint" data-testid="crm-wizard-start-hint">
                  Enter an organization name (or Account ID) and a valid contact email to begin.
                </span>
              }
            </div>
          </mat-card-subtitle>
        </mat-card-header>

        <mat-card-content class="crm-wizard-form">
          <div class="crm-wizard-grid">
            <mat-form-field appearance="outline">
              <mat-label>Organization Name</mat-label>
              <input
                matInput
                name="organizationName"
                data-testid="crm-wizard-org-name"
                [ngModel]="context().organizationName ?? ''"
                (ngModelChange)="patch({ organizationName: $event || undefined })"
                placeholder="Acme Corp"
              />
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Account ID</mat-label>
              <input
                matInput
                name="organizationId"
                data-testid="crm-wizard-org-id"
                [ngModel]="context().organizationId ?? ''"
                (ngModelChange)="patch({ organizationId: $event || undefined })"
                placeholder="org-101"
              />
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Contact Email</mat-label>
              <input
                matInput
                type="email"
                name="contactEmail"
                data-testid="crm-wizard-contact-email"
                [ngModel]="context().contactEmail ?? ''"
                (ngModelChange)="patch({ contactEmail: $event || undefined })"
                placeholder="buyer@acme.com"
              />
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Contact ID</mat-label>
              <input
                matInput
                name="contactId"
                data-testid="crm-wizard-contact-id"
                [ngModel]="context().contactId ?? ''"
                (ngModelChange)="patch({ contactId: $event || undefined })"
                placeholder="cnt-202"
              />
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Lead Status</mat-label>
              <mat-select
                name="leadStatus"
                data-testid="crm-wizard-lead-status"
                [ngModel]="context().leadStatus ?? ''"
                (ngModelChange)="patch({ leadStatus: $event || undefined })"
              >
                <mat-option value="">None</mat-option>
                <mat-option value="NEW">New</mat-option>
                <mat-option value="WORKING">Working</mat-option>
                <mat-option value="QUALIFIED">Qualified</mat-option>
                <mat-option value="CONVERTED">Converted</mat-option>
              </mat-select>
            </mat-form-field>

            <mat-form-field appearance="outline">
              <mat-label>Opportunity Stage</mat-label>
              <mat-select
                name="dealStage"
                data-testid="crm-wizard-opportunity-stage"
                [ngModel]="context().dealStage ?? ''"
                (ngModelChange)="patch({ dealStage: $event || undefined })"
              >
                <mat-option value="">Not Created</mat-option>
                <mat-option value="QUALIFICATION">Qualification</mat-option>
                <mat-option value="PROPOSAL">Proposal</mat-option>
                <mat-option value="NEGOTIATION">Negotiation</mat-option>
              </mat-select>
            </mat-form-field>
          </div>

          <div class="crm-wizard-flags">
            <mat-checkbox
              data-testid="crm-wizard-consent"
              [ngModel]="context().consentVerified ?? false"
              (ngModelChange)="patch({ consentVerified: $event })"
            >
              Contact consent verified
            </mat-checkbox>

            <mat-checkbox
              data-testid="crm-wizard-suppressed"
              [ngModel]="context().suppressed ?? false"
              (ngModelChange)="patch({ suppressed: $event })"
            >
              Identity on suppression list
            </mat-checkbox>
          </div>
        </mat-card-content>

        <mat-card-actions class="crm-wizard-actions">
          @if (state().nextStageLabel) {
            <button
              mat-flat-button
              color="primary"
              type="button"
              data-testid="crm-wizard-advance"
              [disabled]="!state().canAdvance"
              (click)="onAdvance()"
            >
              Advance to {{ state().nextStageLabel }}
            </button>
          }

          <div class="crm-wizard-links" data-testid="crm-wizard-deep-links">
            @for (link of state().deepLinks; track link.route) {
              <a
                mat-stroked-button
                [routerLink]="[link.route]"
                [attr.data-testid]="'crm-wizard-link-' + link.route.replace('/', '')"
              >
                <mat-icon>{{ link.icon }}</mat-icon>
                {{ link.label }}
              </a>
            }
          </div>
        </mat-card-actions>
      </mat-card>
    </div>
  `,
  styles: `
    .crm-wizard-page {
      display: flex;
      flex-direction: column;
      gap: 1rem;
      padding: 1rem 1.5rem 2rem;
      container-type: inline-size;
    }

    .crm-path {
      display: grid;
      grid-template-columns: repeat(5, minmax(0, 1fr));
      gap: 0.5rem;
    }

    @container (max-width: 52rem) {
      .crm-path { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    }

    @container (max-width: 34rem) {
      .crm-path { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .crm-path__step { overflow-wrap: anywhere; }
    }

    @media (max-width: 600px) {
      .crm-wizard-page { padding: 0.75rem; }
    }

    .crm-path__step {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      padding: 0.625rem 0.75rem;
      border-radius: var(--crm-radius-md, 0.5rem);
      border: 1px solid var(--crm-border-subtle, #d8dde6);
      background: var(--crm-surface, #ffffff);
      color: var(--crm-text-muted, #5c6a7a);
      font-weight: 500;
    }

    .crm-path__step--active {
      border-color: var(--crm-brand, #0176d3);
      background: var(--crm-brand-subtle, #eef4ff);
      color: var(--crm-brand-strong, #014486);
      font-weight: 600;
    }

    .crm-path__step--completed {
      border-color: var(--crm-success, #2e844a);
      background: var(--crm-success-subtle, #edf7f0);
      color: var(--crm-success-strong, #194e31);
    }

    .crm-path__icon {
      flex-shrink: 0;
      font-size: 1.125rem;
      width: 1.125rem;
      height: 1.125rem;
    }

    .crm-refusal-banner {
      display: flex;
      align-items: flex-start;
      gap: 0.75rem;
      padding: 0.875rem 1rem;
      border-radius: var(--crm-radius-md, 0.5rem);
      border: 1px solid var(--crm-warning-border, #dd7a01);
      background: var(--crm-warning-subtle, #fef6e7);
      color: var(--crm-text, #181818);
    }

    .crm-refusal-banner--info {
      border-color: var(--crm-brand, #0176d3);
      background: var(--crm-brand-subtle, #eef4ff);
      color: var(--crm-text, #181818);
    }

    .crm-refusal-banner__icon {
      flex-shrink: 0;
    }

    .crm-refusal-banner__list {
      margin: 0.375rem 0 0;
      padding-left: 1.25rem;
    }

    .crm-wizard-subtitle-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.75rem;
      margin-top: 0.25rem;
    }

    .crm-wizard-start-hint {
      color: var(--crm-text-muted, #5c6a7a);
      font-size: 0.875rem;
    }

    .crm-wizard-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 0.75rem 1rem;
      margin-top: 0.75rem;
    }

    .crm-wizard-flags {
      display: flex;
      flex-wrap: wrap;
      gap: 1.5rem;
      margin-top: 0.5rem;
    }

    .crm-wizard-actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      padding: 0.75rem 1rem 1rem;
    }

    .crm-wizard-links {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }
  `,
})
export class CrmLifecycleWizardComponent implements OnInit {
  private readonly store = inject(CrmLifecycleWizardStore);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);

  readonly stages = CRM_LIFECYCLE_STAGES;
  readonly stageLabels = CRM_STAGE_LABELS;
  readonly context = this.store.context;
  readonly state = this.store.state;

  readonly hasContext = computed(() =>
    Object.values(this.context()).some(
      (value) =>
        value !== undefined &&
        value !== null &&
        value !== '' &&
        value !== false,
    ),
  );

  readonly hasBlockingRefusal = computed(() =>
    this.state().refusals.some((refusal) =>
      BLOCKING_REFUSAL_CODES.has(refusal.code),
    ),
  );

  readonly showRefusalBanner = computed(
    () =>
      this.state().refusals.length > 0 &&
      (this.hasContext() || this.hasBlockingRefusal()),
  );

  readonly progress = computed<WizardProgress>(() => {
    const { completedStages, stageLabel } = this.state();
    // Reaching Opportunity finishes the CRM workflow.
    return {
      step: completedStages.length + 1,
      total: this.stages.length,
      label: stageLabel,
      percent: Math.round(100 * completedStages.length / (this.stages.length - 1)),
      notice: this.hasBlockingRefusal() ? 'Blocked' : this.showRefusalBanner() ? 'Action needed' : undefined,
    };
  });

  ngOnInit(): void {
    this.route.queryParamMap
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((paramMap) => {
        if (paramMap.keys.length === 0) {
          return;
        }
        const params: Record<string, string | null> = {};
        for (const key of paramMap.keys) {
          params[key] = paramMap.get(key);
        }
        this.store.loadFromQueryParams(params);
      });
  }

  isCompleted(stage: CrmLifecycleStage): boolean {
    return this.state().completedStages.includes(stage);
  }

  patch(patch: Parameters<CrmLifecycleWizardStore['patchContext']>[0]): void {
    this.store.patchContext(patch);
  }

  onAdvance(): void {
    const derived = this.state();
    if (!derived.canAdvance || !derived.nextStage) {
      return;
    }
    switch (derived.nextStage) {
      case 'LEAD':
        this.store.patchContext({ leadStatus: 'NEW' });
        break;
      case 'QUALIFIED_CONTACT':
        this.store.patchContext({ leadStatus: 'QUALIFIED' });
        break;
      case 'OPPORTUNITY':
        this.store.patchContext({ dealStage: 'QUALIFICATION' });
        break;
      default:
        break;
    }
  }

  onReset(): void {
    this.store.reset();
  }
}

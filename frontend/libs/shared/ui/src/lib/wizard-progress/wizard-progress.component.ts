import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatProgressBarModule } from '@angular/material/progress-bar';

export type WizardProgress =
  | {
      step: number;
      total: number;
      label: string;
      percent: number;
      notice?: string;
    }
  | { closed: string };

@Component({
  selector: 'app-wizard-progress',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatProgressBarModule],
  host: { '[attr.data-state]': 'summary().state' },
  template: `
    @let info = summary();
    <div class="summary" role="status" aria-atomic="true">
      <strong>{{ info.title }}</strong>
      <span>{{ info.detail }}</span>
    </div>
    @if (info.percent !== null) {
      <mat-progress-bar
        mode="determinate"
        aria-label="Workflow progress"
        [value]="info.percent"
        [attr.aria-valuetext]="info.title + ', ' + info.detail"
      />
    } @else {
      <div class="stopped" aria-hidden="true"></div>
    }
  `,
  styles: `
    :host {
      display: block;
      --indicator: var(--crm-color-brand);
      color: var(--crm-color-brand-strong);
    }
    :host([data-state='complete']) {
      --indicator: var(--crm-color-success);
      color: var(--crm-color-success-ink);
    }
    :host([data-state='blocked']) {
      --indicator: var(--crm-color-warning);
      color: var(--crm-color-warning-ink);
    }
    :host([data-state='closed']) {
      --indicator: var(--crm-color-danger);
      color: var(--crm-color-danger);
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      justify-content: space-between;
      gap: 0.25rem 1rem;
      margin-bottom: 0.5rem;
      font-size: var(--crm-font-size-md);
      font-weight: 500;
      font-variant-numeric: tabular-nums;
    }
    strong { font-weight: 600; }
    mat-progress-bar, .stopped { border-radius: 1rem; }
    mat-progress-bar {
      --mat-progress-bar-track-color: var(--crm-color-track);
      --mat-progress-bar-active-indicator-color: var(--indicator);
      --mat-progress-bar-track-height: 0.5rem;
      --mat-progress-bar-active-indicator-height: 0.5rem;
    }
    .stopped { height: 0.5rem; background: color-mix(in srgb, var(--indicator) 30%, transparent); }
  `,
})
export class WizardProgressComponent {
  readonly progress = input.required<WizardProgress>();

  protected readonly summary = computed(() => {
    const progress = this.progress();
    if ('closed' in progress) {
      return { state: 'closed', title: progress.closed, detail: 'Incomplete', percent: null };
    }

    const { step, total, label, percent, notice } = progress;
    const title = `Step ${step} of ${total} — ${label}`;
    // A blocker on the last step takes precedence over a completion claim.
    if (notice && percent === 100) {
      return { state: 'blocked', title, detail: notice, percent: null };
    }
    const completion = `${percent}% complete`;
    return {
      state: notice ? 'blocked' : percent === 100 ? 'complete' : 'active',
      title,
      detail: notice ? `${notice} · ${completion}` : completion,
      percent,
    };
  });
}

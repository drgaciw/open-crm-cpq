import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { AdvisoryOutcome, JevSuggestion } from '@frontend/shared-models';

import { ADVISORY_CONFIDENCE_THRESHOLDS, resolveAdvisoryThreshold } from './advisory-thresholds';

const OUTCOME_LABELS: Record<AdvisoryOutcome, string> = {
  ACCEPTED: 'Accepted',
  DISMISSED: 'Dismissed',
  OVERRIDDEN: 'Overridden',
};

/**
 * Inline advisory chip (SLDS 2 Phase 2, decisioning UX). Sits next to the field or action a Jev advisory is about and
 * shows the recommendation and its confidence; clicking it opens the advisory in the docked agent panel.
 *
 * Renders nothing when there is no suggestion, unless `notActive` is set, in which case it shows a muted
 * "AI advice off" chip. It never applies the suggestion (ADR-015).
 *
 * @example
 * <app-advisory-chip [suggestion]="lead.scoreSuggestion" [labels]="levels" (open)="showPanel()" />
 */
@Component({
  selector: 'app-advisory-chip',
  standalone: true,
  imports: [MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (suggestion(); as current) {
      <button
        type="button"
        class="advisory-chip"
        [class.advisory-chip--muted]="lowConfidence()"
        [attr.aria-label]="ariaLabel()"
        [title]="'Advisory, not a decision · ' + current.model"
        data-testid="advisory-chip"
        (click)="open.emit()"
      >
        <mat-icon class="advisory-chip__icon" aria-hidden="true">auto_awesome</mat-icon>
        <span class="advisory-chip__text">{{ lowConfidence() ? 'Low confidence' : 'Suggests' }}: {{ displayValue() }}</span>
        <span class="advisory-chip__confidence">{{ confidencePercent() }}%</span>
        @if (decision(); as outcome) {
          <span class="advisory-chip__decision">· {{ outcomeLabel(outcome) }}</span>
        }
      </button>
    } @else if (notActive()) {
      <span
        class="advisory-chip advisory-chip--off"
        role="note"
        aria-label="AI advice is not turned on for this area"
        data-testid="advisory-chip-off"
      >
        <mat-icon class="advisory-chip__icon" aria-hidden="true">auto_awesome</mat-icon>
        <span class="advisory-chip__text">AI advice off</span>
      </span>
    }
  `,
  styles: [`
    :host { display: inline-flex; vertical-align: middle; }
    .advisory-chip {
      display: inline-flex;
      align-items: center;
      gap: var(--crm-space-xs, 4px);
      height: 24px;
      padding: 0 var(--crm-space-sm, 8px);
      border: 1px solid color-mix(in srgb, var(--crm-color-brand, #066afe) 40%, transparent);
      border-radius: var(--crm-radius-pill, 999px);
      background: color-mix(in srgb, var(--crm-color-brand, #066afe) 8%, var(--crm-color-surface, #fff));
      color: var(--crm-color-brand-strong, #014486);
      font: inherit;
      font-size: var(--crm-font-size-xs, 0.75rem);
      font-weight: 600;
      line-height: 1;
      white-space: nowrap;
      cursor: pointer;
    }
    button.advisory-chip:hover {
      background: color-mix(in srgb, var(--crm-color-brand, #066afe) 14%, var(--crm-color-surface, #fff));
    }
    button.advisory-chip:focus-visible {
      box-shadow: var(--crm-focus-ring-shadow, 0 0 0 3px #066afe);
    }
    .advisory-chip--muted, .advisory-chip--off {
      border-color: var(--crm-color-line, #e5e5e5);
      background: var(--crm-color-muted-container, #f3f3f3);
      color: var(--crm-color-muted, #5c5c5c);
      font-weight: 400;
    }
    .advisory-chip--off { cursor: default; }
    .advisory-chip__icon { width: 14px; height: 14px; font-size: 14px; }
    .advisory-chip__confidence { font-variant-numeric: tabular-nums; font-weight: 400; }
    .advisory-chip__decision { font-weight: 400; }
  `],
})
export class AdvisoryChipComponent {
  suggestion = input<JevSuggestion | null | undefined>(null);
  /** Display labels keyed by suggestion value; values without a label are shown as-is. */
  labels = input<Record<string, string>>({});
  /** Advisory area, used to look up its confidence threshold in ADVISORY_CONFIDENCE_THRESHOLDS. */
  area = input<string | null>(null);
  /** Explicit threshold; wins over the area's configured one. */
  threshold = input<number | undefined>(undefined);
  /** Show the muted "AI advice off" chip when there is no suggestion because the area's Jev flag is off. */
  notActive = input(false);
  /** The person's recorded decision on this advisory, if any. */
  decision = input<AdvisoryOutcome | null | undefined>(null);

  open = output<void>();

  readonly displayValue = computed(() => {
    const current = this.suggestion();
    return current ? (this.labels()[current.value] ?? current.value) : '';
  });

  readonly confidencePercent = computed(() => Math.round((this.suggestion()?.confidence ?? 0) * 100));

  private readonly thresholds = inject(ADVISORY_CONFIDENCE_THRESHOLDS);

  readonly effectiveThreshold = computed(
    () => this.threshold() ?? resolveAdvisoryThreshold(this.thresholds, this.area()),
  );

  readonly lowConfidence = computed(() => (this.suggestion()?.confidence ?? 0) < this.effectiveThreshold());

  readonly ariaLabel = computed(
    () => `Advisory, not a decision: suggests ${this.displayValue()}, ${this.confidencePercent()}% confidence. Open details`,
  );

  protected outcomeLabel(outcome: AdvisoryOutcome): string {
    return OUTCOME_LABELS[outcome];
  }
}

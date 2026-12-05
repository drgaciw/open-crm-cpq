import { InjectionToken } from '@angular/core';
import { AdvisoryOutcome, JevSuggestion } from '@frontend/shared-models';

/** Confidence below which an advisory is shown muted and never used to prompt. */
export const DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD = 0.6;

/**
 * Per-area confidence thresholds, keyed by advisory area (for example `lead-score`, `approval-tier`). Areas left out use
 * {@link DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD}. Provide it at app level to tune an area without a code change.
 *
 * @example
 * { provide: ADVISORY_CONFIDENCE_THRESHOLDS, useValue: { 'approval-tier': 0.7 } }
 */
export const ADVISORY_CONFIDENCE_THRESHOLDS = new InjectionToken<Readonly<Record<string, number>>>(
  'ADVISORY_CONFIDENCE_THRESHOLDS',
  { providedIn: 'root', factory: () => ({}) },
);

/** The threshold for an area: the configured value when it is a number in [0, 1], otherwise the default. */
export function resolveAdvisoryThreshold(
  thresholds: Readonly<Record<string, number>>,
  area: string | null | undefined,
): number {
  const configured = area ? thresholds[area] : undefined;
  return typeof configured === 'number' && configured >= 0 && configured <= 1
    ? configured
    : DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD;
}

/**
 * Whether a gated action should first show the decision prompt: there is a confident advisory the person has not
 * decided on yet, and it disagrees with the action. A low-confidence advisory never prompts. The prompt never blocks.
 */
export function advisoryNeedsPrompt(options: {
  suggestion: JevSuggestion | null | undefined;
  decision: AdvisoryOutcome | null | undefined;
  threshold: number;
  disagrees: boolean;
}): boolean {
  const { suggestion, decision, threshold, disagrees } = options;
  return !!suggestion && !decision && disagrees && suggestion.confidence >= threshold;
}

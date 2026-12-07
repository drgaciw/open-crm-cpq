import { JevSuggestion } from './jev-suggestion.model';

/**
 * What a person did with a Jev advisory (ADR-015). Jev advises and a person decides, so every outcome is the
 * person's: accepting does not apply anything by itself, and an override carries the person's reason.
 */
export type AdvisoryOutcome = 'ACCEPTED' | 'DISMISSED' | 'OVERRIDDEN';

/** The record an advisory belongs to. */
export type AdvisoryRecordType = 'LEAD' | 'OPPORTUNITY' | 'QUOTE';

/** A person's decision on an advisory, as the decision panel emits it. */
export interface AdvisoryDecision {
  outcome: AdvisoryOutcome;
  /** Required for OVERRIDDEN; optional otherwise. */
  reason?: string;
}

/**
 * One client-side audit entry for an advisory decision. Kept in client telemetry only (owner decision,
 * 2026-12-05): there is no backend audit endpoint, so the entry carries no server-verified user.
 */
export interface DecisionAuditEntry {
  id: string;
  recordType: AdvisoryRecordType;
  recordId: string;
  /** The advisory area, for example `lead-score` or `approval-tier`. */
  area: string;
  /** Stable id of the advisory: model, rubric and computation time. */
  advisoryId: string;
  suggestedValue: string;
  confidence: number;
  outcome: AdvisoryOutcome;
  reason?: string;
  /** The signed-in user when the app knows it; null today because the SPA holds no identity (ADR-016). */
  actor: string | null;
  /** ISO-8601 timestamp of the decision. */
  at: string;
}

/** Stable advisory id: the same suggestion always yields the same id. */
export function advisoryId(suggestion: Pick<JevSuggestion, 'model' | 'rubricVersion' | 'computedAt'>): string {
  return `${suggestion.model}:${suggestion.rubricVersion}:${suggestion.computedAt}`;
}

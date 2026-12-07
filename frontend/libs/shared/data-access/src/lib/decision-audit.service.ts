import { DOCUMENT } from '@angular/common';
import { Injectable, inject, signal } from '@angular/core';
import {
  AdvisoryDecision,
  AdvisoryRecordType,
  DecisionAuditEntry,
  JevSuggestion,
  advisoryId,
} from '@frontend/shared-models';

/** localStorage key for the client-side decision audit trail. */
export const DECISION_AUDIT_STORAGE_KEY = 'crm.decisionAudit.v1';

/** Window event each new entry is dispatched as, so a telemetry sink can forward it later. */
export const DECISION_AUDIT_EVENT = 'crm:decision-audit';

/** Most entries kept in the browser; the oldest drop first. */
export const DECISION_AUDIT_LIMIT = 200;

export interface DecisionAuditInput {
  recordType: AdvisoryRecordType;
  recordId: string | number;
  area: string;
  suggestion: JevSuggestion;
  decision: AdvisoryDecision;
}

/**
 * Client-telemetry audit trail for Jev advisory decisions (ADR-015; owner decision 2026-12-05: no backend store).
 * Each accept, dismiss or override is kept in localStorage and dispatched as a `crm:decision-audit` window event.
 * Recording never calls the API and never changes the record.
 */
@Injectable({ providedIn: 'root' })
export class DecisionAuditService {
  private readonly document = inject(DOCUMENT);
  private readonly entriesState = signal<DecisionAuditEntry[]>(this.load());

  /** All entries, oldest first. */
  readonly entries = this.entriesState.asReadonly();

  record(input: DecisionAuditInput): DecisionAuditEntry {
    const { suggestion, decision } = input;
    if (decision.outcome === 'OVERRIDDEN' && !decision.reason?.trim()) {
      throw new Error('An override needs a reason');
    }
    const reason = decision.reason?.trim();
    const entry: DecisionAuditEntry = {
      id: newId(),
      recordType: input.recordType,
      recordId: String(input.recordId),
      area: input.area,
      advisoryId: advisoryId(suggestion),
      suggestedValue: suggestion.value,
      confidence: suggestion.confidence,
      outcome: decision.outcome,
      ...(reason ? { reason } : {}),
      actor: null,
      at: new Date().toISOString(),
    };
    const next = [...this.entriesState(), entry].slice(-DECISION_AUDIT_LIMIT);
    this.entriesState.set(next);
    this.save(next);
    this.document.defaultView?.dispatchEvent(new CustomEvent(DECISION_AUDIT_EVENT, { detail: entry }));
    return entry;
  }

  /** The latest decision on one advisory of a record, if any. */
  latestFor(
    recordType: AdvisoryRecordType,
    recordId: string | number,
    suggestion: JevSuggestion | null | undefined,
  ): DecisionAuditEntry | null {
    if (!suggestion) {
      return null;
    }
    const id = advisoryId(suggestion);
    const key = String(recordId);
    const matches = this.entriesState().filter(
      (entry) => entry.recordType === recordType && entry.recordId === key && entry.advisoryId === id,
    );
    return matches.length > 0 ? matches[matches.length - 1] : null;
  }

  private load(): DecisionAuditEntry[] {
    try {
      const raw = this.document.defaultView?.localStorage.getItem(DECISION_AUDIT_STORAGE_KEY);
      const parsed: unknown = raw ? JSON.parse(raw) : [];
      return Array.isArray(parsed) ? (parsed as DecisionAuditEntry[]) : [];
    } catch {
      return [];
    }
  }

  private save(entries: DecisionAuditEntry[]): void {
    try {
      this.document.defaultView?.localStorage.setItem(DECISION_AUDIT_STORAGE_KEY, JSON.stringify(entries));
    } catch {
      // Storage full or blocked: the in-memory trail and the window event still carry the entry.
    }
  }
}

function newId(): string {
  const cryptoApi = globalThis.crypto;
  return cryptoApi?.randomUUID ? cryptoApi.randomUUID() : `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

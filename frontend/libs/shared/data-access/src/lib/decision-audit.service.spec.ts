import { TestBed } from '@angular/core/testing';
import { JevSuggestion } from '@frontend/shared-models';
import {
  DECISION_AUDIT_EVENT,
  DECISION_AUDIT_LIMIT,
  DECISION_AUDIT_STORAGE_KEY,
  DecisionAuditService,
} from './decision-audit.service';

const suggestion: JevSuggestion = {
  value: '3',
  confidence: 0.82,
  probabilities: { '3': 0.82, '4': 0.18 },
  rubricVersion: 'lead-score-v1',
  model: 'typesafe/jev-1.13',
  advisory: true,
  computedAt: '2026-12-05T10:00:00Z',
};

describe('DecisionAuditService', () => {
  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({});
  });

  it('records a decision, persists it and dispatches a window event', () => {
    const service = TestBed.inject(DecisionAuditService);
    const events: CustomEvent[] = [];
    const listener = (event: Event) => events.push(event as CustomEvent);
    window.addEventListener(DECISION_AUDIT_EVENT, listener);

    const entry = service.record({
      recordType: 'LEAD', recordId: 7, area: 'lead-score', suggestion, decision: { outcome: 'ACCEPTED' },
    });
    window.removeEventListener(DECISION_AUDIT_EVENT, listener);

    expect.soft(entry.advisoryId).toBe('typesafe/jev-1.13:lead-score-v1:2026-12-05T10:00:00Z');
    expect.soft(entry.recordId).toBe('7');
    expect.soft(entry.actor).toBeNull();
    expect.soft(service.entries()).toEqual([entry]);
    expect.soft(JSON.parse(localStorage.getItem(DECISION_AUDIT_STORAGE_KEY) ?? '[]')).toEqual([entry]);
    expect(events.map((event) => event.detail)).toEqual([entry]);
  });

  it('requires a reason for an override and trims it', () => {
    const service = TestBed.inject(DecisionAuditService);
    const input = { recordType: 'QUOTE' as const, recordId: 1, area: 'approval-tier', suggestion };
    expect(() => service.record({ ...input, decision: { outcome: 'OVERRIDDEN', reason: '  ' } })).toThrow();
    const entry = service.record({ ...input, decision: { outcome: 'OVERRIDDEN', reason: ' Strategic account ' } });
    expect(entry.reason).toBe('Strategic account');
  });

  it('returns the latest decision for the same advisory only', () => {
    const service = TestBed.inject(DecisionAuditService);
    const input = { recordType: 'LEAD' as const, recordId: 7, area: 'lead-score', suggestion };
    service.record({ ...input, decision: { outcome: 'DISMISSED' } });
    service.record({ ...input, decision: { outcome: 'ACCEPTED' } });
    expect.soft(service.latestFor('LEAD', 7, suggestion)?.outcome).toBe('ACCEPTED');
    expect.soft(service.latestFor('LEAD', 8, suggestion)).toBeNull();
    expect(service.latestFor('LEAD', 7, { ...suggestion, computedAt: '2026-12-06T00:00:00Z' })).toBeNull();
  });

  it('reloads stored entries and caps the trail', () => {
    const first = TestBed.inject(DecisionAuditService);
    for (let i = 0; i < DECISION_AUDIT_LIMIT + 5; i++) {
      first.record({ recordType: 'LEAD', recordId: i, area: 'lead-score', suggestion, decision: { outcome: 'DISMISSED' } });
    }
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({});
    const reloaded = TestBed.inject(DecisionAuditService);
    expect.soft(reloaded.entries()).toHaveLength(DECISION_AUDIT_LIMIT);
    expect(reloaded.entries()[0].recordId).toBe('5');
  });

  it('starts empty when stored data is not valid JSON', () => {
    localStorage.setItem(DECISION_AUDIT_STORAGE_KEY, '{oops');
    expect(TestBed.inject(DecisionAuditService).entries()).toEqual([]);
  });
});

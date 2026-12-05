import { JevSuggestion } from '@frontend/shared-models';
import {
  DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD,
  advisoryNeedsPrompt,
  resolveAdvisoryThreshold,
} from './advisory-thresholds';

const suggestion: JevSuggestion = {
  value: '1', confidence: 0.7, probabilities: { '1': 0.7 }, rubricVersion: 'r', model: 'm', advisory: true,
  computedAt: '2026-12-05T10:00:00Z',
};

describe('advisory thresholds', () => {
  it('resolves a configured area threshold and falls back to the default', () => {
    const map = { 'approval-tier': 0.75, broken: 3 };
    expect.soft(resolveAdvisoryThreshold(map, 'approval-tier')).toBe(0.75);
    expect.soft(resolveAdvisoryThreshold(map, 'lead-score')).toBe(DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD);
    expect.soft(resolveAdvisoryThreshold(map, 'broken')).toBe(DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD);
    expect(resolveAdvisoryThreshold(map, null)).toBe(DEFAULT_ADVISORY_CONFIDENCE_THRESHOLD);
  });

  it('prompts only for a confident, undecided advisory that disagrees', () => {
    const base = { suggestion, decision: null, threshold: 0.6, disagrees: true };
    expect.soft(advisoryNeedsPrompt(base)).toBe(true);
    expect.soft(advisoryNeedsPrompt({ ...base, suggestion: null })).toBe(false);
    expect.soft(advisoryNeedsPrompt({ ...base, decision: 'DISMISSED' })).toBe(false);
    expect.soft(advisoryNeedsPrompt({ ...base, disagrees: false })).toBe(false);
    expect(advisoryNeedsPrompt({ ...base, threshold: 0.8 })).toBe(false);
  });
});

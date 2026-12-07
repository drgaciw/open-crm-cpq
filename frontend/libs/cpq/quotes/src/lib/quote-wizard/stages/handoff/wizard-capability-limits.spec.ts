import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import { deriveWizardState } from '../../wizard-state';
import {
  DOWNSTREAM_CAPABILITY_LIMITS,
  deriveHandoffSummary,
  formatArtifactError,
  isArtifactConflictError,
} from './wizard-capability-limits';

function makeLine(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `PROD-${id}`,
    quantity: 1,
    sortOrder: id,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
  };
}

function makeQuote(overrides: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 101,
    uuid: 'quote-uuid-101',
    quoteNumber: 'Q-2026-0101',
    name: 'Enterprise Platform Quote',
    customerExternalId: 'CUST-101',
    status: 'DRAFT',
    approvalState: 'NONE',
    durationInMonths: 12,
    currency: 'USD',
    totalAmount: 24000,
    version: 4,
    lineItems: [makeLine(1)],
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-07T15:00:00Z',
    ...overrides,
  };
}

describe('wizard-capability-limits (DRG-710)', () => {
  describe('DOWNSTREAM_CAPABILITY_LIMITS', () => {
    it('explicitly lists Order orchestration, Subscription activation, and Contract / Asset S4 apply as held/unavailable', () => {
      const names = DOWNSTREAM_CAPABILITY_LIMITS.map((item) => item.name);
      expect(names).toEqual([
        'Order orchestration',
        'Subscription activation',
        'Contract / Asset S4 apply',
      ]);

      for (const item of DOWNSTREAM_CAPABILITY_LIMITS) {
        expect(['Unavailable in this release', 'Held in this release']).toContain(item.statusLabel);
        expect(item.explanation.trim().length).toBeGreaterThan(20);
        expect(item.ownerBoundary.trim().length).toBeGreaterThan(0);

        const combined = `${item.name} ${item.statusLabel} ${item.explanation}`.toLowerCase();
        expect(combined).not.toContain('fulfillment complete');
        expect(combined).not.toContain('order fulfilled');
        expect(combined).not.toContain('subscription active');
        expect(combined).not.toContain('deal');
      }
    });
  });

  describe('deriveHandoffSummary', () => {
    it('classifies ACCEPTED quote as ACCEPTED handoff record without reporting fulfillment complete', () => {
      const quote = makeQuote({ status: 'ACCEPTED', approvalState: 'APPROVED' });
      const summary = deriveHandoffSummary(quote, deriveWizardState(quote));

      expect(summary.kind).toBe('ACCEPTED');
      expect(summary.terminal).toBe(true);
      expect(summary.heading).toContain('accepted');

      const copy = `${summary.heading} ${summary.detail} ${summary.nextStepGuidance}`.toLowerCase();
      expect(copy).not.toContain('fulfillment complete');
      expect(copy).not.toContain('order fulfilled');
      expect(copy).not.toContain('subscription active');
      expect(copy).not.toContain('deals');
    });

    it('classifies PENDING_APPROVAL quote as PENDING_APPROVAL', () => {
      const quote = makeQuote({ status: 'PENDING_APPROVAL', approvalState: 'PENDING' });
      const summary = deriveHandoffSummary(quote, deriveWizardState(quote));

      expect(summary.kind).toBe('PENDING_APPROVAL');
      expect(summary.terminal).toBe(false);
      expect(summary.detail).toContain('Approvals');
    });

    it('classifies APPROVED and SENT quotes as READY_FOR_ACCEPTANCE', () => {
      const approved = makeQuote({ status: 'APPROVED', approvalState: 'APPROVED' });
      const approvedSummary = deriveHandoffSummary(approved, deriveWizardState(approved));
      expect(approvedSummary.kind).toBe('READY_FOR_ACCEPTANCE');
      expect(approvedSummary.terminal).toBe(false);

      const sent = makeQuote({ status: 'SENT', approvalState: 'APPROVED' });
      const sentSummary = deriveHandoffSummary(sent, deriveWizardState(sent));
      expect(sentSummary.kind).toBe('READY_FOR_ACCEPTANCE');
      expect(sentSummary.terminal).toBe(false);
      expect(sentSummary.heading.toLowerCase()).toContain('sent');
    });

    it('classifies REJECTED, EXPIRED, and CANCELLED as distinct terminal outcomes', () => {
      const rejected = makeQuote({ status: 'REJECTED', approvalState: 'REJECTED' });
      const rejectedSummary = deriveHandoffSummary(rejected, deriveWizardState(rejected));
      expect(rejectedSummary.kind).toBe('REJECTED');
      expect(rejectedSummary.terminal).toBe(true);

      const expired = makeQuote({ status: 'EXPIRED' });
      const expiredSummary = deriveHandoffSummary(expired, deriveWizardState(expired));
      expect(expiredSummary.kind).toBe('EXPIRED');
      expect(expiredSummary.terminal).toBe(true);

      const cancelled = makeQuote({ status: 'CANCELLED' });
      const cancelledSummary = deriveHandoffSummary(cancelled, deriveWizardState(cancelled));
      expect(cancelledSummary.kind).toBe('CANCELLED');
      expect(cancelledSummary.terminal).toBe(true);
    });

    it('classifies DRAFT and IN_REVIEW quotes as IN_PROGRESS', () => {
      const draft = makeQuote({ status: 'DRAFT' });
      expect(deriveHandoffSummary(draft, deriveWizardState(draft)).kind).toBe('IN_PROGRESS');

      const inReview = makeQuote({ status: 'IN_REVIEW' });
      expect(deriveHandoffSummary(inReview, deriveWizardState(inReview)).kind).toBe('IN_PROGRESS');
    });
  });

  describe('formatArtifactError', () => {
    it('marks HTTP 503 and network status 0 as unavailable', () => {
      const serviceDown = formatArtifactError({
        status: 503,
        message: 'Http failure response for /api/v1/quotes/101/documents: 503 Service Unavailable',
      });
      expect(serviceDown.unavailable).toBe(true);
      expect(serviceDown.message).toContain('temporarily unavailable');

      const networkDown = formatArtifactError({ status: 0, message: 'Unknown Error' });
      expect(networkDown.unavailable).toBe(true);
      expect(networkDown.message).toContain('temporarily unavailable');
    });

    it('formats H1-shaped message [CODE] when errorCode is present', () => {
      const bodyCode = formatArtifactError({
        status: 503,
        error: { message: 'Quote document store offline', errorCode: 'DOC_STORE_503' },
      });
      expect(bodyCode).toEqual({
        message: 'Quote document store offline [DOC_STORE_503]',
        unavailable: true,
      });

      const topLevelCode = formatArtifactError({
        status: 500,
        errorCode: 'INTERNAL_ERR',
        message: 'Unexpected server error',
      });
      expect(topLevelCode).toEqual({
        message: 'Unexpected server error [INTERNAL_ERR]',
        unavailable: false,
      });
    });

    it('handles non-error values without throwing', () => {
      expect(formatArtifactError(null)).toEqual({
        message: 'Unable to load quote documents.',
        unavailable: false,
      });
      expect(isArtifactConflictError({ status: 409 })).toBe(true);
      expect(isArtifactConflictError({ status: 503 })).toBe(false);
    });
  });
});

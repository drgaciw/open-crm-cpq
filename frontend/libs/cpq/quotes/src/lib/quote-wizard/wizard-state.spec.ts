import type { QuoteDto, QuoteLineItemDto } from '@frontend/shared-models';
import {
  REFUSAL_PRECEDENCE,
  deriveWizardState,
  pickRefusal,
  refusalForConflict,
} from './wizard-state';

function line(id: number): QuoteLineItemDto {
  return {
    id,
    uuid: `line-uuid-${id}`,
    productExternalId: `P-${id}`,
    quantity: 1,
    sortOrder: id,
    createdAt: '',
    updatedAt: '',
  };
}

function quote(partial: Partial<QuoteDto> = {}): QuoteDto {
  return {
    id: 42,
    uuid: 'quote-uuid-42',
    name: 'Q',
    customerExternalId: 'C-1',
    status: 'DRAFT',
    approvalState: 'NONE',
    durationInMonths: 12,
    createdAt: '',
    updatedAt: '',
    version: 3,
    ...partial,
  };
}

const priced: Partial<QuoteDto> = { lineItems: [line(1), line(2)], totalAmount: 100 };

describe('deriveWizardState', () => {
  describe('stages from authoritative quote state (AC1)', () => {
    it('S2 Configure: DRAFT quote without lines; cannot advance until a line exists', () => {
      const s = deriveWizardState(quote({ lineItems: [] }));
      expect(s.stage).toBe('S2');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBeNull();
    });

    it('S2 Configure: DRAFT quote with lineItems absent', () => {
      expect(deriveWizardState(quote()).stage).toBe('S2');
    });

    it('S4 Review: DRAFT quote with lines, priced and not stale; may advance', () => {
      const s = deriveWizardState(quote({ ...priced }));
      expect(s.stage).toBe('S4');
      expect(s.canAdvance).toBe(true);
      expect(s.refusal).toBeNull();
    });

    it('S4 Review: IN_REVIEW quote with lines, priced', () => {
      const s = deriveWizardState(quote({ ...priced, status: 'IN_REVIEW' }));
      expect(s.stage).toBe('S4');
      expect(s.canAdvance).toBe(true);
    });

    it('S6 Accept: APPROVED or SENT quote, priced; may advance', () => {
      for (const status of ['APPROVED', 'SENT'] as const) {
        const s = deriveWizardState(quote({ ...priced, status, approvalState: 'APPROVED' }));
        expect(s.stage).toBe('S6');
        expect(s.canAdvance).toBe(true);
        expect(s.refusal).toBeNull();
      }
    });

    it('carries server ids: quote id/uuid, line id/uuid and version', () => {
      const s = deriveWizardState(quote({ ...priced, version: 7 }));
      expect(s.quoteId).toBe(42);
      expect(s.quoteUuid).toBe('quote-uuid-42');
      expect(s.version).toBe(7);
      expect(s.lines).toEqual([
        { id: 1, uuid: 'line-uuid-1' },
        { id: 2, uuid: 'line-uuid-2' },
      ]);
    });

    it('version is null when the server omits it', () => {
      expect(deriveWizardState(quote({ version: undefined })).version).toBeNull();
    });
  });

  describe('refused transitions (AC2)', () => {
    it('STALE_PRICE: ramp schedule stale keeps the quote at S3', () => {
      const s = deriveWizardState(quote({ ...priced, rampScheduleStale: true }));
      expect(s.stage).toBe('S3');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('STALE_PRICE');
    });

    it('STALE_PRICE: flat quote with lines and no totalAmount stays at S3', () => {
      const s = deriveWizardState(quote({ lineItems: [line(1)], totalAmount: undefined }));
      expect(s.stage).toBe('S3');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('STALE_PRICE');
    });

    it('STALE_PRICE: IN_REVIEW quote without totalAmount stays at S3', () => {
      const s = deriveWizardState(quote({ lineItems: [line(1)], status: 'IN_REVIEW' }));
      expect(s.stage).toBe('S3');
      expect(s.refusal).toBe('STALE_PRICE');
    });

    it('STALE_PRICE: APPROVED or SENT quote with a stale ramp stays at S6 and cannot accept', () => {
      for (const status of ['APPROVED', 'SENT'] as const) {
        const s = deriveWizardState(
          quote({ ...priced, status, approvalState: 'APPROVED', rampScheduleStale: true }),
        );
        expect(s.stage).toBe('S6');
        expect(s.canAdvance).toBe(false);
        expect(s.refusal).toBe('STALE_PRICE');
      }
    });

    it('APPROVAL_PENDING: PENDING_APPROVAL status is S5 and cannot advance', () => {
      const s = deriveWizardState(
        quote({ ...priced, status: 'PENDING_APPROVAL', approvalState: 'PENDING' }),
      );
      expect(s.stage).toBe('S5');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('APPROVAL_PENDING');
    });

    it('APPROVAL_PENDING: PENDING_APPROVAL status with approvalState NONE is still S5', () => {
      const s = deriveWizardState(quote({ ...priced, status: 'PENDING_APPROVAL' }));
      expect(s.stage).toBe('S5');
      expect(s.refusal).toBe('APPROVAL_PENDING');
    });

    it('APPROVAL_PENDING: DRAFT status with approvalState PENDING is S5', () => {
      const s = deriveWizardState(quote({ ...priced, approvalState: 'PENDING' }));
      expect(s.stage).toBe('S5');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('APPROVAL_PENDING');
    });

    it('APPROVAL_PENDING outranks STALE_PRICE', () => {
      const s = deriveWizardState(
        quote({ ...priced, status: 'PENDING_APPROVAL', rampScheduleStale: true }),
      );
      expect(s.refusal).toBe('APPROVAL_PENDING');
    });

    it('APPROVAL_REJECTED (blocked): REJECTED status is terminal', () => {
      const s = deriveWizardState(quote({ ...priced, status: 'REJECTED', approvalState: 'REJECTED' }));
      expect(s.stage).toBe('TERMINAL');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('APPROVAL_REJECTED');
    });

    it('APPROVAL_REJECTED (blocked): approvalState REJECTED on a non-terminal quote refuses advance', () => {
      const s = deriveWizardState(quote({ ...priced, approvalState: 'REJECTED' }));
      expect(s.stage).toBe('S4');
      expect(s.canAdvance).toBe(false);
      expect(s.refusal).toBe('APPROVAL_REJECTED');
    });

    it('APPROVAL_REJECTED outranks STALE_PRICE', () => {
      const s = deriveWizardState(
        quote({ ...priced, approvalState: 'REJECTED', rampScheduleStale: true }),
      );
      expect(s.refusal).toBe('APPROVAL_REJECTED');
    });

    it('QUOTE_CLOSED (blocked): ACCEPTED, EXPIRED and CANCELLED are terminal', () => {
      for (const status of ['ACCEPTED', 'EXPIRED', 'CANCELLED'] as const) {
        const s = deriveWizardState(quote({ ...priced, status, approvalState: 'APPROVED' }));
        expect(s.stage).toBe('TERMINAL');
        expect(s.canAdvance).toBe(false);
        expect(s.refusal).toBe('QUOTE_CLOSED');
      }
    });

    it('QUOTE_CLOSED outranks STALE_PRICE', () => {
      const s = deriveWizardState(quote({ ...priced, status: 'EXPIRED', rampScheduleStale: true }));
      expect(s.refusal).toBe('QUOTE_CLOSED');
    });
  });

  describe('malformed or missing context falls back to S1 (AC4)', () => {
    const fallback = {
      stage: 'S1',
      canAdvance: false,
      refusal: 'INVALID_CONTEXT',
      quoteId: null,
      quoteUuid: null,
      version: null,
      lines: [],
    };

    it('null quote', () => {
      expect(deriveWizardState(null)).toEqual(fallback);
    });

    it('undefined or non-object payload', () => {
      expect(deriveWizardState(undefined as unknown as QuoteDto)).toEqual(fallback);
      expect(deriveWizardState('42' as unknown as QuoteDto)).toEqual(fallback);
    });

    it.each([
      ['missing id', { id: undefined }],
      ['non-numeric id', { id: '42' }],
      ['missing uuid', { uuid: undefined }],
      ['blank uuid', { uuid: '  ' }],
      ['missing status', { status: undefined }],
      ['unknown status', { status: 'ARCHIVED' }],
      ['unknown approvalState', { approvalState: 'MAYBE' }],
      ['non-numeric version', { version: 'v3' }],
      ['lineItems not an array', { lineItems: { id: 1 } }],
      ['line without id', { lineItems: [{ ...line(1), id: undefined }] }],
      ['line without uuid', { lineItems: [{ ...line(1), uuid: '' }] }],
    ])('%s', (_name, patch) => {
      const s = deriveWizardState({ ...quote(priced), ...patch } as unknown as QuoteDto);
      expect(s).toEqual(fallback);
    });
  });
});

describe('refusal precedence (AC2)', () => {
  it('is defined in one fail-closed order', () => {
    expect(REFUSAL_PRECEDENCE).toEqual([
      'INVALID_CONTEXT',
      'QUOTE_CLOSED',
      'APPROVAL_REJECTED',
      'VERSION_CHANGED',
      'APPROVAL_PENDING',
      'STALE_PRICE',
    ]);
  });

  it('pickRefusal returns the highest-ranked candidate and ignores nulls', () => {
    expect(pickRefusal('VERSION_CHANGED', 'QUOTE_CLOSED')).toBe('QUOTE_CLOSED');
    expect(pickRefusal('STALE_PRICE', null, 'APPROVAL_PENDING')).toBe('APPROVAL_PENDING');
    expect(pickRefusal('STALE_PRICE', 'VERSION_CHANGED')).toBe('VERSION_CHANGED');
    expect(pickRefusal(null, null)).toBeNull();
    expect(pickRefusal()).toBeNull();
  });
});

describe('refusalForConflict (AC4)', () => {
  it('maps a stale ramp schedule 409 to STALE_PRICE', () => {
    expect(refusalForConflict({ status: 409, error: { errorCode: 'RAMP_SCHEDULE_STALE' } })).toBe(
      'STALE_PRICE',
    );
  });

  it.each([
    'QUOTE_VERSION_CONFLICT',
    'VERSION_CONFLICT',
    'QUOTE_VERSION_MISMATCH',
    'STALE_APPROVAL_SUBMISSION',
    'ACCEPTANCE_TOKEN_STALE_VERSION',
    'SOMETHING_NEW',
  ])('maps %s to VERSION_CHANGED', (errorCode) => {
    expect(refusalForConflict({ status: 409, error: { errorCode } })).toBe('VERSION_CHANGED');
  });

  it('maps an error without a code to VERSION_CHANGED', () => {
    expect(refusalForConflict(null)).toBe('VERSION_CHANGED');
    expect(refusalForConflict({ status: 409 })).toBe('VERSION_CHANGED');
  });
});

import type { QuoteApprovalState, QuoteDto, QuoteStatus } from '@frontend/shared-models';

/**
 * Quote wizard state model (DRG-705). The stage is always derived from the server's quote;
 * the wizard stores nothing authoritative itself.
 * See docs/plans/drg-705-wizard-state-matrix-decision-brief.md section 3.
 */

/** S1 Context, S2 Configure, S3 Price, S4 Review, S5 Approval, S6 Accept/handoff. */
export type WizardStage = 'S1' | 'S2' | 'S3' | 'S4' | 'S5' | 'S6' | 'TERMINAL';

export type WizardRefusal =
  | 'STALE_PRICE'
  | 'APPROVAL_PENDING'
  | 'APPROVAL_REJECTED'
  | 'QUOTE_CLOSED'
  | 'INVALID_CONTEXT'
  | 'VERSION_CHANGED';

/** Server line identity. The wizard never creates client-side line ids. */
export interface WizardLineRef {
  id: number;
  uuid: string;
}

export interface WizardState {
  stage: WizardStage;
  canAdvance: boolean;
  refusal: WizardRefusal | null;
  quoteId: number | null;
  quoteUuid: string | null;
  version: number | null;
  lines: WizardLineRef[];
}

const QUOTE_STATUSES: ReadonlySet<QuoteStatus> = new Set<QuoteStatus>([
  'DRAFT',
  'IN_REVIEW',
  'PENDING_APPROVAL',
  'APPROVED',
  'SENT',
  'ACCEPTED',
  'EXPIRED',
  'CANCELLED',
  'REJECTED',
]);

const APPROVAL_STATES: ReadonlySet<QuoteApprovalState> = new Set<QuoteApprovalState>([
  'NONE',
  'PENDING',
  'APPROVED',
  'REJECTED',
]);

const CLOSED_STATUSES: ReadonlySet<QuoteStatus> = new Set<QuoteStatus>([
  'ACCEPTED',
  'EXPIRED',
  'CANCELLED',
]);

/** 409 error codes that mean the price must be recalculated; any other conflict is a version change. */
const STALE_PRICE_CONFLICT_CODES: ReadonlySet<string> = new Set(['RAMP_SCHEDULE_STALE']);

function invalidContext(): WizardState {
  return {
    stage: 'S1',
    canAdvance: false,
    refusal: 'INVALID_CONTEXT',
    quoteId: null,
    quoteUuid: null,
    version: null,
    lines: [],
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isServerId(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value);
}

function isUuid(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}

function isAbsent(value: unknown): value is null | undefined {
  return value === null || value === undefined;
}

function readLines(value: unknown): WizardLineRef[] | null {
  if (isAbsent(value)) {
    return [];
  }
  if (!Array.isArray(value)) {
    return null;
  }
  const lines: WizardLineRef[] = [];
  for (const item of value) {
    if (!isRecord(item) || !isServerId(item['id']) || !isUuid(item['uuid'])) {
      return null;
    }
    lines.push({ id: item['id'], uuid: item['uuid'] });
  }
  return lines;
}

/**
 * Derives the wizard stage, whether the user may move forward, and why not, from the last-read
 * server quote. Never throws: missing or malformed input yields S1 with INVALID_CONTEXT.
 */
export function deriveWizardState(quote: QuoteDto | null): WizardState {
  if (!isRecord(quote)) {
    return invalidContext();
  }
  const raw = quote as unknown as Record<string, unknown>;
  const { id, uuid, status, approvalState, version } = raw;
  if (!isServerId(id) || !isUuid(uuid)) {
    return invalidContext();
  }
  if (typeof status !== 'string' || !QUOTE_STATUSES.has(status as QuoteStatus)) {
    return invalidContext();
  }
  if (
    !isAbsent(approvalState) &&
    !(typeof approvalState === 'string' && APPROVAL_STATES.has(approvalState as QuoteApprovalState))
  ) {
    return invalidContext();
  }
  if (!isAbsent(version) && !isServerId(version)) {
    return invalidContext();
  }
  const lines = readLines(raw['lineItems']);
  if (lines === null) {
    return invalidContext();
  }

  const base = { quoteId: id, quoteUuid: uuid, version: isAbsent(version) ? null : version, lines };
  const at = (stage: WizardStage, refusal: WizardRefusal | null): WizardState => ({
    ...base,
    stage,
    refusal,
    canAdvance: refusal === null && stage !== 'S2',
  });

  const quoteStatus = status as QuoteStatus;
  if (quoteStatus === 'REJECTED') {
    return at('TERMINAL', 'APPROVAL_REJECTED');
  }
  if (CLOSED_STATUSES.has(quoteStatus)) {
    return at('TERMINAL', 'QUOTE_CLOSED');
  }

  // A flat quote has no stale flag on the wire, so a missing total also counts as stale (fails closed).
  const stale = raw['rampScheduleStale'] === true || !isServerId(raw['totalAmount']);

  let stage: WizardStage;
  if (quoteStatus === 'APPROVED' || quoteStatus === 'SENT') {
    stage = 'S6';
  } else if (quoteStatus === 'PENDING_APPROVAL' || approvalState === 'PENDING') {
    stage = 'S5';
  } else if (lines.length === 0) {
    stage = 'S2';
  } else if (stale) {
    stage = 'S3';
  } else {
    stage = 'S4';
  }

  return at(
    stage,
    pickRefusal(
      approvalState === 'REJECTED' ? 'APPROVAL_REJECTED' : null,
      stage === 'S5' || approvalState === 'PENDING' ? 'APPROVAL_PENDING' : null,
      stage !== 'S2' && stale ? 'STALE_PRICE' : null,
    ),
  );
}

/**
 * The single refusal order, highest first. When several refusals apply, the wizard shows the
 * first one in this list. Terminal refusals rank above VERSION_CHANGED and 409 conflicts (fail closed).
 */
export const REFUSAL_PRECEDENCE: readonly WizardRefusal[] = Object.freeze([
  'INVALID_CONTEXT',
  'QUOTE_CLOSED',
  'APPROVAL_REJECTED',
  'VERSION_CHANGED',
  'APPROVAL_PENDING',
  'STALE_PRICE',
]);

/** Returns the highest-ranked refusal among the candidates, or null when none applies. */
export function pickRefusal(...candidates: (WizardRefusal | null)[]): WizardRefusal | null {
  return REFUSAL_PRECEDENCE.find((refusal) => candidates.includes(refusal)) ?? null;
}

/** Maps a 409 from a wizard action to the refusal the wizard shows while it re-derives the stage. */
export function refusalForConflict(error: unknown): WizardRefusal {
  const outer = isRecord(error) ? error : {};
  const body = isRecord(outer['error']) ? outer['error'] : {};
  const code = body['errorCode'] ?? outer['errorCode'];
  return typeof code === 'string' && STALE_PRICE_CONFLICT_CODES.has(code)
    ? 'STALE_PRICE'
    : 'VERSION_CHANGED';
}

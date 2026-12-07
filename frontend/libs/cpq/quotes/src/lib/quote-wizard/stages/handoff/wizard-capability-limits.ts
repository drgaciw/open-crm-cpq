import type { QuoteDto } from '@frontend/shared-models';
import type { WizardState } from '../../wizard-state';

/**
 * Authoritative handoff outcome classifications for DRG-710 ([UI-CPQ-01.6]).
 * Derived solely from server quote state and wizard state — never client-fabricated.
 */
export type HandoffOutcomeKind =
  | 'ACCEPTED'
  | 'PENDING_APPROVAL'
  | 'READY_FOR_ACCEPTANCE'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED'
  | 'IN_PROGRESS';

export type HandoffTone = 'success' | 'warning' | 'info' | 'danger' | 'neutral';

export interface CapabilityLimitItem {
  readonly id: string;
  readonly name: string;
  readonly statusLabel: 'Unavailable in this release' | 'Held in this release';
  readonly explanation: string;
  readonly ownerBoundary: string;
}

export interface HandoffSummary {
  readonly kind: HandoffOutcomeKind;
  readonly tone: HandoffTone;
  readonly icon: string;
  readonly heading: string;
  readonly detail: string;
  readonly nextStepGuidance: string;
  readonly terminal: boolean;
}

export interface ArtifactErrorInfo {
  readonly message: string;
  readonly unavailable: boolean;
}

/**
 * Explicit downstream capability boundaries held or unavailable in this release.
 * Surfaces honest non-completion disclosures without exposing kickoff mutations.
 */
export const DOWNSTREAM_CAPABILITY_LIMITS: readonly CapabilityLimitItem[] = Object.freeze([
  Object.freeze({
    id: 'order-orchestration',
    name: 'Order orchestration',
    statusLabel: 'Held in this release',
    explanation:
      'Order orchestration saga and command relay remain feature-flagged off in this release. Quote acceptance records commercial agreement only and does not automatically submit or execute downstream orders.',
    ownerBoundary: 'order-service',
  }),
  Object.freeze({
    id: 'subscription-activation',
    name: 'Subscription activation',
    statusLabel: 'Held in this release',
    explanation:
      'Subscription lifecycle UI and automated activation remain held in this release. No subscription record is created or activated by this wizard.',
    ownerBoundary: 'subscription-service',
  }),
  Object.freeze({
    id: 'contract-asset-s4-apply',
    name: 'Contract / Asset S4 apply',
    statusLabel: 'Held in this release',
    explanation:
      'Document-driven S4 contract and asset lifecycle mutations remain behind the asset-lifecycle readiness hold in this release.',
    ownerBoundary: 'asset-service',
  }),
]);

/**
 * Classifies the quote's authoritative handoff posture from server state.
 * Never claims downstream order, subscription, or asset completion.
 */
export function deriveHandoffSummary(quote: QuoteDto, wizardState: WizardState): HandoffSummary {
  switch (quote.status) {
    case 'ACCEPTED':
      return {
        kind: 'ACCEPTED',
        tone: 'success',
        icon: 'verified',
        heading: 'Quote accepted — handoff record ready',
        detail:
          'Commercial agreement is recorded on the server for this quote. Downstream teams can review this quote record and its read-only documents; downstream order, subscription, and asset workflows are not triggered here.',
        nextStepGuidance:
          'Open the quote record for full commercial history or return to Opportunities.',
        terminal: true,
      };
    case 'REJECTED':
      return {
        kind: 'REJECTED',
        tone: 'danger',
        icon: 'cancel',
        heading: 'Quote rejected',
        detail:
          'This quote was rejected and is closed in a terminal state. No downstream handoff is available for a rejected quote.',
        nextStepGuidance:
          'Open the quote record to review rejection details, create a revised quote, or return to Opportunities.',
        terminal: true,
      };
    case 'EXPIRED':
      return {
        kind: 'EXPIRED',
        tone: 'neutral',
        icon: 'event_busy',
        heading: 'Quote expired',
        detail:
          'This quote has passed its validity date and is closed in a terminal state. It cannot be accepted or handed off.',
        nextStepGuidance:
          'Open the quote record to clone a new version or browse Quotes.',
        terminal: true,
      };
    case 'CANCELLED':
      return {
        kind: 'CANCELLED',
        tone: 'neutral',
        icon: 'block',
        heading: 'Quote cancelled',
        detail:
          'This quote was cancelled and closed without customer acceptance or downstream handoff.',
        nextStepGuidance:
          'Return to Quotes or Opportunities to continue work on an active commercial record.',
        terminal: true,
      };
    case 'APPROVED':
      return {
        kind: 'READY_FOR_ACCEPTANCE',
        tone: 'info',
        icon: 'assignment_turned_in',
        heading: 'Quote approved — ready for acceptance',
        detail:
          'Approvals are satisfied and this quote is ready to be sent or accepted. Handoff stays pending until customer acceptance is recorded on the server.',
        nextStepGuidance:
          'Complete sending or acceptance from the quote workflow, then reload this view to verify the accepted record.',
        terminal: false,
      };
    case 'SENT':
      return {
        kind: 'READY_FOR_ACCEPTANCE',
        tone: 'info',
        icon: 'mark_email_read',
        heading: 'Quote sent — awaiting customer acceptance',
        detail:
          'This quote has been sent to the customer and is awaiting formal acceptance. Handoff stays pending until acceptance is recorded on the server.',
        nextStepGuidance:
          'Record customer acceptance in the quote workflow, then reload this view to inspect the accepted record.',
        terminal: false,
      };
    case 'PENDING_APPROVAL':
      return pendingApprovalSummary();
    default:
      break;
  }

  if (
    quote.approvalState === 'PENDING' ||
    wizardState.stage === 'S5' ||
    wizardState.refusal === 'APPROVAL_PENDING'
  ) {
    return pendingApprovalSummary();
  }

  if (wizardState.stage === 'S6') {
    return {
      kind: 'READY_FOR_ACCEPTANCE',
      tone: 'info',
      icon: 'assignment_turned_in',
      heading: 'Quote ready for acceptance',
      detail:
        'Approvals are satisfied and this quote is awaiting customer acceptance. Handoff stays pending until acceptance is recorded on the server.',
      nextStepGuidance:
        'Complete customer acceptance from the quote workflow, then reload this view.',
      terminal: false,
    };
  }

  return {
    kind: 'IN_PROGRESS',
    tone: 'info',
    icon: 'edit_note',
    heading: 'Quote still in progress',
    detail:
      'This quote is still in authoring or review and has not reached approval or customer acceptance yet.',
    nextStepGuidance:
      'Finish line configuration, pricing, and review before submitting for approval or customer acceptance.',
    terminal: false,
  };
}

function pendingApprovalSummary(): HandoffSummary {
  return {
    kind: 'PENDING_APPROVAL',
    tone: 'warning',
    icon: 'hourglass_top',
    heading: 'Awaiting approval decision',
    detail:
      'This quote is waiting in the Approvals inbox before it can be sent or accepted. No handoff is active while approval is pending.',
    nextStepGuidance:
      'Check status in Approvals or reload this quote after an approval decision is recorded.',
    terminal: false,
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function readNonEmptyString(value: unknown): string | null {
  if (typeof value !== 'string') {
    return null;
  }
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function readHttpStatus(error: unknown): number | null {
  if (!isRecord(error) || !('status' in error)) {
    return null;
  }
  const status = error['status'];
  return typeof status === 'number' && Number.isFinite(status) ? status : null;
}

/**
 * Formats document read errors in H1 shape (`message [CODE]` when `errorCode` is present)
 * and flags HTTP 503 or network status 0 as unavailable.
 */
export function formatArtifactError(err: unknown): ArtifactErrorInfo {
  const outer = isRecord(err) ? err : {};
  const body = isRecord(outer['error']) ? outer['error'] : {};
  const status = readHttpStatus(err);
  const unavailable = status === 503 || status === 0;

  const code =
    readNonEmptyString(outer['errorCode']) ?? readNonEmptyString(body['errorCode']);
  const bodyMessage = readNonEmptyString(body['message']);
  const outerMessage = readNonEmptyString(outer['message']);

  let baseMessage: string;
  if (bodyMessage) {
    baseMessage = bodyMessage;
  } else if (unavailable) {
    baseMessage =
      'Document service is temporarily unavailable. Retry when the service recovers or open the quote record directly.';
  } else if (outerMessage) {
    baseMessage = outerMessage;
  } else {
    baseMessage = 'Unable to load quote documents.';
  }

  return {
    message: code ? `${baseMessage} [${code}]` : baseMessage,
    unavailable,
  };
}

/** Returns true when the error represents an HTTP 409 optimistic-lock or state conflict. */
export function isArtifactConflictError(err: unknown): boolean {
  return readHttpStatus(err) === 409;
}

export type DecisionInboxAction =
  | 'REQUEST_EVIDENCE'
  | 'ACKNOWLEDGE'
  | 'DISMISS'
  | 'PROPOSE_DRAFT';

export type DecisionCardStatus =
  | 'OPEN'
  | 'STALE'
  | 'ACTIONED'
  | 'DISMISSED'
  | 'EXPIRED';

export type DismissalQualityReason =
  | 'IRRELEVANT_ADVICE'
  | 'MISSING_CONTEXT'
  | 'STALE_DATA'
  | 'CONFLICTS_WITH_CUSTOMER_AGREEMENT'
  | 'INACCURATE_ACTION';

/** N6.3: static approved action labels — application never synthesizes model rationale text. */
export const APPROVED_DECISION_ACTION_LABELS: Record<string, string> = {
  PROPOSE_DRAFT: 'Propose Draft Revision',
  REQUEST_EVIDENCE: 'Request Supporting Evidence',
  ACKNOWLEDGE: 'Acknowledge Advisory Signal',
  DISMISS: 'Dismiss Advisory Card',
  APPROVE: 'Route to Approver for Binding Approval',
  REJECT: 'Route to Approver for Binding Rejection',
  ESCALATE: 'Route to Next Approval Tier',
};

export const DISMISSAL_QUALITY_REASON_LABELS: Record<
  DismissalQualityReason,
  string
> = {
  IRRELEVANT_ADVICE: 'Advice not relevant to this deal',
  MISSING_CONTEXT: 'Missing commercial context',
  STALE_DATA: 'Underlying quote or account data is stale',
  CONFLICTS_WITH_CUSTOMER_AGREEMENT: 'Conflicts with customer agreement',
  INACCURATE_ACTION: 'Recommended action is inaccurate',
};

export function approvedDecisionActionLabel(
  actionId: string | null | undefined,
): string {
  if (!actionId) {
    return 'Review Required';
  }
  return (
    APPROVED_DECISION_ACTION_LABELS[actionId.trim().toUpperCase()] ??
    'Review Required'
  );
}

export interface BusinessRuleResultView {
  verdict: string;
  requiredTier?: string | null;
  reasonCodes: string[];
}

export interface ModelAdviceView {
  recommendedActionId: string | null;
  approvedActionLabel: string;
  confidence?: number | null;
  modelId?: string | null;
  advisoryEvaluationId?: string | null;
  autoInvoked: false;
}

export interface AuthorizedCitationView {
  citationId: string;
  title: string;
  documentRef: string;
  excerpt?: string | null;
  url?: string | null;
}

export interface RevisionDiffEntry {
  field: string;
  previousValue: string | null;
  currentValue: string | null;
}

export interface DecisionReviewCardView {
  cardId: string;
  tenantId: string;
  subjectType: string;
  subjectId: string;
  subjectRevision: number;
  decisionQuestion: string;
  businessRuleResult: BusinessRuleResultView;
  modelAdvice: ModelAdviceView;
  permittedActions: DecisionInboxAction[];
  authorizedEvidence: AuthorizedCitationView[];
  redactedEvidenceCount: number;
  missingInformation: string[];
  alternatives: string[];
  revisionDiff: RevisionDiffEntry[];
  status: DecisionCardStatus;
  expiresAt: string;
  createdAt: string;
}

export interface SubmitDecisionInboxActionRequest {
  action: DecisionInboxAction;
  expectedSubjectRevision: number;
  idempotencyKey: string;
  dismissalReasonCode?: DismissalQualityReason | null;
  comment?: string | null;
}

export interface DecisionInboxActionResponse {
  dispositionId: string;
  cardId: string;
  subjectRevision: number;
  action: DecisionInboxAction;
  routedOwningService: string;
  commercialMutationCreated: boolean;
  approvalCreated: boolean;
  externalCommunicationSent: boolean;
  duplicateReplay: boolean;
  telemetryId?: string | null;
  dismissalReasonCode?: string | null;
  recordedAt: string;
}

export interface StaleRevisionConflictView {
  cardId: string;
  expectedSubjectRevision: number;
  currentSubjectRevision: number;
  revisionDiff: RevisionDiffEntry[];
  message: string;
}

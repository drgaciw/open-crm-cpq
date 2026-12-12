export { CPQ_APPROVALS_LIB } from './lib/approvals';
export { ApprovalService } from './lib/approval.service';
export { APPROVALS_ROUTES } from './lib/approvals.routes';
export { ApprovalsInboxComponent } from './lib/approvals-inbox/approvals-inbox.component';
export { DecisionInboxService } from './lib/decision-review-card/decision-inbox.service';
export { DecisionReviewCardComponent } from './lib/decision-review-card/decision-review-card.component';
export {
  APPROVED_DECISION_ACTION_LABELS,
  DISMISSAL_QUALITY_REASON_LABELS,
  approvedDecisionActionLabel,
} from './lib/decision-review-card/decision-inbox.models';
export type {
  AuthorizedCitationView,
  BusinessRuleResultView,
  DecisionCardStatus,
  DecisionInboxAction,
  DecisionInboxActionResponse,
  DecisionReviewCardView,
  DismissalQualityReason,
  ModelAdviceView,
  RevisionDiffEntry,
  StaleRevisionConflictView,
  SubmitDecisionInboxActionRequest,
} from './lib/decision-review-card/decision-inbox.models';
// MOCK_PENDING_APPROVALS stays in approvals.mock.ts (Vitest only).

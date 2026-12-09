export { CPQ_QUOTES_LIB } from './lib/quotes';
export { QuoteService } from './lib/quote.service';
export type { QuoteApprovalSubmitRequest } from './lib/quote.service';
export { QUOTES_ROUTES } from './lib/quotes.routes';
export { QuotesListComponent } from './lib/quotes-list/quotes-list.component';
export { QuotesCreateComponent } from './lib/quotes-create/quotes-create.component';
export { QuotesDetailComponent } from './lib/quotes-detail/quotes-detail.component';
export {
  QuoteWizardShellComponent,
  WIZARD_STAGES,
} from './lib/quote-wizard/quote-wizard-shell.component';
export type { WizardStageMeta } from './lib/quote-wizard/quote-wizard-shell.component';
export {
  parseEntryContext,
  parseQuoteIdParam,
} from './lib/quote-wizard/wizard-entry-context';
export type {
  WizardEntryContext,
  WizardEntrySource,
} from './lib/quote-wizard/wizard-entry-context';
export { QuoteWizardStateService } from './lib/quote-wizard/quote-wizard-state.service';
export {
  REFUSAL_PRECEDENCE,
  deriveWizardState,
  pickRefusal,
  refusalForConflict,
} from './lib/quote-wizard/wizard-state';
export type {
  WizardLineRef,
  WizardRefusal,
  WizardStage,
  WizardState,
} from './lib/quote-wizard/wizard-state';
export { WizardConfigureStageComponent } from './lib/quote-wizard/stages/configure/wizard-configure-stage.component';
export {
  WizardConfigureAdapter,
  buildBundleLineRequests,
  buildLineUpdateRequest,
  buildProductLineRequest,
  formatConfigureHttpError,
  isHttpConflictError,
} from './lib/quote-wizard/stages/configure/wizard-configure.adapter';
export { WizardPricingStageComponent } from './lib/quote-wizard/stages/pricing/wizard-pricing-stage.component';
export {
  WizardPricingAdapter,
  buildCommercialUpdateRequest,
  canAuthorCommercialTerms,
  canRecalculateQuote,
  classifyPricingError,
  evaluateStalePrice,
  evaluateSubmitEligibility,
  extractCommercialTerms,
  extractErrorCode,
  extractHttpStatus,
  formatPricingHttpError,
  isCommercialDraftDirty,
  isHttpConflict,
  toDateInputValue,
} from './lib/quote-wizard/stages/pricing/wizard-pricing.adapter';
export type {
  CommercialTermsDraft,
  PricingConflictInfo,
  PricingMutationFailure,
  PricingMutationKind,
  PricingMutationResult,
  PricingSubmitBlockReason,
  PricingSubmitEligibility,
  StalePriceEvaluation,
  StalePriceReason,
} from './lib/quote-wizard/stages/pricing/wizard-pricing.adapter';
export { WizardApprovalStageComponent } from './lib/quote-wizard/stages/approval/wizard-approval-stage.component';
export {
  WizardApprovalAdapter,
  classifyConflict,
  formatStageError,
  isConflictError,
} from './lib/quote-wizard/stages/approval/wizard-approval.adapter';
export type { WizardApprovalAction } from './lib/quote-wizard/stages/approval/wizard-approval.adapter';
export { WizardHandoffStageComponent } from './lib/quote-wizard/stages/handoff/wizard-handoff-stage.component';
export {
  DOWNSTREAM_CAPABILITY_LIMITS,
  deriveHandoffSummary,
  formatArtifactError,
  isArtifactConflictError,
} from './lib/quote-wizard/stages/handoff/wizard-capability-limits';
export type {
  ArtifactErrorInfo,
  CapabilityLimitItem,
  HandoffOutcomeKind,
  HandoffSummary,
  HandoffTone,
} from './lib/quote-wizard/stages/handoff/wizard-capability-limits';
export type {
  QuoteListItem,
  QuoteListStatus,
  QuoteListDealType,
} from './lib/quotes.model';
// MOCK_QUOTES / findMockQuote stay in quotes.mock.ts (Vitest only).

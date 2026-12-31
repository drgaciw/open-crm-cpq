export type AmendmentSignaturePolicy = 'CLICK_THROUGH' | 'NOT_REQUIRED';

export type AmendmentActionCode = 'ADD' | 'UPDATE' | 'REMOVE';

export type AmendmentBusinessCategory = 'UPSELL' | 'DOWNSELL' | 'CANCELLATION';

export type AmendmentQuantitySemantics = 'DELTA' | 'ABSOLUTE';

export type AmendmentDocumentStatus =
  | 'DRAFT'
  | 'IN_REVIEW'
  | 'APPROVED'
  | 'OUT_FOR_SIGNATURE'
  | 'ACCEPTED'
  | 'EXECUTED'
  | 'APPLIED'
  | 'PARTIALLY_APPLIED'
  | 'APPLY_BLOCKED'
  | 'REJECTED'
  | 'WITHDRAWN'
  | 'VOID';

export const ALLOWED_SIGNATURE_POLICIES: readonly {
  value: AmendmentSignaturePolicy;
  label: string;
}[] = [
  { value: 'CLICK_THROUGH', label: 'Click-through acceptance' },
  { value: 'NOT_REQUIRED', label: 'No signature required' },
];

export const OPEN_AMENDMENT_STATUSES: ReadonlySet<string> = new Set([
  'DRAFT',
  'IN_REVIEW',
  'APPROVED',
  'OUT_FOR_SIGNATURE',
  'ACCEPTED',
]);

export interface ApiPageInfo {
  page?: number;
  size?: number;
  totalElements?: number;
  totalPages?: number;
  hasNext?: boolean;
  hasPrevious?: boolean;
}

export interface ApiEnvelope<T> {
  success: boolean;
  data: T;
  message?: string | null;
  errorCode?: string | null;
  traceId?: string | null;
  pagination?: ApiPageInfo | null;
  pageInfo?: ApiPageInfo | null;
}

export interface AmendmentSummaryDto {
  id: string;
  contractId: string;
  provisionalNumber: string;
  amendmentSeq?: number | null;
  amendmentNumber?: string | null;
  documentKind?: string | null;
  status: AmendmentDocumentStatus | string;
  signaturePolicy?: AmendmentSignaturePolicy | string | null;
  actionDate?: string | null;
  contractEffectiveDate?: string | null;
  version?: number;
  currency?: string | null;
  tcvDelta?: string | number | null;
  arrDelta?: string | number | null;
}

export interface AmendmentListPage {
  content: AmendmentSummaryDto[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface AmendmentRevisionView {
  revisionNo: number;
  lifecycleChangeRevision: number;
  statusAtClose?: string | null;
  contentDigest?: string | null;
  inputsSnapshotRef?: string | null;
  targetQuoteId?: string | null;
}

export interface AmendmentLineView {
  changeLineRef: string;
  revisionNo: number;
  productExternalId?: string | null;
  pricebookVersion?: string | null;
  configurationHash?: string | null;
  policyDecisionId?: string | null;
  businessCategory?: string | null;
  sourceAcceptedLineUuid?: string | null;
  action?: AmendmentActionCode | string | null;
  startQty?: string | number | null;
  deltaQty?: string | number | null;
  endQty?: string | number | null;
  effectiveFrom?: string | null;
  effectiveTo?: string | null;
}

export interface AmendmentViewDto {
  id: string;
  contractId: string;
  provisionalNumber: string;
  amendmentSeq: number | null;
  amendmentNumber: string | null;
  status: AmendmentDocumentStatus | string;
  version: number;
  contentDigest: string | null;
  approvalRef: string | null;
  signatureEnvelopeRef: string | null;
  tcvDelta: string | number | null;
  arrDelta: string | number | null;
  oneTimeTotal: string | number | null;
  creditTotal: string | number | null;
  revisions: AmendmentRevisionView[];
  lines: AmendmentLineView[];
  documentKind?: string | null;
  signaturePolicy?: AmendmentSignaturePolicy | string | null;
  actionDate?: string | null;
  contractEffectiveDate?: string | null;
  currency?: string | null;
  intent?: string | null;
  trueUpSnapshotId?: string | null;
  trueUpSnapshotContentHash?: string | null;
}

export interface CreateAmendmentLineRequest {
  changeLineRef: string;
  action: AmendmentActionCode;
  category: AmendmentBusinessCategory;
  targetType: 'SUBSCRIPTION';
  targetSubscriptionId: string;
  sourceAcceptedLineUuid: string | null;
  semantics: AmendmentQuantitySemantics;
  startQty: string;
  deltaQty: string;
  endQty: string;
  effectiveFrom: string;
  effectiveTo: string | null;
  chargeType: 'RECURRING';
  priceAsOf: 'EFFECTIVE_DATE';
  policySlot: 'AMENDMENT';
  applicationUnitNo: number;
  observedCommercialRevision: number;
}

export interface CreateAmendmentRequest {
  lifecycleChangeId: string;
  lifecycleChangeRevision: number;
  targetQuoteId: string;
  inputsSnapshotRef: string;
  signaturePolicy: AmendmentSignaturePolicy;
  actionDate: string;
  contractEffectiveDate: string;
  backdatingReasonCode: string | null;
  currency: string;
  lines: CreateAmendmentLineRequest[];
  intent: 'AMEND';
  trueUpSnapshotId?: string | null;
  trueUpSnapshotContentHash?: string | null;
}

export interface CreateLifecycleChangeLineRequest {
  actionCode: AmendmentActionCode;
  quantitySemantics: AmendmentQuantitySemantics;
  targetSubscriptionId: string | null;
  sourceAcceptedLineUuid: string | null;
  observedCommercialRevision: number | null;
  startQty: string;
  deltaQty: string;
  endQty: string;
  effectiveFrom: string;
  effectiveTo: string | null;
  productExternalId: string;
}

export interface CreateLifecycleChangeRequest {
  intent: 'AMEND';
  initiationTrigger: string;
  requestIdentifier?: string | null;
  actionDate: string;
  contractEffectiveDate: string;
  contractId: string;
  currencyCode: string;
  outputMode?: 'QUOTE' | 'AMENDMENT_DOCUMENT';
  lines: CreateLifecycleChangeLineRequest[];
}

export interface LifecycleChangeLineResponseDto {
  lineId: string;
  lineNo: number;
  actionCode: string;
  quantitySemantics: string;
  observedCommercialRevision?: number | null;
  startQty: string;
  deltaQty: string;
  endQty: string;
  effectiveFrom: string;
  effectiveTo?: string | null;
  targetSubscriptionId?: string | null;
  productExternalId?: string | null;
}

export interface LifecycleChangeResponseDto {
  id: string;
  intent: string;
  initiationTrigger: string;
  status: string;
  revision: number;
  version: number;
  actionDate: string;
  contractEffectiveDate: string;
  contractId: string;
  currencyCode: string;
  outputMode: string;
  createdBy?: string | null;
  lines: LifecycleChangeLineResponseDto[];
}

export interface AmendmentApiError {
  status: number;
  errorCode: string | null;
  message: string;
}

/**
 * Router navigation state key set by Start Amendment after a successful create, so the detail page can move
 * keyboard focus to its heading on that arrival only (not on deep links, reloads or history traversal).
 */
export const AMENDMENT_CREATED_NAV_STATE = 'amendmentCreated';

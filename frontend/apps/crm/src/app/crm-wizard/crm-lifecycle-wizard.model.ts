export type CrmLifecycleStage =
  | 'SUSPECT'
  | 'PROSPECT'
  | 'LEAD'
  | 'QUALIFIED_CONTACT'
  | 'OPPORTUNITY';

export const CRM_LIFECYCLE_STAGES: readonly CrmLifecycleStage[] = [
  'SUSPECT',
  'PROSPECT',
  'LEAD',
  'QUALIFIED_CONTACT',
  'OPPORTUNITY',
];

export const CRM_STAGE_LABELS: Record<CrmLifecycleStage, string> = {
  SUSPECT: 'Suspect',
  PROSPECT: 'Prospect',
  LEAD: 'Lead',
  QUALIFIED_CONTACT: 'Contact & Account',
  OPPORTUNITY: 'Opportunity',
};

export type CrmWizardRefusalCode =
  | 'IDENTITY_SUPPRESSED'
  | 'MISSING_CONTACT_EMAIL'
  | 'MISSING_ORGANIZATION'
  | 'LEAD_NOT_QUALIFIED'
  | 'INVALID_CONTEXT';

export interface CrmWizardContext {
  organizationId?: string | number;
  organizationName?: string;
  contactId?: string | number;
  contactEmail?: string;
  leadId?: string | number;
  leadStatus?: string;
  dealId?: string | number;
  dealStage?: string;
  consentVerified?: boolean;
  suppressed?: boolean;
}

export interface CrmWizardRefusal {
  readonly code: CrmWizardRefusalCode;
  readonly message: string;
}

export interface CrmWizardDeepLink {
  readonly label: string;
  readonly route: string;
  readonly icon: string;
}

export interface CrmWizardDerivedState {
  readonly stage: CrmLifecycleStage;
  readonly stageLabel: string;
  readonly completedStages: readonly CrmLifecycleStage[];
  readonly canAdvance: boolean;
  readonly nextStage: CrmLifecycleStage | null;
  readonly nextStageLabel: string | null;
  readonly refusals: readonly CrmWizardRefusal[];
  readonly deepLinks: readonly CrmWizardDeepLink[];
}

export const CRM_WIZARD_DEEP_LINKS: readonly CrmWizardDeepLink[] = [
  { label: 'Accounts', route: '/organizations', icon: 'business' },
  { label: 'Contacts', route: '/contacts', icon: 'people' },
  { label: 'Leads', route: '/leads', icon: 'leaderboard' },
  { label: 'Open Opportunities', route: '/deals', icon: 'handshake' },
  { label: 'Launch Quote Wizard', route: '/quotes/wizard', icon: 'request_quote' },
];

const QUALIFIED_LEAD_STATUSES = new Set(['QUALIFIED', 'CONVERTED']);

function hasText(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}

function isMalformedId(value: unknown): boolean {
  if (value === undefined || value === null || value === '') {
    return false;
  }
  if (typeof value === 'number') {
    return !Number.isFinite(value) || value <= 0;
  }
  if (typeof value === 'string') {
    return value.trim().length === 0;
  }
  return true;
}

function hasValidId(value: unknown): boolean {
  if (typeof value === 'number') {
    return Number.isFinite(value) && value > 0;
  }
  return hasText(value);
}

function hasValidEmail(value: unknown): boolean {
  if (!hasText(value)) {
    return false;
  }
  const trimmed = value.trim();
  const atIndex = trimmed.indexOf('@');
  return (
    atIndex > 0 &&
    atIndex < trimmed.length - 1 &&
    !trimmed.includes(' ')
  );
}

function isQualifiedLeadStatus(status: unknown): boolean {
  return hasText(status) && QUALIFIED_LEAD_STATUSES.has(status.trim().toUpperCase());
}

/**
 * Pure CRM lifecycle stage-derivation state machine (`DRG-684` / `[UI-CRM-01]`).
 * Derives stage, completed stages, next stage, and fail-closed refusals strictly from context.
 */
export function deriveCrmLifecycleState(
  ctx: CrmWizardContext | null | undefined,
): CrmWizardDerivedState {
  if (!ctx || typeof ctx !== 'object' || Array.isArray(ctx)) {
    return {
      stage: 'SUSPECT',
      stageLabel: CRM_STAGE_LABELS.SUSPECT,
      completedStages: [],
      canAdvance: false,
      nextStage: 'PROSPECT',
      nextStageLabel: CRM_STAGE_LABELS.PROSPECT,
      refusals: [
        {
          code: 'INVALID_CONTEXT',
          message:
            'Provide valid organization or contact context to start the CRM lifecycle.',
        },
      ],
      deepLinks: CRM_WIZARD_DEEP_LINKS,
    };
  }

  const refusals: CrmWizardRefusal[] = [];

  if (
    isMalformedId(ctx.organizationId) ||
    isMalformedId(ctx.contactId) ||
    isMalformedId(ctx.leadId) ||
    isMalformedId(ctx.dealId)
  ) {
    refusals.push({
      code: 'INVALID_CONTEXT',
      message: 'One or more record identifiers are malformed.',
    });
  }

  if (ctx.suppressed === true) {
    refusals.push({
      code: 'IDENTITY_SUPPRESSED',
      message:
        'Identity is suppressed and cannot advance through the CRM lifecycle.',
    });
  }

  const hasOrg = hasValidId(ctx.organizationId) || hasText(ctx.organizationName);
  const hasContact = hasValidId(ctx.contactId) || hasValidEmail(ctx.contactEmail);
  const hasLead = hasValidId(ctx.leadId) || hasText(ctx.leadStatus);
  const leadQualified = isQualifiedLeadStatus(ctx.leadStatus);
  const hasOpportunity = hasValidId(ctx.dealId) || hasText(ctx.dealStage);

  let stage: CrmLifecycleStage;
  let completedStages: readonly CrmLifecycleStage[];
  let nextStage: CrmLifecycleStage | null;

  if (hasOpportunity) {
    stage = 'OPPORTUNITY';
    completedStages = ['SUSPECT', 'PROSPECT', 'LEAD', 'QUALIFIED_CONTACT'];
    nextStage = null;
  } else if (
    (hasValidId(ctx.contactId) && hasValidId(ctx.organizationId)) ||
    (leadQualified && hasContact && hasOrg)
  ) {
    stage = 'QUALIFIED_CONTACT';
    completedStages = ['SUSPECT', 'PROSPECT', 'LEAD'];
    nextStage = 'OPPORTUNITY';
    if (!hasOrg) {
      refusals.push({
        code: 'MISSING_ORGANIZATION',
        message: 'An account or organization is required to create an Opportunity.',
      });
    }
    if (!hasContact) {
      refusals.push({
        code: 'MISSING_CONTACT_EMAIL',
        message: 'A contact email or contact record is required to create an Opportunity.',
      });
    }
  } else if (hasLead) {
    stage = 'LEAD';
    completedStages = ['SUSPECT', 'PROSPECT'];
    nextStage = 'QUALIFIED_CONTACT';
    if (!leadQualified) {
      refusals.push({
        code: 'LEAD_NOT_QUALIFIED',
        message:
          'Qualify the lead before converting to a Contact, Account, and Opportunity.',
      });
    }
    if (!hasOrg) {
      refusals.push({
        code: 'MISSING_ORGANIZATION',
        message: 'Add an organization name or account ID before qualifying the lead.',
      });
    }
    if (!hasContact) {
      refusals.push({
        code: 'MISSING_CONTACT_EMAIL',
        message: 'Add a valid contact email before qualifying the lead.',
      });
    }
  } else if (hasOrg || hasContact) {
    stage = 'PROSPECT';
    completedStages = ['SUSPECT'];
    nextStage = 'LEAD';
    if (!hasContact) {
      refusals.push({
        code: 'MISSING_CONTACT_EMAIL',
        message: 'Add a valid contact email to promote this prospect to a Lead.',
      });
    }
    if (!hasOrg) {
      refusals.push({
        code: 'MISSING_ORGANIZATION',
        message: 'Add an organization name or account ID to promote this prospect to a Lead.',
      });
    }
  } else {
    stage = 'SUSPECT';
    completedStages = [];
    nextStage = 'PROSPECT';
    refusals.push({
      code: 'MISSING_ORGANIZATION',
      message: 'Enter an organization name or account ID to identify the prospect.',
    });
    refusals.push({
      code: 'MISSING_CONTACT_EMAIL',
      message: 'Enter a valid contact email to identify the prospect.',
    });
  }

  return {
    stage,
    stageLabel: CRM_STAGE_LABELS[stage],
    completedStages,
    canAdvance: nextStage !== null && refusals.length === 0,
    nextStage,
    nextStageLabel: nextStage ? CRM_STAGE_LABELS[nextStage] : null,
    refusals,
    deepLinks: CRM_WIZARD_DEEP_LINKS,
  };
}

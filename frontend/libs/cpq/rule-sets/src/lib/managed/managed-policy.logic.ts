import type { PricingLineRequest } from '@frontend/shared-models';
import type {
  ClassifiedAction,
  ConditionField,
  ConditionOperator,
  ManagedCompareResponse,
  ManagedContextDraft,
  ManagedEndpointAction,
  ManagedPricingContext,
  PolicyCondition,
  PolicyDecision,
  PolicyDefinition,
  PolicyStatus,
  PolicyTier,
  TierAction,
} from './managed-policy.models';

export const DIRTY_REVISION_BLOCKER = 'Save a new draft before this action. Saved revisions are immutable.';
export const SUBMIT_COMPARE_BLOCKER = 'Compare this draft successfully before submitting.';
export const PUBLISH_COMPARE_BLOCKER = 'Compare this revision successfully before publishing.';
export const PUBLISH_LIVE_BLOCKER = 'Live pricing is off for this tenant, so publish is blocked.';

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

const ACTION_LABELS: Record<ManagedEndpointAction, string> = {
  submit: 'Submit for review',
  approve: 'Approve',
  publish: 'Publish',
  compare: 'Compare with published',
};

const TIER_ACTIONS: readonly TierAction[] = [
  'PERCENT_OFF',
  'FIXED_OFF',
  'OVERRIDE',
  'SURCHARGE',
  'GRADUATED',
];

const CONDITION_FIELDS: readonly ConditionField[] = ['PRODUCT', 'REGION', 'SEGMENT', 'DEAL_TYPE'];

export function namedSeatPolicyTemplate(effectiveDate: string): PolicyDefinition {
  return {
    key: 'named-seat',
    name: 'Named seat volume',
    effectiveDate,
    expirationDate: null,
    region: null,
    segment: null,
    dealType: null,
    rules: [
      {
        key: 'named-seat-volume',
        name: 'Named seat volume discount',
        priority: 100,
        explanationCode: 'DISC_VOLUME_NAMED_SEAT',
        lineItemType: 'SAAS_SEAT_NAMED',
        minimumMonths: 12,
        conflictPolicy: 'EXCLUSIVE',
        floor: null,
        ceiling: null,
        condition: null,
        tiers: [
          { minimumQuantity: 100, action: 'PERCENT_OFF', value: 7 },
          { minimumQuantity: 500, action: 'PERCENT_OFF', value: 12 },
          { minimumQuantity: 1000, action: 'PERCENT_OFF', value: 18 },
        ],
      },
    ],
  };
}

export function describePolicy(definition: PolicyDefinition): string {
  const end = definition.expirationDate?.trim()
    ? `ends on ${definition.expirationDate.trim()} (exclusive)`
    : 'does not expire';
  const header = [
    `${definition.name} (${definition.key}) starts on ${definition.effectiveDate} (inclusive) and ${end}.`,
    `It applies to ${scopePhrase('region', definition.region, 'any region')}, ${scopePhrase('segment', definition.segment, 'any segment')}, and ${scopePhrase('deal type', definition.dealType, 'any deal type')}.`,
    'Decisions run with the largest priority first.',
  ].join(' ');

  const decisions = definition.rules
    .map((rule, index) => ({ rule, index }))
    .sort((left, right) => right.rule.priority - left.rule.priority || left.index - right.index)
    .map(({ rule }) => describeDecision(rule));

  return [header, ...decisions].join('\n\n');
}

export function definitionBlockers(definition: PolicyDefinition): string[] {
  const blockers: string[] = [];
  if (!definition.key.trim()) {
    blockers.push('Policy key is required.');
  }
  if (!definition.name.trim()) {
    blockers.push('Policy name is required.');
  }
  if (!isIsoDate(definition.effectiveDate)) {
    blockers.push('Effective date must be an ISO local date (YYYY-MM-DD).');
  }
  const expiration = definition.expirationDate?.trim() ?? '';
  if (expiration && !isIsoDate(expiration)) {
    blockers.push('Expiration date must be an ISO local date (YYYY-MM-DD).');
  }
  if (expiration && isIsoDate(definition.effectiveDate) && isIsoDate(expiration) && expiration <= definition.effectiveDate) {
    blockers.push('Expiration date must be after the effective date. The end date is exclusive.');
  }
  if (definition.rules.length === 0) {
    blockers.push('Add at least one decision.');
  }

  const seenKeys = new Set<string>();
  for (const rule of definition.rules) {
    blockers.push(...decisionBlockers(rule, seenKeys));
  }
  return blockers;
}

export function classifyAction(
  action: ManagedEndpointAction,
  actions: readonly string[] | null | undefined,
  blocker: string | null,
): ClassifiedAction {
  if (!actions?.includes(action)) {
    return {
      availability: 'disabled',
      reason: `${ACTION_LABELS[action]} is not available for this revision.`,
    };
  }
  if (blocker) {
    return { availability: 'blocked', reason: blocker };
  }
  return { availability: 'ready', reason: null };
}

export function comparisonIsFresh(response: ManagedCompareResponse | null): boolean {
  if (!response || response.results.length === 0) {
    return false;
  }
  return response.results.every(
    (row) => !row.error && row.baseline?.success === true && row.candidate?.success === true
      && Number.isFinite(row.delta) && !!row.currency,
  );
}

export function blankContextDraft(): ManagedContextDraft {
  return {
    customerExternalId: '',
    quoteExternalId: '',
    region: '',
    currency: 'USD',
    durationInMonths: 12,
    pricingDate: '',
    termStartDate: '',
    subscriptionType: 'NEW',
    segment: '',
    dealType: '',
    lines: [
      {
        productExternalId: '',
        lineItemType: 'SAAS_SEAT_NAMED',
        quantity: 1,
        listPriceOverride: null,
      },
    ],
  };
}

export function compareContextBlockers(drafts: readonly ManagedContextDraft[]): string[] {
  if (drafts.length === 0) {
    return ['Add at least one pricing context.'];
  }
  const blockers: string[] = [];
  drafts.forEach((draft, index) => {
    const label = `Pricing context ${index + 1}`;
    if (!draft.customerExternalId.trim()) {
      blockers.push(`${label} needs a customer.`);
    }
    if (draft.lines.length === 0) {
      blockers.push(`${label} needs a line.`);
    }
    draft.lines.forEach((line, lineIndex) => {
      const lineLabel = `${label} line ${lineIndex + 1}`;
      if (!line.productExternalId.trim()) {
        blockers.push(`${label} needs a product on line ${lineIndex + 1}.`);
      }
      if (line.quantity == null || !Number.isInteger(line.quantity) || line.quantity < 1) {
        blockers.push(`${lineLabel} quantity must be an integer of at least 1.`);
      }
    });
  });
  return blockers;
}

export function endpointBlocker(input: {
  action: ManagedEndpointAction;
  dirty: boolean;
  fresh: boolean;
  liveEnabled: boolean | null;
  contextIssues: readonly string[];
}): string | null {
  if (input.dirty) {
    return DIRTY_REVISION_BLOCKER;
  }
  switch (input.action) {
    case 'approve':
      return null;
    case 'compare':
      return input.contextIssues[0] ?? null;
    case 'submit':
      return input.fresh ? null : SUBMIT_COMPARE_BLOCKER;
    case 'publish':
      if (!input.fresh) {
        return PUBLISH_COMPARE_BLOCKER;
      }
      return input.liveEnabled ? null : PUBLISH_LIVE_BLOCKER;
    default:
      return unexpectedAction(input.action);
  }
}

export function rollbackState(status: PolicyStatus | null): ClassifiedAction {
  if (!status) {
    return { availability: 'disabled', reason: 'Select a saved revision to clone.' };
  }
  if (status !== 'PUBLISHED' && status !== 'SUPERSEDED') {
    return {
      availability: 'disabled',
      reason: 'Rollback clones a published or superseded snapshot.',
    };
  }
  return { availability: 'ready', reason: null };
}

function unexpectedAction(action: never): string {
  return `Unexpected action ${String(action)}.`;
}

export function toCompareContexts(drafts: readonly ManagedContextDraft[]): ManagedPricingContext[] {
  return drafts.map((draft) => {
    const context: ManagedPricingContext = {
      customerExternalId: draft.customerExternalId.trim(),
      lineItems: draft.lines.map((line) => {
        const item: PricingLineRequest = { productExternalId: line.productExternalId.trim() };
        const lineItemType = blankToUndefined(line.lineItemType);
        if (lineItemType) {
          item.lineItemType = lineItemType;
        }
        if (line.quantity != null) {
          item.quantity = line.quantity;
        }
        if (line.listPriceOverride != null) {
          item.listPriceOverride = line.listPriceOverride;
        }
        return item;
      }),
    };
    assignText(context, 'quoteExternalId', draft.quoteExternalId);
    assignText(context, 'region', draft.region);
    assignText(context, 'currency', draft.currency);
    if (draft.durationInMonths != null) {
      context.durationInMonths = draft.durationInMonths;
    }
    assignText(context, 'pricingDate', draft.pricingDate);
    assignText(context, 'termStartDate', draft.termStartDate);
    assignText(context, 'subscriptionType', draft.subscriptionType);
    const metadata: Record<string, string> = {};
    const dealType = blankToUndefined(draft.dealType);
    const segment = blankToUndefined(draft.segment);
    if (dealType) {
      metadata['dealType'] = dealType;
    }
    if (segment) {
      metadata['segment'] = segment;
    }
    if (Object.keys(metadata).length > 0) {
      context.metadata = metadata;
    }
    return context;
  });
}

function describeDecision(rule: PolicyDecision): string {
  const condition = rule.condition
    ? describeCondition(rule.condition)
    : 'There is no extra condition.';
  const tiers = rule.tiers.map((tier) => describeTier(tier)).join(' ');
  const stacking =
    rule.conflictPolicy === 'STACK'
      ? 'This decision stacks with other stacking decisions.'
      : 'Matching decisions do not stack; this decision is exclusive.';
  return [
    `${rule.name}, priority ${rule.priority}, explanation ${rule.explanationCode}, applies to line type ${rule.lineItemType} when the term is at least ${rule.minimumMonths} months.`,
    condition,
    tiers,
    stacking,
    floorCeiling('floor', rule.floor),
    floorCeiling('ceiling', rule.ceiling),
  ].join(' ');
}

function describeTier(tier: PolicyTier): string {
  const units = tier.minimumQuantity === 1 ? 'unit' : 'units';
  const from = `From ${tier.minimumQuantity} ${units}`;
  switch (tier.action) {
    case 'PERCENT_OFF':
      return `${from}, ${tier.value}% off.`;
    case 'FIXED_OFF':
      return `${from}, ${tier.value} off per unit.`;
    case 'OVERRIDE':
      return `${from}, the unit price is overridden to ${tier.value}.`;
    case 'SURCHARGE':
      return `${from}, a surcharge of ${tier.value} per unit is added.`;
    case 'GRADUATED':
      return `${from}, the marginal unit price is ${tier.value}.`;
    default:
      return unexpectedTier(tier.action);
  }
}

function unexpectedTier(action: never): string {
  return `Unexpected tier action ${String(action)}.`;
}

function describeCondition(condition: PolicyCondition): string {
  switch (condition.operator) {
    case 'EQ':
      return `${fieldLabel(condition.field)} is ${condition.value?.trim() ?? ''}`.trim();
    case 'ALL':
      return `all of the following: ${joinChildren(condition)}`;
    case 'ANY':
      return `any of the following: ${joinChildren(condition)}`;
    default:
      return unexpectedOperator(condition.operator);
  }
}

function unexpectedOperator(operator: never): string {
  return `Unexpected condition ${String(operator)}.`;
}

function joinChildren(condition: PolicyCondition): string {
  return (condition.children ?? []).map((child) => describeCondition(child)).join('; ');
}

function fieldLabel(field: ConditionField | null | undefined): string {
  switch (field) {
    case 'PRODUCT':
      return 'product';
    case 'REGION':
      return 'region';
    case 'SEGMENT':
      return 'segment';
    case 'DEAL_TYPE':
      return 'deal type';
    case null:
    case undefined:
      return 'field';
    default:
      return unexpectedField(field);
  }
}

function unexpectedField(field: never): string {
  return String(field);
}

function floorCeiling(kind: 'floor' | 'ceiling', value: number | null | undefined): string {
  if (value == null) {
    return kind === 'floor' ? 'There is no unit price floor.' : 'There is no unit price ceiling.';
  }
  return kind === 'floor' ? `The unit price floor is ${value}.` : `The unit price ceiling is ${value}.`;
}

function scopePhrase(label: string, value: string | null | undefined, wildcard: string): string {
  const trimmed = value?.trim();
  return trimmed ? `${label} ${trimmed}` : wildcard;
}

function decisionBlockers(rule: PolicyDecision, seenKeys: Set<string>): string[] {
  const blockers: string[] = [];
  if (!rule.key.trim()) {
    blockers.push('Decision key is required.');
  } else if (seenKeys.has(rule.key.trim())) {
    blockers.push('Decision keys must be unique.');
  } else {
    seenKeys.add(rule.key.trim());
  }
  if (!rule.name.trim()) {
    blockers.push('Decision name is required.');
  }
  if (!rule.explanationCode.trim()) {
    blockers.push('Explanation code is required.');
  }
  if (!rule.lineItemType.trim()) {
    blockers.push('Line item type is required.');
  }
  if (!Number.isInteger(rule.priority)) {
    blockers.push('Priority must be an integer.');
  }
  if (!Number.isInteger(rule.minimumMonths) || rule.minimumMonths < 0) {
    blockers.push('Minimum months must be an integer of at least 0.');
  }
  if (rule.conflictPolicy !== 'EXCLUSIVE' && rule.conflictPolicy !== 'STACK') {
    blockers.push('Conflict policy must be exclusive or stack.');
  }
  if (rule.tiers.length === 0) {
    blockers.push('Add at least one tier.');
  }
  for (const tier of rule.tiers) {
    if (!Number.isInteger(tier.minimumQuantity) || tier.minimumQuantity < 0) {
      blockers.push('Tier quantity must be an integer of at least 0.');
    }
    if (!TIER_ACTIONS.includes(tier.action)) {
      blockers.push('Tier action must be percent off, fixed off, override, surcharge, or graduated.');
    }
    if (typeof tier.value !== 'number' || !Number.isFinite(tier.value)) {
      blockers.push('Tier value must be a number.');
    }
  }
  if (rule.condition) {
    blockers.push(...conditionBlockers(rule.condition));
  }
  return blockers;
}

function conditionBlockers(condition: PolicyCondition): string[] {
  switch (condition.operator) {
    case 'EQ':
      return eqBlockers(condition);
    case 'ALL':
    case 'ANY':
      return groupBlockers(condition);
    default:
      unexpectedOperator(condition.operator);
      return ['Condition operator must be all, any, or equals.'];
  }
}

function eqBlockers(condition: PolicyCondition): string[] {
  const blockers: string[] = [];
  if (!condition.field || !CONDITION_FIELDS.includes(condition.field)) {
    blockers.push('A comparison condition needs a field.');
  }
  if (!condition.value?.trim()) {
    blockers.push('A comparison condition needs a value.');
  }
  return blockers;
}

function groupBlockers(condition: PolicyCondition): string[] {
  const children = condition.children ?? [];
  if (children.length === 0) {
    return ['A group needs at least one nested condition.'];
  }
  return children.flatMap((child) => conditionBlockers(child));
}

function isIsoDate(value: string): boolean {
  const match = ISO_DATE.exec(value.trim());
  if (!match) {
    return false;
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const date = new Date(Date.UTC(year, month - 1, day));
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

function blankToUndefined(value: string): string | undefined {
  const trimmed = value.trim();
  return trimmed ? trimmed : undefined;
}

function assignText(
  context: ManagedPricingContext,
  key: 'quoteExternalId' | 'region' | 'currency' | 'pricingDate' | 'termStartDate' | 'subscriptionType',
  value: string,
): void {
  const text = blankToUndefined(value);
  if (text) {
    context[key] = text;
  }
}

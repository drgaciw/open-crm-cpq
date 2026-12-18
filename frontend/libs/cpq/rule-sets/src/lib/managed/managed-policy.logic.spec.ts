import {
  DIRTY_REVISION_BLOCKER,
  PUBLISH_LIVE_BLOCKER,
  SUBMIT_COMPARE_BLOCKER,
  blankContextDraft,
  classifyAction,
  compareContextBlockers,
  comparisonIsFresh,
  definitionBlockers,
  describePolicy,
  endpointBlocker,
  namedSeatPolicyTemplate,
  rollbackState,
  toCompareContexts,
} from './managed-policy.logic';
import type { ManagedCompareResponse, PolicyDefinition } from './managed-policy.models';

describe('namedSeatPolicyTemplate', () => {
  it('builds the named-seat volume example from the managed contract', () => {
    const policy = namedSeatPolicyTemplate('2026-01-01');
    expect(policy.effectiveDate).toBe('2026-01-01');
    expect(policy.region).toBeNull();
    expect(policy.segment).toBeNull();
    expect(policy.dealType).toBeNull();
    expect(policy.rules).toHaveLength(1);
    const rule = policy.rules[0];
    expect(rule?.lineItemType).toBe('SAAS_SEAT_NAMED');
    expect(rule?.minimumMonths).toBe(12);
    expect(rule?.explanationCode).toBe('DISC_VOLUME_NAMED_SEAT');
    expect(rule?.conflictPolicy).toBe('EXCLUSIVE');
    expect(rule?.tiers).toEqual([
      { minimumQuantity: 100, action: 'PERCENT_OFF', value: 7 },
      { minimumQuantity: 500, action: 'PERCENT_OFF', value: 12 },
      { minimumQuantity: 1000, action: 'PERCENT_OFF', value: 18 },
    ]);
  });
});

describe('describePolicy', () => {
  it('reads the named-seat template in percentage points, with inclusive start and wildcards', () => {
    const text = describePolicy(namedSeatPolicyTemplate('2026-01-01'));

    expect(text).toContain('starts on 2026-01-01 (inclusive)');
    expect(text).toContain('does not expire');
    expect(text).toContain('any region');
    expect(text).toContain('any segment');
    expect(text).toContain('any deal type');
    expect(text).toContain('largest priority first');
    expect(text).toContain('SAAS_SEAT_NAMED');
    expect(text).toContain('at least 12 months');
    expect(text).toContain('DISC_VOLUME_NAMED_SEAT');
    expect(text).toContain('From 100 units, 7% off.');
    expect(text).toContain('From 500 units, 12% off.');
    expect(text).toContain('From 1000 units, 18% off.');
    expect(text).not.toContain('0.12');
    expect(text).toContain('this decision is exclusive');
    expect(text).toContain('There is no unit price floor.');
    expect(text).toContain('There is no unit price ceiling.');
    expect(text.toLowerCase()).not.toContain('drl');
    expect(text.toLowerCase()).not.toContain('drools');
  });

  it('names an exclusive end date and a concrete scope', () => {
    const policy = namedSeatPolicyTemplate('2026-01-01');
    policy.expirationDate = '2027-01-01';
    policy.region = 'NA';
    policy.segment = 'ENT';
    policy.dealType = 'NEW';

    const text = describePolicy(policy);

    expect(text).toContain('ends on 2027-01-01 (exclusive)');
    expect(text).toContain('region NA');
    expect(text).toContain('segment ENT');
    expect(text).toContain('deal type NEW');
    expect(text).not.toContain('any region');
  });

  it('describes stack, floor, ceiling, and every tier action in unit terms', () => {
    const policy: PolicyDefinition = {
      key: 'mix',
      name: 'Mixed actions',
      effectiveDate: '2026-06-01',
      expirationDate: null,
      region: null,
      segment: null,
      dealType: null,
      rules: [
        {
          key: 'mix-rule',
          name: 'Mixed',
          priority: 10,
          explanationCode: 'MIXED',
          lineItemType: 'SAAS_SEAT_NAMED',
          minimumMonths: 1,
          conflictPolicy: 'STACK',
          floor: 10,
          ceiling: 40,
          condition: null,
          tiers: [
            { minimumQuantity: 1, action: 'FIXED_OFF', value: 3 },
            { minimumQuantity: 2, action: 'OVERRIDE', value: 9 },
            { minimumQuantity: 3, action: 'SURCHARGE', value: 2 },
            { minimumQuantity: 4, action: 'GRADUATED', value: 4 },
          ],
        },
      ],
    };

    const text = describePolicy(policy);

    expect(text).toContain('This decision stacks with other stacking decisions.');
    expect(text).toContain('The unit price floor is 10.');
    expect(text).toContain('The unit price ceiling is 40.');
    expect(text).toContain('From 1 unit, 3 off per unit.');
    expect(text).toContain('From 2 units, the unit price is overridden to 9.');
    expect(text).toContain('From 3 units, a surcharge of 2 per unit is added.');
    expect(text).toContain('From 4 units, the marginal unit price is 4.');
  });

  it('narrates nested all and any conditions and lists the higher priority first', () => {
    const policy = namedSeatPolicyTemplate('2026-01-01');
    const volume = policy.rules[0];
    if (!volume) {
      throw new Error('template missing decision');
    }
    volume.condition = {
      operator: 'ALL',
      field: null,
      value: null,
      children: [
        { operator: 'EQ', field: 'PRODUCT', value: 'SEAT', children: null },
        {
          operator: 'ANY',
          field: null,
          value: null,
          children: [
            { operator: 'EQ', field: 'REGION', value: 'NA', children: null },
            { operator: 'EQ', field: 'SEGMENT', value: 'ENT', children: null },
          ],
        },
      ],
    };
    policy.rules = [
      volume,
      {
        ...volume,
        key: 'later-but-higher',
        name: 'Higher priority',
        priority: 500,
        condition: { operator: 'EQ', field: 'DEAL_TYPE', value: 'NEW', children: null },
      },
    ];

    const text = describePolicy(policy);
    const higher = text.indexOf('Higher priority');
    const volumeAt = text.indexOf('Named seat volume discount');

    expect(higher).toBeGreaterThan(-1);
    expect(volumeAt).toBeGreaterThan(higher);
    expect(text).toContain(
      'all of the following: product is SEAT; any of the following: region is NA; segment is ENT',
    );
    expect(text).toContain('deal type is NEW');
  });
});

describe('definitionBlockers', () => {
  it('accepts the named-seat template', () => {
    expect(definitionBlockers(namedSeatPolicyTemplate('2026-01-01'))).toEqual([]);
  });

  it('blocks a missing key, an exclusive end that is not later, and an empty group', () => {
    const policy = namedSeatPolicyTemplate('2026-01-01');
    policy.key = ' ';
    policy.expirationDate = '2026-01-01';
    policy.rules[0]!.condition = {
      operator: 'ALL',
      field: null,
      value: null,
      children: [],
    };

    const blockers = definitionBlockers(policy);

    expect(blockers).toContain('Policy key is required.');
    expect(blockers).toContain(
      'Expiration date must be after the effective date. The end date is exclusive.',
    );
    expect(blockers).toContain('A group needs at least one nested condition.');
  });

  it('blocks a comparison that has no field or value', () => {
    const policy = namedSeatPolicyTemplate('2026-01-01');
    policy.rules[0]!.condition = {
      operator: 'EQ',
      field: null,
      value: ' ',
      children: null,
    };

    expect(definitionBlockers(policy)).toEqual([
      'A comparison condition needs a field.',
      'A comparison condition needs a value.',
    ]);
  });
});

describe('classifyAction', () => {
  it('marks an action the revision did not grant as unavailable, not blocked', () => {
    expect(classifyAction('submit', ['approve'], 'Compare this draft successfully before submitting.')).toEqual({
      availability: 'disabled',
      reason: 'Submit for review is not available for this revision.',
    });
  });

  it('marks a granted action with a precondition as blocked', () => {
    expect(classifyAction('publish', ['publish'], 'Live pricing is off for this tenant, so publish is blocked.')).toEqual({
      availability: 'blocked',
      reason: 'Live pricing is off for this tenant, so publish is blocked.',
    });
  });

  it('marks a granted action with no precondition as ready', () => {
    expect(classifyAction('approve', ['approve'], null)).toEqual({
      availability: 'ready',
      reason: null,
    });
  });
});

describe('comparisonIsFresh', () => {
  it('requires every context result to succeed', () => {
    const fresh: ManagedCompareResponse = {
      results: [{ currency: 'USD', delta: -2, baseline: { success: true }, candidate: { success: true } }],
      totals: { USD: -2 },
      liveEnabled: true,
    };
    const failed: ManagedCompareResponse = {
      results: [{ currency: 'USD', error: 'No published policy' }],
      totals: {},
      liveEnabled: false,
    };

    expect(comparisonIsFresh(fresh)).toBe(true);
    expect(comparisonIsFresh({ ...fresh, results: [{ currency: 'USD' }] })).toBe(false);
    expect(comparisonIsFresh({ ...fresh, results: [{ ...fresh.results[0], candidate: { success: false } }] })).toBe(false);
    expect(comparisonIsFresh(failed)).toBe(false);
    expect(comparisonIsFresh(null)).toBe(false);
    expect(comparisonIsFresh({ results: [], totals: {}, liveEnabled: false })).toBe(false);
  });
});

describe('toCompareContexts', () => {
  it('builds one or many PricingContext objects and keeps segment and deal type in metadata', () => {
    const contexts = toCompareContexts([
      {
        customerExternalId: 'cust-1',
        quoteExternalId: 'q-1',
        region: 'NA',
        currency: 'USD',
        durationInMonths: 12,
        pricingDate: '2026-01-15',
        termStartDate: '',
        subscriptionType: 'NEW',
        segment: 'ENT',
        dealType: 'NEW',
        lines: [
          {
            productExternalId: 'seat',
            lineItemType: 'SAAS_SEAT_NAMED',
            quantity: 500,
            listPriceOverride: 100,
          },
        ],
      },
      {
        customerExternalId: 'cust-2',
        quoteExternalId: '',
        region: '',
        currency: 'EUR',
        durationInMonths: null,
        pricingDate: '',
        termStartDate: '',
        subscriptionType: '',
        segment: '',
        dealType: '',
        lines: [{ productExternalId: 'seat', lineItemType: '', quantity: 10, listPriceOverride: null }],
      },
    ]);

    expect(contexts).toHaveLength(2);
    expect(contexts[0]).toEqual({
      customerExternalId: 'cust-1',
      quoteExternalId: 'q-1',
      region: 'NA',
      currency: 'USD',
      durationInMonths: 12,
      pricingDate: '2026-01-15',
      subscriptionType: 'NEW',
      lineItems: [
        {
          productExternalId: 'seat',
          lineItemType: 'SAAS_SEAT_NAMED',
          quantity: 500,
          listPriceOverride: 100,
        },
      ],
      metadata: { dealType: 'NEW', segment: 'ENT' },
    });
    expect(contexts[1]?.customerExternalId).toBe('cust-2');
    expect(contexts[1]?.currency).toBe('EUR');
    expect(contexts[1]?.metadata).toBeUndefined();
    expect(contexts[1]?.lineItems[0]?.lineItemType).toBeUndefined();
  });
});

describe('compareContextBlockers', () => {
  it('names the context and line that still need a customer, product, and quantity', () => {
    const draft = blankContextDraft();
    draft.customerExternalId = ' ';
    draft.lines[0]!.productExternalId = '';
    draft.lines[0]!.quantity = 0;

    expect(compareContextBlockers([draft])).toEqual([
      'Pricing context 1 needs a customer.',
      'Pricing context 1 needs a product on line 1.',
      'Pricing context 1 line 1 quantity must be an integer of at least 1.',
    ]);
  });
});

describe('endpointBlocker', () => {
  it('blocks a dirty editor, a missing comparison, and live pricing that is off', () => {
    expect(
      endpointBlocker({ action: 'approve', dirty: true, fresh: true, liveEnabled: true, contextIssues: [] }),
    ).toBe(DIRTY_REVISION_BLOCKER);
    expect(
      endpointBlocker({ action: 'submit', dirty: false, fresh: false, liveEnabled: true, contextIssues: [] }),
    ).toBe(SUBMIT_COMPARE_BLOCKER);
    expect(
      endpointBlocker({
        action: 'publish',
        dirty: false,
        fresh: true,
        liveEnabled: false,
        contextIssues: [],
      }),
    ).toBe(PUBLISH_LIVE_BLOCKER);
    expect(
      endpointBlocker({ action: 'approve', dirty: false, fresh: false, liveEnabled: false, contextIssues: [] }),
    ).toBeNull();
  });
});

describe('rollbackState', () => {
  it('allows rollback only for a published or superseded snapshot', () => {
    expect(rollbackState(null).availability).toBe('disabled');
    expect(rollbackState('DRAFT').reason).toBe('Rollback clones a published or superseded snapshot.');
    expect(rollbackState('PUBLISHED')).toEqual({ availability: 'ready', reason: null });
    expect(rollbackState('SUPERSEDED').availability).toBe('ready');
  });
});

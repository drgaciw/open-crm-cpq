import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { list as baseListSpec, detailFor } from '../specs/rule-sets.mjs';
import suite, {
  RULE_SETS_LIST_COLUMNS,
  RULE_IMPACT_LABELS,
  buildRuleSetsListSpec,
  buildRuleSetDetailSpec,
  buildValidDrl,
  missingImpactLabels,
  evaluateRuleSetSortHeader,
  classifyActivationResult,
} from './rule-sets.mjs';

describe('rule-sets suite metadata and spec derivation', () => {
  test('exports expected suite id and pricing backend', () => {
    assert.equal(suite.id, 'rule-sets');
    assert.equal(suite.backend, 'pricing');
    assert.equal(typeof suite.run, 'function');
  });

  test('buildRuleSetsListSpec includes Rules in set column and Rule sets tab opener without mutating base spec', () => {
    const beforeCols = [...baseListSpec.tables[0].columns];
    const beforeOpen = { ...baseListSpec.forms[0].open };

    const derived = buildRuleSetsListSpec(baseListSpec);

    assert.deepEqual(derived.tables[0].columns, RULE_SETS_LIST_COLUMNS);
    assert.ok(derived.tables[0].columns.includes('Rules in set'));
    assert.equal(derived.forms[0].open.tab, 'Rule sets');
    assert.equal(derived.forms[0].open.action, 'New rule set');
    assert.equal(derived.path, '/rule-sets');
    // Original spec stays untouched
    assert.deepEqual(baseListSpec.tables[0].columns, beforeCols);
    assert.deepEqual(baseListSpec.forms[0].open, beforeOpen);
  });

  test('buildValidDrl prepends Drools package and QuoteFact import around validDrl(name)', () => {
    const drl = buildValidDrl('UAT rule 1');
    assert.match(drl, /^package com\.opencrm\.pricing\.rules;/);
    assert.match(drl, /import com\.opencrm\.rules\.model\.QuoteFact;/);
    assert.match(drl, /rule "UAT rule 1"/);
    assert.match(drl, /QuoteFact\(\)/);
  });

  test('buildRuleSetDetailSpec removes prefilled-Priority required validator for fieldContract and uses compilable DRL sample', () => {
    const rawDetail = detailFor(42);
    const derived = buildRuleSetDetailSpec(rawDetail);
    const priority = derived.forms[0].fields.find((f) => f.label === 'Priority (100–1000)');
    const drlField = derived.forms[0].fields.find((f) => f.label === 'DRL content');

    assert.deepEqual(
      priority.validators.map((v) => v.kind),
      ['min', 'max'],
    );
    assert.match(drlField.sample, /import com\.opencrm\.rules\.model\.QuoteFact;/);
    // Original detail spec stays untouched
    const rawPriority = rawDetail.forms[0].fields.find((f) => f.label === 'Priority (100–1000)');
    assert.deepEqual(
      rawPriority.validators.map((v) => v.kind),
      ['required', 'min', 'max'],
    );
  });
});

describe('missingImpactLabels', () => {
  test('returns empty array when all 12 RuleImpactDialog labels are rendered (case/whitespace normalized)', () => {
    const rendered = RULE_IMPACT_LABELS.map((l) => `  ${l.toUpperCase()}  `);
    assert.deepEqual(missingImpactLabels(rendered), []);
  });

  test('reports every missing label in expected order', () => {
    const rendered = RULE_IMPACT_LABELS.filter(
      (l) => l !== 'Rules in this set' && l !== 'Active rule set',
    );
    assert.deepEqual(missingImpactLabels(rendered), [
      'Active rule set',
      'Rules in this set',
    ]);
  });
});

describe('evaluateRuleSetSortHeader', () => {
  test('passes when aria-sort toggles ascending -> descending on >=2 unfiltered rows with fixed server order', () => {
    const res = evaluateRuleSetSortHeader({
      before: ['Core Pricing Rules', 'DEMO ENTERPRISE acquisition'],
      afterOrders: [
        ['Core Pricing Rules', 'DEMO ENTERPRISE acquisition'],
        ['Core Pricing Rules', 'DEMO ENTERPRISE acquisition'],
      ],
      arrows: ['ascending', 'descending'],
      sortRequests: [],
    });
    assert.equal(res.reordered, false);
    assert.equal(res.hasSortRequest, false);
    assert.match(res.detail, /ascending.*descending/i);
  });

  test('detects reordered rows and server sort requests when sortChange is wired', () => {
    const res = evaluateRuleSetSortHeader({
      before: ['Core Pricing Rules', 'DEMO ENTERPRISE acquisition'],
      afterOrders: [
        ['Core Pricing Rules', 'DEMO ENTERPRISE acquisition'],
        ['DEMO ENTERPRISE acquisition', 'Core Pricing Rules'],
      ],
      arrows: ['ascending', 'descending'],
      sortRequests: ['?page=0&size=20&sort=name,desc'],
    });
    assert.equal(res.reordered, true);
    assert.equal(res.hasSortRequest, true);
    assert.match(res.detail, /reordered/i);
  });

  test('throws when fewer than 2 rows are visible on page 0', () => {
    assert.throws(
      () =>
        evaluateRuleSetSortHeader({
          before: ['Only one'],
          afterOrders: [['Only one'], ['Only one']],
          arrows: ['ascending', 'descending'],
          sortRequests: [],
        }),
      /at least 2 rows/i,
    );
  });

  test('throws when aria-sort fails to toggle ascending and descending', () => {
    assert.throws(
      () =>
        evaluateRuleSetSortHeader({
          before: ['A', 'B'],
          afterOrders: [
            ['A', 'B'],
            ['A', 'B'],
          ],
          arrows: ['none', 'none'],
          sortRequests: [],
        }),
      /aria-sort/i,
    );
  });
});

describe('classifyActivationResult', () => {
  test('classifies HTTP 200 as activated', () => {
    assert.deepEqual(
      classifyActivationResult({ status: 200, bodyText: '{"success":true}' }),
      { outcome: 'activated' },
    );
  });

  test('classifies HTTP 422 INERT_RULE_SET as inert-refused', () => {
    assert.deepEqual(
      classifyActivationResult({
        status: 422,
        bodyText: '{"errorCode":"INERT_RULE_SET","message":"no active rule"}',
      }),
      { outcome: 'inert-refused', code: 'INERT_RULE_SET' },
    );
  });

  test('classifies other status codes as unexpected', () => {
    const res = classifyActivationResult({
      status: 500,
      bodyText: 'Internal Server Error',
    });
    assert.equal(res.outcome, 'unexpected');
    assert.equal(res.status, 500);
  });
});

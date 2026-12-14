import assert from 'node:assert/strict';
import test from 'node:test';
import { openForm } from './fieldContract.mjs';
import { list, configRuleDialog, optionDialog, optionGroupDialog } from '../specs/catalog.mjs';

for (const [spec, tab] of [
  [list, null],
  [configRuleDialog('/catalog/1'), 'Configuration'],
  [optionGroupDialog('/catalog/1'), 'Options'],
  [optionDialog('/catalog/1'), 'Options'],
]) {
  test('opens ' + spec.id + ' on its own tab after navigation', async () => {
    const actions = [];
    const page = {
      async goto() { actions.push('navigate'); },
      async waitForLoadState() {},
      getByRole(role, { name } = {}) {
        return {
          first() { return this; },
          filter() { return this; },
          async waitFor() {},
          async click() { actions.push([role, name]); },
        };
      },
    };
    await openForm({ page }, spec, spec.forms[0]);
    assert.deepEqual(actions, ['navigate', ...(tab ? [['tab', tab]] : []), ['button', spec.forms[0].open.action]]);
  });
}

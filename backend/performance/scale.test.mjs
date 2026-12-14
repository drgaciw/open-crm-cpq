import { test } from 'node:test';
import assert from 'node:assert/strict';
import { profile, migrations } from './scale.mjs';

test('profiles have fixed bounds and complete line-item groups', () => {
  assert.deepEqual(profile('medium'), [1000, 5000, 10000, 5000, 1000, 10000, 100000]);
  assert.deepEqual(profile('large'), [25000, 125000, 250000, 100000, 50000, 250000, 2500000]);
  for (const name of ['small','medium','large']) {
    const [, , , , , quotes, lines] = profile(name);
    assert.equal(lines % quotes, 0);
  }
  for (const name of ['production', '__proto__', '', '10000000']) assert.throws(() => profile(name));
});

test('Flyway versions use numeric ordering, not lexical ordering', () => {
  const sql = migrations('quote');
  assert.ok(sql.includes('CREATE TABLE quotes'));
  assert.ok(sql.indexOf('CREATE TABLE quotes') < sql.indexOf('ADD COLUMN line_number'));
  assert.throws(() => migrations('../anything'));
});

import { test } from 'node:test';
import assert from 'node:assert/strict';
import { clefRequest, clefScores, wizardUrl } from './uat-clef-mcp.mjs';

test('visual checks only visit blank local wizard routes', () => {
  assert.equal(wizardUrl('http://localhost:4200', 'crm'), 'http://localhost:4200/crm-wizard');
  assert.equal(wizardUrl('http://127.0.0.1:4200', 'cpq'), 'http://127.0.0.1:4200/cpq-wizard');
  assert.throws(() => wizardUrl('https://example.org', 'crm'));
  assert.throws(() => wizardUrl('http://localhost:4200', 'quotes?id=123'));
});

test('request contains the embedded screenshot and fixed visual questions only', () => {
  const image = { type: 'image', mimeType: 'image/png', data: 'iVBORw0KGgo=' };
  const body = clefRequest([{ type: 'text', text: 'private snapshot' }, image]);
  assert.deepEqual(body.images, ['data:image/png;base64,iVBORw0KGgo=']);
  assert.equal(JSON.stringify(body).includes('private'), false);
  assert.throws(() => clefRequest([]));
  assert.throws(() => clefRequest([image, image]));
});

test('missing or invalid Clef answers cannot produce a successful review', () => {
  const answers = { progress: { type: 'noul', noul: 0.9 }, legibility: { type: 'noul', noul: 0.85 } };
  assert.deepEqual(clefScores(answers), { progress: 0.9, legibility: 0.85 });
  assert.throws(() => clefScores({}));
  assert.throws(() => clefScores({ ...answers, progress: { type: 'noul', noul: -1 } }));
});

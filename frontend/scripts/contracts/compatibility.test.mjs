import test from 'node:test';
import assert from 'node:assert/strict';
import { breakingChanges } from './compatibility.mjs';

const operation = {
  parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'string', format: 'uuid' } }],
  requestBody: { content: { 'application/json': { schema: { $ref: '#/components/schemas/Quote' } } } },
  responses: { 200: { content: { 'application/json': { schema: { type: 'array', items: { $ref: '#/components/schemas/Quote' } } } } } },
};
const quote = { type: 'object', properties: {
  amount: { type: 'number' }, status: { type: 'string', enum: ['ACTIVE', 'ARCHIVED'] },
} };
const original = { paths: { '/quotes/{id}': { put: operation } }, components: { schemas: { Quote: quote } } };

for (const [label, change] of Object.entries({
  'remove path': d => delete d.paths['/quotes/{id}'],
  'change method': (_, p) => { p.patch = p.put; delete p.put; },
  'change id format': (_, p) => delete p.put.parameters[0].schema.format,
  'new required query': (_, p) => p.put.parameters.push({ name: 'rev', in: 'query', required: true }),
  'remove request body': (_, p) => delete p.put.requestBody,
  'change response code': (_, p) => delete p.put.responses[200],
  'change array member type': (_, p) => { p.put.responses[200].content['application/json'].schema.items = { type: 'number' }; },
  'remove property': (_, p, q) => delete q.properties.amount,
  'narrow type': (_, p, q) => q.properties.amount.type = 'integer',
  'change nullable': (_, p, q) => q.properties.amount.nullable = true,
  'change enum': (_, p, q) => q.properties.status.enum.pop(),
  'require field': (_, p, q) => q.required = ['amount'],
  'add validation': (_, p, q) => q.properties.amount.minimum = 1,
})) {
  test('blocks incompatible change to ' + label, () => {
    const next = structuredClone(original);
    change(next, next.paths['/quotes/{id}'], next.components.schemas.Quote);
    assert.ok(breakingChanges(original, next).length);
  });
}

test('permits optional additions, enum reordering and endpoint expansion', () => {
  const next = structuredClone(original);
  next.paths['/quotes/{id}'].get = operation;
  next.components.schemas.Quote.properties.name = { type: 'string' };
  next.components.schemas.Quote.properties.status.enum.reverse();
  assert.deepEqual(breakingChanges(original, next), []);
});

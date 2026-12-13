import test from 'node:test';
import assert from 'node:assert/strict';
import { contracts, lookup, serviceDocument, validatePayload, validator } from './runtime.mjs';

// Exercise schema boundaries without mistaking synthetic values for valid business commands.
function sample(service, schema) {
  if (schema.$ref) return sample(service, serviceDocument(service).components.schemas[schema.$ref.split('/').at(-1)]);
  if (schema.enum) return schema.enum.find(value => value != null);
  if (schema.anyOf) return sample(service, schema.anyOf.find(option => option.type !== 'null'));
  if (schema.allOf) return Object.assign({}, ...schema.allOf.map(part => sample(service, part)));
  switch (schema.type) {
    case 'object':
      return Object.fromEntries((schema.required ?? []).map(key => [key, sample(service, schema.properties[key])]));
    case 'array':
      return Array.from({ length: schema.minItems ?? 0 }, () => sample(service, schema.items));
    case 'integer':
    case 'number':
      return schema.exclusiveMinimum === undefined ? schema.minimum ?? 1 : schema.exclusiveMinimum + 1;
    case 'boolean':
      return false;
    case 'string':
      return ({
        date: '2024-02-29',
        'date-time': '2024-02-29T23:59:59Z',
        uuid: '00000000-0000-4000-8000-000000000001',
      })[schema.format] ?? 'X'.repeat(schema.minLength ?? 1);
    default:
      throw Error('Unhandled schema ' + JSON.stringify(schema));
  }
}

function exercise(service, schema, label) {
  const validate = validator(service, schema);
  const example = sample(service, schema);
  assert.ok(validate(example), label + ' ' + JSON.stringify(validate.errors));
  assert.ok(!validate(Array.isArray(example) ? {} : []), label);
  if (schema.$ref) schema = serviceDocument(service).components.schemas[schema.$ref.split('/').at(-1)];
  for (const key of schema.required ?? []) {
    const missing = { ...example };
    delete missing[key];
    assert.ok(!validate(missing), label + ' missing ' + key);
    assert.ok(!validate({ ...example, [key]: null }), label + ' null ' + key);
  }
  if (schema.format === 'uuid') assert.ok(!validate('invalid-uuid'), label);
  if (schema.format === 'date') assert.ok(!validate('2025-02-29'), label);
  if (schema.format === 'date-time') assert.ok(!validate('2024-02-29'), label);
  if (schema.default !== undefined) assert.ok(validate(schema.default), label + ' default');
}

test('all consumed operations have a resolvable method, path, and compilable request and response validators', () => {
  for (const c of contracts) {
    const url = c.path.replaceAll(/\{[^}]+\}/g, '17') + (c.handler ? '?asOf=2026-01-01' : '');
    assert.equal(lookup(c.method, url)?.operationId, c.operationId, url);
    assert.equal(lookup('TRACE', url), undefined);
    for (const param of c.operation.parameters ?? []) {
      exercise(c.service, param.schema, c.operationId + ' ' + param.name);
      const valid = validator(c.service, param.schema);
      if (param.schema.type === 'integer') {
        assert.ok(valid(1));
        assert.ok(!valid(1.1));
        assert.ok(!valid(Number.MAX_SAFE_INTEGER + 1));
      }
      if (param.schema.enum) {
        for (const value of param.schema.enum) assert.ok(valid(value));
        assert.ok(!valid('UNRECOGNIZED'));
      }
    }
    for (const spec of [c.operation.requestBody, ...Object.values(c.operation.responses)]) {
      const schema = spec?.content?.['application/json']?.schema;
      if (schema) exercise(c.service, schema, c.operationId);
    }
  }
});

test('wrong status, malformed envelopes, missing required fields and nested enum changes fail', () => {
  const c = lookup('POST', '/api/v1/quotes');
  validatePayload(c, 'request', { name: 'X', customerExternalId: 'C' });
  for (const invalid of [{}, { name: null }, { name: 'X', customerExternalId: 'C', dealType: 'UNKNOWN' }]) {
    assert.throws(() => validatePayload(c, 'request', invalid));
  }
  assert.throws(() => validatePayload(c, 'response', {}, 202), /unexpected HTTP/);
  assert.throws(() => validatePayload(c, 'response', { success: 'false' }, 201));
  const envelope = { success: true, timestamp: '2026-01-01T00:00:00Z', data: { status: 'DRAFT' } };
  validatePayload(c, 'response', envelope, 201);
  envelope.data.status = 'UNKNOWN';
  assert.throws(() => validatePayload(c, 'response', envelope, 201), /enum/);
});

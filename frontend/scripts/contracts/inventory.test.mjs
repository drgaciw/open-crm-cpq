import assert from 'node:assert/strict';
import { test } from 'node:test';
import { discoverClients, resolveGateway, bindOperation, gatewayProfiles } from './inventory.mjs';

const routes = gatewayProfiles().default;

test('gateway uses method, order and actual rewrite filters, including the approval hold', () => {
  assert.deepEqual(resolveGateway(routes, 'POST', '/api/v1/cpq/configuration/validate'), {
    route: 'cpq-configuration-validate', service: 'configuration-engine', path: '/api/v1/configurations/evaluate',
  });
  assert.equal(resolveGateway(routes, 'GET', '/api/v1/configuration/validate').service, 'product-service');
  assert.equal(resolveGateway(routes, 'GET', '/api/v1/cpq/quotes/{id}').path, '/api/v1/quotes/{id}');
  assert.equal(resolveGateway(routes, 'POST', '/api/v1/approvals').service, null);
  assert.equal(resolveGateway(routes, 'GET', '/api/v1/quotesXYZ'), undefined);
});

test('method changes, static segment removal and undeclared routes fail closed', () => {
  const docs = { 'quote-service': { paths: { '/api/v1/quotes/{quoteId}': { get: { operationId: 'read' } } } } };
  const bind = (method, path) => bindOperation({ method, path }, routes, docs);
  assert.equal(bind('GET', '/api/v1/quotes/{id}').operationId, 'read');
  assert.throws(() => bind('DELETE', '/api/v1/quotes/{id}'), /operation/);
  assert.throws(() => bind('GET', '/api/v1/quotes/compare'), /operation/);
  assert.throws(() => bind('GET', '/api/v1/unknown'), /route/);
});

test('TypeScript resolves shared page helpers, nested recursion, interceptors and encoded paths', () => {
  const { calls, templates, interceptors } = discoverClients();
  assert.equal(templates.length, 6);
  assert.ok(interceptors.includes('csrfBootstrapInterceptor'));
  assert.ok(calls.some(c => c.path === '/api/v1/csrf'));
  assert.ok(calls.some(c => c.path === '/api/v1/products/sku/{sku}'));
  assert.ok(calls.some(c => c.path === '/api/v1/leads/search' && c.query.includes('q')));
  assert.ok(calls.some(c => c.path === '/api/v1/leads' && c.query.includes('status')));
  assert.ok(calls.some(c => c.path === '/api/v1/quotes/{id}/approvals' && c.request));
  assert.ok(calls.every(c => !c.source.endsWith('.spec.ts')));
});

test('matches client nested DTOs via ApiResponse pagination and reports field, enum, null and request drift', async () => {
  const { compareWire } = await import('./wire-comparison.mjs');
  const { calls, checker, types } = discoverClients();
  const list = calls.find(c => c.path === '/api/v1/leads' && c.client === 'list');
  const create = calls.find(c => c.path === '/api/v1/leads' && c.client === 'create');
  const content = schema => ({ content: { 'application/json': { schema } } });
  const docs = { components: { schemas: {
    LeadDto: { type: 'object', properties: {
      id: { type: 'string' }, title: { type: 'string', nullable: true }, status: { type: 'string', enum: ['NEW', 'DRIFT'] },
      unused: { type: 'string' },
    } },
    Page: { properties: {
      pagination: {}, success: { type: 'boolean' },
      data: { type: 'array', items: { $ref: '#/components/schemas/LeadDto' } },
    } },
  } } };
  const listOp = { responses: { 200: content({ $ref: '#/components/schemas/Page' }) } };
  const issues = compareWire(checker, types.get(list), listOp, docs).issues;
  assert.ok(issues.some(i => i.field === 'LeadDto.id' && i.kind === 'type'));
  assert.ok(issues.some(i => i.field === 'LeadDto.status' && i.kind === 'enum'));
  assert.ok(issues.some(i => i.field === 'LeadDto.title' && i.kind === 'nullable'));
  assert.ok(issues.some(i => i.field === 'LeadDto.unused' && i.kind === 'projection'));
  const createOp = { requestBody: content({
    type: 'object', required: ['newKey'], properties: { newKey: { type: 'number' } },
  }) };
  assert.ok(compareWire(checker, types.get(create), createOp, docs).issues.some(i => i.kind === 'required'));
});

test('as-of changes the asset handler and direct-only mappings retain their restriction', () => {
  const docs = {
    'contract-asset-management': { paths: {
      '/api/v1/assets': { get: { operationId: 'list' }, 'x-get-asOf': { operationId: 'asOf' } },
    } },
    'order-service': { paths: { '/api/v1/sagas': { get: { operationId: 'sagas' } } } },
  };
  const get = (path, query) => bindOperation({ method: 'GET', path, query }, routes, docs);
  assert.equal(get('/api/v1/assets', ['subscriptionId']).operationId, 'list');
  assert.equal(get('/api/v1/assets', ['accountId', 'asOf']).operationId, 'asOf');
  const held = get('/api/v1/sagas');
  assert.equal(held.route, null);
  assert.match(held.exception, /DRG-507/);
});

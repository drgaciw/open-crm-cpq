import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { serviceDocument, validator } from './runtime.mjs';

const dir = new URL('../../../backend/contracts/', import.meta.url);
const read = (file) => JSON.parse(readFileSync(new URL(file, dir), 'utf8'));

for (const [service, cases] of Object.entries({
  'quote-service': ['QuoteDto', 'ApprovalRequestDto', 'QuoteCreateRequest'],
  'pricing-service': ['PricingContext', 'PricingResult'],
  'pricebook-service': ['PriceBookDto', 'PriceBookEntryDto'],
  'approval-routing': ['ApprovalRequestDto'],
  'crm-service': ['LeadDto', 'DealDto', 'OrganizationDto'],
  'contract-asset-management': ['AssetDto'],
  'product-service': ['ProductBundleDto'],
})) {
  test(service + ' accepts Jackson fixtures and rejects malformed values', () => {
    const { components } = serviceDocument(service);
    for (const name of cases) {
      const wire = read(service + '.' + name + '.fixture.json');
      const validate = validator(service, { $ref: '#/components/schemas/' + name });
      assert.ok(validate(wire), name + ': ' + JSON.stringify(validate.errors));
      const schema = components.schemas[name];
      for (const key of Object.keys(wire)) {
        assert.ok(schema.properties[key], name + '.' + key);
        if (wire[key] != null && typeof wire[key] !== 'object') {
          assert.equal(validate({ ...wire, [key]: [] }), false, name + '.' + key);
        }
      }
      for (const key of schema.required ?? []) {
        assert.equal(validate({ ...wire, [key]: undefined }), false, name + '.' + key);
        assert.equal(validate({ ...wire, [key]: null }), false, name + '.' + key);
      }
    }
  });
}

test('every operation has a response and resolvable schema references', () => {
  for (const file of readdirSync(dir).filter(name => name.endsWith('.openapi.json'))) {
    const { paths, components } = read(file);
    assert.ok(Object.keys(paths).length, file);
    for (const [path, methods] of Object.entries(paths)) {
      for (const operation of Object.values(methods)) {
        assert.ok(operation.responses, path);
        for (const [, name] of path.matchAll(/\{([^}]+)\}/g)) {
          assert.ok(operation.parameters?.some(p => p.in === 'path' && p.name === name && p.required), path);
        }
      }
    }
    JSON.stringify({ paths, components }, (key, value) => {
      if (key === '$ref') assert.ok(components.schemas[value.split('/').at(-1)], file + ' ' + value);
      return value;
    });
  }
});

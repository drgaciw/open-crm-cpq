// Run in Node only. No Swagger or schema validator code ships in the Angular application.
import { readFileSync } from 'node:fs';
import Ajv from 'ajv';
import addFormats from 'ajv-formats';

const read = file => readFileSync(new URL('../../../' + file, import.meta.url), 'utf8');
const inventory = JSON.parse(read('docs/contracts/inventory.json'));
const services = new Map();
const compiled = new WeakMap();

export function serviceDocument(service) {
  if (!services.has(service)) {
    // JSON Schema intersects allOf even for null. OAS nullable references explicitly allow null.
    services.set(service, JSON.parse(read('backend/contracts/' + service + '.openapi.json'), (_, value) => {
      if (value?.nullable && value.allOf) return { anyOf: [{ type: 'null' }, { allOf: value.allOf }] };
      // OAS 3.0 uses Draft 4 boolean exclusive bounds. Ajv expects the numeric Draft 7 form.
      if (value && typeof value === 'object') {
        for (const bound of ['Minimum', 'Maximum']) {
          const key = 'exclusive' + bound;
          if (typeof value[key] === 'boolean') {
            if (value[key]) value[key] = value[bound.toLowerCase()];
            else delete value[key];
          }
        }
      }
      return value;
    }));
  }
  return services.get(service);
}

const ajv = addFormats(new Ajv({ strict: false, validateFormats: true, inlineRefs: false }));
ajv.addFormat('int32', { type: 'number', validate: n => Number.isInteger(n) && n >= -2147483648 && n <= 2147483647 });
ajv.addFormat('int64', { type: 'number', validate: Number.isSafeInteger });

export function validator(service, schema) {
  if (!compiled.has(schema)) {
    compiled.set(schema, ajv.compile({ components: serviceDocument(service).components, ...schema }));
  }
  return compiled.get(schema);
}

const pattern = path => new RegExp('^' + path.split(/\{[^}]+\}/g).map(s => RegExp.escape(s)).join('[^/]+') + '$');
export const contracts = inventory.calls.map(call => {
  const { handler, method, controller, service, path } = call;
  const operation = serviceDocument(service).paths[controller][handler ?? method.toLowerCase()];
  return { ...call, operation, pattern: pattern(path) };
}).sort((a, b) => (a.variables?.length ?? 0) - (b.variables?.length ?? 0) ||
  Number(!!b.handler) - Number(!!a.handler));

export function lookup(method, url) {
  const { pathname, searchParams } = new URL(url, 'http://localhost');
  return contracts.find(c => c.method === method && c.pattern.test(pathname) &&
    (!c.handler || searchParams.has(c.handler.slice(method.length + 3))));
}

export function validatePayload(contract, side, value, status) {
  const { operation, operationId, service } = contract;
  const spec = side === 'request' ? operation.requestBody : operation.responses[status];
  if (side === 'response' && !spec) throw Error(operationId + ' unexpected HTTP ' + status);
  const schema = spec?.content?.['application/json']?.schema;
  if (!schema || (side === 'request' && value == null && !spec.required)) return;
  const validate = validator(service, schema);
  if (!validate(value)) {
    const { instancePath, keyword } = validate.errors[0];
    throw Error(operationId + ' ' + side + ' ' + instancePath + ' violates ' + keyword);
  }
}

// Use only completed browser exchanges. Never persist raw bodies, cookies or credentials.
export async function verifyExchange(response) {
  const request = response.request();
  const contract = lookup(request.method(), request.url());
  if (!contract || !response.ok()) return;
  if (contract.operation.requestBody?.content?.['application/json']) {
    validatePayload(contract, 'request', request.postDataJSON());
  }
  const body = response.headers()['content-type']?.includes('json') ? await response.json() : undefined;
  validatePayload(contract, 'response', body, response.status());
  return contract.operationId;
}

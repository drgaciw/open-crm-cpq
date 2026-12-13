// Reproducible Angular call sites → actual gateway profiles → Spring operations.
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';
import { parseAllDocuments } from 'yaml';
import { compareWire } from './wire-comparison.mjs';

const frontend = resolve(import.meta.dirname, '../..');
const contracts = resolve(frontend, '../backend/contracts');
const output = resolve(frontend, '../docs/contracts/inventory.json');
const read = path => readFileSync(path, 'utf8');

function walk(node, visit) {
  visit(node);
  ts.forEachChild(node, child => walk(child, visit));
}

function queryNames(scope, checker, queryTypes) {
  const keys = new Set();
  const visited = new Set();
  function scan(node) {
    if (visited.has(node)) return;
    visited.add(node);
    walk(node, expr => {
      if (ts.isPropertyAssignment(expr) && expr.name.getText() === 'params' &&
          ts.isObjectLiteralExpression(expr.initializer)) {
        for (const field of expr.initializer.properties) keys.add(field.name.getText().replaceAll(/['"]/g, ''));
      }
      if (!ts.isCallExpression(expr)) return;
      const fn = expr.expression;
      if (ts.isPropertyAccessExpression(fn) && ['set', 'append'].includes(fn.name.text) &&
          checker.getTypeAtLocation(fn.expression).symbol?.name === 'HttpParams') {
        if (!ts.isStringLiteralLike(expr.arguments[0])) throw Error('Dynamic query name: ' + expr.getText());
        keys.add(expr.arguments[0].text);
        queryTypes.set(expr.arguments[0].text, checker.getTypeAtLocation(expr.arguments[1]));
      }
      if (ts.isIdentifier(fn)) {
        const helper = checker.getSymbolAtLocation(fn)?.valueDeclaration;
        if (helper && ts.isFunctionDeclaration(helper) && helper.getSourceFile() === node.getSourceFile()) scan(helper);
      }
    });
  }
  scan(scope);
  return [...keys].sort();
}

// Resolve private paging helpers from their callers, including LeadService's
// recursive page retry. Only substitutions within a known URL may be dynamic.
function urls(expr, scope, checker, seen = new Set()) {
  if (ts.isStringLiteralLike(expr)) return [{ path: expr.text, scope }];
  if (ts.isTemplateExpression(expr)) {
    let path = expr.head.text;
    const variables = [];
    for (const { expression: part, literal } of expr.templateSpans) {
      const value = checker.getTypeAtLocation(part);
      const encoded = ts.isCallExpression(part) && part.expression.getText() === 'encodeURIComponent';
      const variable = encoded ? part.arguments[0] : part;
      if (!value.isStringLiteral()) {
        variables.push({
          name: variable.getText(), type: checker.typeToString(checker.getTypeAtLocation(variable)), encoded,
        });
      }
      path += (value.isStringLiteral() ? value.value : '{' + variable.getText() + '}') + literal.text;
    }
    return [{ path, scope, variables: variables.length ? variables : undefined }];
  }
  const declaration = checker.getSymbolAtLocation(expr)?.valueDeclaration;
  if (declaration && ts.isParameter(declaration) && ts.isMethodDeclaration(declaration.parent)) {
    if (seen.has(declaration)) return [];
    const method = declaration.parent;
    const index = method.parameters.indexOf(declaration);
    const results = [];
    walk(method.parent, call => {
      if (ts.isCallExpression(call) && checker.getResolvedSignature(call)?.declaration === method) {
        results.push(...urls(call.arguments[index], ts.findAncestor(call, ts.isMethodDeclaration), checker,
          new Set([...seen, declaration])));
      }
    });
    return results;
  }
  if (declaration?.initializer) return urls(declaration.initializer, scope, checker, seen);
  if (declaration?.parent?.name?.text === 'BaseCrudService') return [{ path: '{basePath}', scope }];
  throw Error('Unresolved URL expression: ' + expr.getText());
}

export function discoverClients() {
  const config = ts.readConfigFile(resolve(frontend, 'tsconfig.base.json'), ts.sys.readFile);
  const { options, fileNames } = ts.parseJsonConfigFileContent({
    ...config.config, include: ['apps/**/*.ts', 'libs/**/*.ts'],
    exclude: ['**/*.spec.ts', '**/*.test.ts', '**/node_modules/**'],
  }, ts.sys, frontend);
  const program = ts.createProgram(fileNames.sort(), options);
  const checker = program.getTypeChecker();
  const calls = [], templates = [], interceptors = [];
  const types = new Map();
  for (const file of fileNames) {
    const source = relative(frontend, file).replaceAll('\\', '/');
    walk(program.getSourceFile(file), call => {
      if (ts.isExpressionWithTypeArguments(call) && call.expression.getText() === 'BaseCrudService') {
        throw Error('Bind inherited CRUD templates to ' + source);
      }
      if (!ts.isCallExpression(call)) return;
      const fn = call.expression;
      if (ts.isIdentifier(fn) && fn.text === 'withInterceptors') {
        interceptors.push(...call.arguments[0].elements.map(item => item.getText()));
      }
      if (['fetch', 'window.fetch', 'globalThis.fetch'].includes(fn.getText())) {
        throw Error('Inventory requires fetch adapter: ' + source);
      }
      if (!(ts.isPropertyAccessExpression(fn) || ts.isElementAccessExpression(fn))) return;
      if (checker.getTypeAtLocation(fn.expression).symbol?.name !== 'HttpClient') return;
      const method = fn.name?.text.toUpperCase();
      if (!['GET', 'DELETE', 'POST', 'PUT', 'PATCH', 'HEAD', 'OPTIONS'].includes(method)) {
        throw Error('Unresolved HttpClient method: ' + call.getText());
      }
      const enclosing = ts.findAncestor(call, ts.isMethodDeclaration) ?? call;
      const body = ['POST', 'PUT', 'PATCH'].includes(method) && call.arguments[1];
      const response = call.typeArguments?.[0];
      const paths = urls(call.arguments[0], enclosing, checker);
      if (!paths.length) throw Error('Unresolved URL: ' + call.getText());
      for (const { path, scope, variables } of paths) {
        const requestType = body && checker.getTypeAtLocation(body);
        const responseType = response ? checker.getTypeFromTypeNode(response)
          : checker.getTypeArguments(checker.getTypeAtLocation(call))[0];
        const requestName = body && checker.getSymbolAtLocation(body)?.valueDeclaration?.type?.getText();
        const options = call.arguments[body ? 2 : 1];
        const queryTypes = new Map();
        const client = {
          source, client: scope.name?.text, method, path, variables,
          query: options ? queryNames(scope, checker, queryTypes) : [],
          request: requestType ? requestName ?? checker.typeToString(requestType, body, ts.TypeFormatFlags.NoTruncation) : undefined,
          response: response?.getText().replace(/\s+/g, ' ').trim() ?? checker.typeToString(responseType),
        };
        if (source.endsWith('/base-crud.service.ts')) {
          templates.push(client);
          continue;
        }
        if (!path.startsWith('/api/')) throw Error('Unresolved frontend API: ' + JSON.stringify(client));
        calls.push(client);
        types.set(client, { requestType, responseType, queryTypes });
      }
    });
  }
  if (!calls.length || !interceptors.includes('apiResponseInterceptor')) throw Error('Cannot assume envelope normalization');
  return { calls, templates, interceptors, checker, types };
}

export function gatewayProfiles() {
  const gateway = resolve(frontend, '../backend/services/gateway-service/src/main/resources/application.yml');
  const profiles = {};
  for (const document of parseAllDocuments(read(gateway))) {
    if (document.errors.length) throw document.errors[0];
    const { spring } = document.toJS();
    const routes = spring.cloud?.gateway?.server?.webflux?.routes;
    if (routes) profiles[spring.config?.activate?.['on-profile'] ?? 'default'] = routes;
  }
  // Dev uses literal URLs. Bind them to the services that own the same
  // upstream URL in the default profile, independently of the route ID.
  const upstream = new Map();
  for (const { uri } of profiles.default) {
    const target = uri.match(/^\$\{(\w+)_URI:(.+)\}$/);
    if (target) upstream.set(target[2], target[1].toLowerCase().replaceAll('_', '-'));
  }
  for (const routes of Object.values(profiles)) {
    for (const route of routes) {
      if (route.uri.startsWith('http')) {
        route.service = upstream.get(route.uri);
        if (!route.service) throw Error('Unknown gateway upstream: ' + route.uri);
      }
    }
  }
  return profiles;
}

export function resolveGateway(routes, method, path) {
  if (path === '/api/v1/csrf') return { route: 'local', service: 'gateway-service', path };
  for (const route of routes) {
    const matches = route.predicates.every(predicate => {
      const [kind, args] = predicate.split('=');
      if (kind === 'Method') return args.split(',').includes(method);
      if (kind !== 'Path') throw Error('Unsupported gateway predicate: ' + predicate);
      return args.split(',').some(pattern => pattern.endsWith('/**')
        ? path === pattern.slice(0, -3) || path.startsWith(pattern.slice(0, -2))
        : path === pattern);
    });
    if (!matches) continue;
    for (const filter of route.filters ?? []) {
      if (typeof filter !== 'string' || !filter.startsWith('RewritePath=')) continue;
      const [pattern, replacement] = filter.slice('RewritePath='.length).split(/,\s*/);
      path = path.replace(new RegExp(pattern), replacement.replaceAll(/\$\\\{(\w+)\}/g, (_, key) => '$<' + key + '>'));
    }
    const service = route.uri === 'no://op' ? null :
      route.uri.match(/^\$\{(\w+)_URI:/)?.[1].toLowerCase().replaceAll('_', '-') ?? route.service;
    return { route: route.id, service, path };
  }
}

const directOnly = {
  '/api/v1/sagas': ['order-service', 'DRG-507 feature-gated observability'],
  '/api/v1/contracts': ['contract-asset-management', 'DRG-537 CAM direct only'],
  '/api/v1/amendments': ['contract-asset-management', 'DRG-537 CAM direct only'],
  '/api/v1/lifecycle-changes': ['quote-service', 'DRG-974 disabled pending pricing and ownership checks'],
};

const shape = path => path.replaceAll(/\{[^}]+\}/g, '{}');

export function bindOperation({ method, path, query = [] }, routes, docs) {
  const route = resolveGateway(routes, method, path);
  const exception = !route && directOnly[path.split('/').slice(0, 4).join('/')];
  const service = route?.service ?? exception?.[0];
  if (!service) throw Error('Missing gateway route: ' + method + ' ' + path);
  const matches = Object.entries(docs[service]?.paths ?? {}).filter(([key, value]) =>
    shape(key) === shape(route?.path ?? path) && value[method.toLowerCase()]);
  if (matches.length !== 1) throw Error('Missing or ambiguous operation: ' + service + ' ' + method + ' ' + path);
  const [controller, operations] = matches[0];
  const verb = method.toLowerCase();
  const qualified = Object.keys(operations).filter(key =>
    key.startsWith('x-' + verb + '-') && query.includes(key.slice(verb.length + 3)));
  if (qualified.length > 1) throw Error('Ambiguous query predicate: ' + path);
  const operationId = operations[qualified[0] ?? verb].operationId;
  const held = ['OrganizationController_unavailableParent', 'OrganizationController_unavailableHierarchy'].includes(operationId);
  return {
    service, route: route?.route ?? null, exception: exception?.[1],
    controller, operationId, handler: qualified[0],
    held: held ? '404 pending tenant authorization and hierarchy events' : undefined,
  };
}

function inventory() {
  const docs = {};
  for (const file of readdirSync(contracts).sort()) {
    if (file.endsWith('.openapi.json')) docs[file.split('.')[0]] = JSON.parse(read(resolve(contracts, file)));
  }
  const profiles = gatewayProfiles();
  const { calls, templates, interceptors, checker, types } = discoverClients();
  const services = {}, diagnostics = new Map(), unresolved = [];
  const endpoints = new Set(), direct = new Set(), held = new Set();
  for (const call of calls) {
    try {
      const binding = bindOperation(call, profiles.default, docs);
      for (const [name, routes] of Object.entries(profiles)) {
        if (name !== 'default' && JSON.stringify(bindOperation(call, routes, docs)) !== JSON.stringify(binding)) {
          throw Error('Gateway profile mismatch in ' + name + ': ' + call.path);
        }
      }
      const { service, controller, operationId, exception } = binding;
      const doc = docs[service];
      const operation = doc.paths[controller][binding.handler ?? call.method.toLowerCase()];
      const key = (binding.handler ?? call.method) + ' ' + controller;
      endpoints.add(key);
      if (exception) direct.add(key);
      Object.assign(call, binding);
      const data = services[service] ??= { endpoints: new Set(), directOnly: new Set(), models: new Set(), enums: new Set() };
      data.endpoints.add(key);
      if (exception) data.directOnly.add(key);
      if (binding.held) {
        held.add(key);
        continue;
      }
      const { issues, models, enums } = compareWire(checker, types.get(call), operation, doc);
      for (const model of models) data.models.add(model);
      for (const field of enums) data.enums.add(field);
      const parameters = operation.parameters?.filter(p => p.in === 'query') ?? [];
      const slots = [...controller.matchAll(/\{([^}]+)\}/g)];
      for (const [index, variable] of (call.variables ?? []).entries()) {
        const target = operation.parameters?.find(p => p.in === 'path' && p.name === slots[index]?.[1]);
        if (!target) throw Error('No path binding for ' + variable.name + ' on ' + controller);
        if (target.schema.type === 'integer' && variable.type !== 'number' ||
            target.schema.type === 'string' && variable.type !== 'string') {
          issues.push({ field: 'path.' + variable.name, kind: 'type', detail: target.schema.type });
        }
      }
      for (const name of call.query) {
        if (!parameters.some(p => p.name === name)) issues.push({ field: 'query.' + name, kind: 'unsupported' });
      }
      for (const param of parameters) {
        if (param.required && !call.query.includes(param.name)) issues.push({ field: 'query.' + param.name, kind: 'required' });
        if (param.schema?.enum && call.query.includes(param.name)) {
          const field = operationId + '.query.' + param.name;
          data.enums.add(field);
          const type = types.get(call).queryTypes.get(param.name);
          const values = type?.isUnion() ? type.types : [type];
          if (!values.every(t => t?.isLiteral())) issues.push({ field, kind: 'openEnum' });
          else if (values.some(t => !param.schema.enum.includes(t.value))) issues.push({ field, kind: 'enum' });
        }
      }
      for (const issue of issues) {
        const id = JSON.stringify([service, issue]);
        if (!diagnostics.has(id)) diagnostics.set(id, { service, ...issue, operations: new Set() });
        diagnostics.get(id).operations.add(operationId);
      }
    } catch (error) {
      unresolved.push(call.source + ' ' + call.client + ' ' + error.message);
    }
  }
  if (unresolved.length) throw Error(unresolved.join('\n'));

  const counts = { calls: calls.length, endpoints: endpoints.size, routed: endpoints.size - direct.size,
    directOnly: direct.size, held404: held.size, models: 0, enumSets: 0 };
  for (const data of Object.values(services)) {
    counts.models += data.models.size;
    counts.enumSets += data.enums.size;
    data.endpoints = data.endpoints.size;
    data.directOnly = data.directOnly.size;
    data.models = [...data.models].sort();
    data.enums = [...data.enums].sort();
  }
  const findings = [...diagnostics.values()].map(issue => {
    const decimalText = issue.service === 'contract-asset-management' && issue.kind === 'type' &&
      /^LineCommand\.(start|delta|end)Qty$/.test(issue.field) && issue.detail === 'expected number';
    const severity = decimalText || issue.kind === 'projection' ? 'Intentional'
      : ['optionalAlias', 'openEnum'].includes(issue.kind) ? 'Low'
      : ['nullable', 'untyped'].includes(issue.kind) ? 'Medium' : 'High';
    return { ...issue, severity, operations: [...issue.operations].sort() };
  });
  return { counts, services, interceptors, templates, findings, calls };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const report = inventory();
  console.log('Angular API coverage', report.counts);
  const result = JSON.stringify(report, null, 2) + '\n';
  const incompatible = report.findings.filter(f => f.severity === 'High');
  if (incompatible.length) throw Error('Incompatible wire types: ' + JSON.stringify(incompatible));
  if (process.argv.includes('--write')) {
    mkdirSync(resolve(output, '..'), { recursive: true });
    writeFileSync(output, result);
  } else if (read(output).replaceAll('\r\n', '\n') !== result) {
    throw Error('Angular contract inventory drift. Regenerate the inventory and review the endpoint and model changes.');
  }
}

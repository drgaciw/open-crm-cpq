import ts from 'typescript';

const json = body => body?.content?.['application/json']?.schema;
const variants = type => type.isUnion() ? type.types : [type];
const nullable = type => variants(type).some(t => t.flags & ts.TypeFlags.Null);
const optional = property => property.flags & ts.SymbolFlags.Optional;
const flags = {
  string: ts.TypeFlags.StringLike, number: ts.TypeFlags.NumberLike,
  integer: ts.TypeFlags.NumberLike, boolean: ts.TypeFlags.BooleanLike, object: ts.TypeFlags.Object | ts.TypeFlags.Intersection,
};

// Compare the client's admitted request values and expected response shape in
// opposite directions. Never infer required response fields from Java validation.
export function compareWire(checker, { requestType, responseType }, operation, document) {
  const issues = [], models = new Set(), enums = new Set(), visited = new Set();
  const issue = (field, kind, detail) => issues.push({ field, kind, detail });
  const ref = schema => (schema?.$ref ?? (schema?.allOf?.length === 1 ? schema.allOf[0].$ref : undefined))?.split('/').at(-1);
  const resolve = schema => {
    if (!ref(schema)) return schema;
    const target = document.components.schemas[ref(schema)];
    if (!target) throw Error('Broken reference: ' + schema.$ref);
    return target;
  };

  function compare(type, schema, path, request) {
    if (!type || !schema) return;
    const spec = resolve(schema);
    if (!request && (schema.nullable || spec.nullable) && !nullable(type)) issue(path, 'nullable');
    type = checker.getNonNullableType(type);
    if (ref(schema) && spec.properties) {
      path = ref(schema);
      models.add(path);
      const pair = path + ':' + request + ':' + type.id;
      if (visited.has(pair)) return;
      visited.add(pair);
    }
    const branches = variants(type);
    if (branches.some(t => t.flags & (ts.TypeFlags.Any | ts.TypeFlags.Unknown))) {
      issue(path, 'untyped');
      return;
    }
    if (spec.items) {
      const array = branches.find(t => checker.isArrayType(t));
      if (!array) issue(path, 'type', 'expected array');
      else compare(checker.getIndexTypeOfType(array, ts.IndexKind.Number), spec.items, path + '[]', request);
      return;
    }
    const flag = flags[spec.type];
    if (flag && (request ? branches.some(t => !(t.flags & flag)) : !branches.some(t => t.flags & flag))) {
      issue(path, 'type', 'expected ' + spec.type);
      return;
    }
    if (spec.enum) {
      enums.add(ref(schema) ?? path);
      if (branches.every(t => t.isLiteral())) {
        const values = branches.map(t => t.value);
        const unsupported = request ? values.filter(x => !spec.enum.includes(x)) : spec.enum.filter(x => x != null && !values.includes(x));
        if (unsupported.length) issue(path, 'enum', unsupported);
      } else {
        issue(path, 'openEnum');
      }
    }
    if (!spec.properties) {
      if (typeof spec.additionalProperties === 'object') {
        const value = checker.getIndexTypeOfType(type, ts.IndexKind.String);
        if (value) compare(value, spec.additionalProperties, path + '.*', request);
        else issue(path, 'untyped');
      }
      return;
    }
    const model = branches.find(t => !checker.isArrayType(t) && t.flags & flags.object);
    if (!model) return issue(path, 'type', 'expected object');
    const properties = new Map(model.getProperties().map(p => [p.name, p]));
    for (const [name, field] of Object.entries(spec.properties)) {
      const property = properties.get(name);
      const key = path + '.' + name;
      if (request && spec.required?.includes(name) && (!property || optional(property))) {
        issue(key, 'required');
      } else if (!property) issue(key, 'projection');
      if (!property) continue;
      const client = checker.getTypeOfPropertyOfType(model, name);
      if (request && spec.required?.includes(name) && !field.nullable && nullable(client)) issue(key, 'nullable');
      compare(client, field, key, request);
    }
    if (!spec.additionalProperties) {
      for (const [name, property] of properties) {
        if (Object.hasOwn(spec.properties, name)) continue;
        issue(path + '.' + name, request ? 'unsupported' : optional(property) ? 'optionalAlias' : 'absent');
      }
    }
  }

  const request = json(operation.requestBody);
  if (!requestType && operation.requestBody?.required) issue('request', 'required');
  if (requestType && !request && requestType.getProperties().length) issue('request', 'unsupported');
  compare(requestType, request, 'request', true);

  const success = Object.entries(operation.responses ?? {}).find(([status]) => /^2/.test(status))?.[1];
  const wire = resolve(json(success));
  const payload = wire?.properties?.success ? wire.properties.data : json(success);
  // The shared response interceptor extracts data and synthesizes Spring pages.
  // A few adapters also accept an unprocessed envelope during direct service tests.
  if (responseType) {
    let client = variants(responseType).find(t =>
      !(t.flags & (ts.TypeFlags.Null | ts.TypeFlags.Undefined)) &&
      !t.getProperty('success') && !checker.isArrayType(t)) ?? responseType;
    if (client.getProperty('success') && client.getProperty('data')) {
      client = checker.getTypeOfPropertyOfType(client, 'data');
    }
    if (client.getProperty('content') && resolve(payload)?.items) {
      if (!wire.properties?.pagination) issue('response', 'pagination');
      client = checker.getTypeOfPropertyOfType(client, 'content');
    }
    if (client.flags & ts.TypeFlags.Void) {
      if (payload && ref(json(success)) !== 'ApiResponseVoid' && Object.keys(payload).length) issue('response', 'projection');
    } else if (client.symbol?.name === 'Blob') {
      if (!Object.values(success?.content ?? {}).some(v => v.schema?.format === 'binary')) issue('response', 'binary');
    } else if (!payload) issue('response', 'absent');
    else if (ref(json(success)) === 'ApiResponseVoid') issue('response', 'absent');
    else compare(client, payload, 'response', false);
  }
  return { issues, models, enums };
}

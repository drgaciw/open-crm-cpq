import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// Compare component definitions once (including recursive graphs), then the refs at each use.
// Treat enum additions as reviewable too: a closed UI switch may need a new presentation.
export function breakingChanges(before, after) {
  const errors = [];
  const changed = (path, detail) => errors.push(path + ' ' + detail);
  function compare(old = {}, next, path) {
    if (next === undefined) return changed(path, 'removed');
    if (typeof old !== 'object' || old === null || typeof next !== 'object' || next === null) {
      if (old !== next) changed(path, 'changed');
      return;
    }
    for (const key of ['type', 'format', '$ref', 'pattern', 'default', 'readOnly', 'writeOnly']) {
      if (old[key] !== next[key]) changed(path, key + ' changed');
    }
    for (const key of ['nullable', 'uniqueItems', 'exclusiveMinimum', 'exclusiveMaximum']) {
      if (!!old[key] !== !!next[key]) changed(path, key + ' changed');
    }
    for (const key of ['enum', 'required']) {
      const list = obj => JSON.stringify([...(obj[key] ?? [])].sort());
      if (list(old) !== list(next)) changed(path, key + ' changed');
    }
    for (const key of ['minimum', 'maximum', 'minItems', 'maxItems', 'minLength', 'maxLength', 'multipleOf']) {
      if (next[key] != null && next[key] !== old[key]) changed(path, key + ' changed');
    }
    for (const [name, prop] of Object.entries(old.properties ?? {})) {
      compare(prop, next.properties?.[name], path + '.' + name);
    }
    for (const key of ['items', 'additionalProperties', 'allOf', 'oneOf', 'anyOf']) {
      if (Array.isArray(old[key])) {
        if (old[key].length !== next[key]?.length) changed(path, key + ' alternatives changed');
        old[key].forEach((item, i) => compare(item, next[key]?.[i], path + '.' + key + '[' + i + ']'));
      } else if (old[key] !== undefined) compare(old[key], next[key], path + '.' + key);
      else if (next[key] !== undefined) changed(path, key + ' added');
    }
  }

  function content(old, next, path) {
    for (const [media, body] of Object.entries(old?.content ?? {})) {
      compare(body.schema, next?.content?.[media]?.schema, path + ' ' + media);
    }
  }

  for (const [name, schema] of Object.entries(before.components?.schemas ?? {})) {
    compare(schema, after.components?.schemas?.[name], name);
  }
  for (const [path, verbs] of Object.entries(before.paths)) {
    for (const [verb, old] of Object.entries(verbs)) {
      const label = verb.toUpperCase() + ' ' + path;
      const next = after.paths[path]?.[verb];
      if (!next) {
        changed(label, 'removed');
        continue;
      }
      const index = op => new Map((op.parameters ?? []).map(p => [p.in + '.' + p.name, p]));
      const previous = index(old);
      const current = index(next);
      for (const [name, param] of previous) {
        compare(param.schema, current.get(name)?.schema, label + ' ' + name);
      }
      for (const [name, param] of current) {
        if (param.required && !previous.get(name)?.required) changed(label, name + ' now required');
      }
      if (!old.requestBody?.required && next.requestBody?.required) changed(label, 'body now required');
      content(old.requestBody, next.requestBody, label + ' body');
      for (const [code, response] of Object.entries(old.responses)) {
        if (!next.responses[code]) changed(label, code + ' removed');
        else content(response, next.responses[code], label + ' ' + code);
      }
    }
  }
  return errors.sort();
}

const root = resolve(import.meta.dirname, '../../..');
const git = (...args) => execFileSync('git', args, { cwd: root, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 }).trim();
const read = name => readFileSync(resolve(root, name), 'utf8');

export function coordinatedConsumer(path, files) {
  if (path.startsWith('backend/contracts/internal/')) {
    const provider = path.split('/').at(-1).replace(/\.openapi\.json$/, '');
    const clients = Object.values(JSON.parse(read('docs/architecture-audit/http.json')).clients);
    return clients.some(({ caller, target }) => {
      if (target !== provider || caller === provider) return false;
      const src = 'backend/services/' + caller + '/src/';
      return files.some(file => file.startsWith(src + 'main/java/') && file.endsWith('.java')) &&
        files.some(file => file.startsWith(src + 'test/java/') && file.endsWith('Test.java'));
    });
  }
  const ui = files.filter(file => /^frontend\/(libs|apps)\//.test(file) && !file.includes('/generated/'));
  return ui.some(file => file.endsWith('.ts') && !file.endsWith('.spec.ts')) &&
    ui.some(file => file.endsWith('.spec.ts'));
}

function check(base) {
  const commit = git('rev-parse', '--verify', '--end-of-options', base + '^{commit}');
  const files = git('ls-tree', '-r', '--name-only', commit, '--', 'backend').split('\n')
    .filter(path => path.endsWith('.openapi.json') && path.includes('/contracts/'));
  const pending = [];
  for (const path of files) {
    const old = JSON.parse(git('show', commit + ':' + path));
    const changes = existsSync(resolve(root, path)) ? breakingChanges(old, JSON.parse(read(path))) : ['document removed'];
    if (!changes.length) continue;
    const digest = createHash('sha256').update(JSON.stringify([path, changes])).digest('hex').slice(0, 16);
    const decision = 'docs/contracts/migrations/' + digest + '.md';
    const filesChanged = git('diff', '--name-only', commit, '--', 'frontend/libs', 'frontend/apps',
      'backend/services', decision).split('\n').filter(file => existsSync(resolve(root, file)));
    if (coordinatedConsumer(path, filesChanged) && filesChanged.includes(decision)
        && ['Decision', 'Migration', 'Verification'].every(section => new RegExp('^## ' + section + '\\s+[^#\\s]', 'm').test(read(decision)))) {
      console.log('Review coordinated migration in ' + decision);
    } else {
      pending.push([path, ...changes, 'Requires a consumer change, regression spec and ' + decision].join('\n  '));
    }
  }
  if (pending.length) throw Error(pending.join('\n'));
  console.log('Compared ' + files.length + ' baseline contracts at ' + commit);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const base = process.argv[2] || process.env.CONTRACT_BASE_REF ||
    (process.env.CHANGE_TARGET && 'origin/' + process.env.CHANGE_TARGET);
  if (base) check(base);
  else console.log('No target branch supplied. Set CONTRACT_BASE_REF to compare an existing release.');
}

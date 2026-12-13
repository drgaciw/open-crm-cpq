import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import openapiTS, { astToString } from 'openapi-typescript';

const check = process.argv.includes('--check');
const directory = '../backend/contracts';
const output = 'libs/shared/models/src/lib/generated';
const services = readdirSync('../backend/services', { withFileTypes: true })
  .filter(entry => entry.isDirectory()).map(entry => entry.name).sort();

for (const name of services) {
  const source = pathToFileURL(resolve(directory, name + '.openapi.json'));
  const ast = await openapiTS(source, { enumValues: true });
  // 7.13 indexes nested enum dictionaries through a possibly null parent.
  // Narrow only the generated lookup, never the property on the wire.
  const generated = '// Generated from ' + name + '.openapi.json by npm run contracts:generate.\n' +
    astToString(ast).replace(/(FlattenedDeepRequired<components>(?:\["[^"]+"\])+)\[string\]/g, 'NonNullable<$1>[string]');
  const target = output + '/' + name + '.ts';
  if (!check) writeFileSync(target, generated);
  else if (readFileSync(target, 'utf8').replaceAll('\r\n', '\n') !== generated) {
    throw Error('Generated TypeScript drift in ' + target);
  }
}

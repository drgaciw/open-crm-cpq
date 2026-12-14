// Nx runs commands via the platform shell. Resolve the config in Node so a failed
// application compile cannot be masked by a successful spec compile on Windows.
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';

const project = process.argv[2];
const compiler = createRequire(import.meta.url).resolve('typescript/bin/tsc');
const app = join(project, 'tsconfig.app.json');
const production = existsSync(app) ? app : join(project, 'tsconfig.lib.json');
for (const config of [production, join(project, 'tsconfig.spec.json')]) {
  console.log('Typechecking', config);
  execFileSync(process.execPath, [compiler, '--noEmit', '-p', config], { stdio: 'inherit' });
}

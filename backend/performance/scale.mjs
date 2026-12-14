import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';

const root = fileURLToPath(new URL('../', import.meta.url));
const services = join(root, 'services');
const names = ['accounts', 'contacts', 'leads', 'deals', 'products', 'quotes', 'lines'];
export function profile(name) {
  switch (name) {
    case 'small': return [50, 150, 100, 75, 60, 60, 180];
    case 'medium': return [1000, 5000, 10000, 5000, 1000, 10000, 100000];
    case 'large': return [25000, 125000, 250000, 100000, 50000, 250000, 2500000];
    default: throw new Error('Choose small, medium or large');
  }
}

export function migrations(schema) {
  assert.ok(['product', 'quote'].includes(schema));
  const dir = join(services, schema + '-service/src/main/resources/db/migration');
  const files = readdirSync(dir).filter(file => /^V[\d_.]+__.*\.sql$/.test(file));
  const version = file => file.split('__')[0].slice(1).split(/[_.]/).map(Number);
  files.sort((a, b) => {
    const x = version(a), y = version(b);
    for (let i = 0; i < Math.max(x.length, y.length); i++) {
      const diff = (x[i] ?? 0) - (y[i] ?? 0);
      if (diff) return diff;
    }
    throw new Error('Duplicate migration version: ' + a);
  });
  return ['CREATE SCHEMA ' + schema + ';', ...files.map(file => readFileSync(join(dir, file), 'utf8'))].join('\n');
}

async function runScaleProfile(name) {
  const counts = profile(name);
  const net = 'quality-' + randomUUID();
  const docker = (args, input) => execFileSync('docker', args, {
    input, encoding: 'utf8', windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'], maxBuffer: 4000000,
  }).trim();
  const created = [];
  function start(alias, memory, ...args) {
    const id = docker(['run', '-d', '--network', net, '--network-alias', alias,
      '--memory', memory, '--cpus', '2', '--label', 'opencrm.quality=' + net, ...args]);
    assert.match(id, /^[a-f0-9]{64}$/);
    created.push(id);
    return id;
  }
  async function until(label, ready) {
    for (let i = 0; i < 90; i++) {
      if (ready()) return;
      await delay(1000);
    }
    throw new Error('Timed out waiting for ' + label);
  }
  const jarDir = join(services, 'crm-service/target');
  const jars = readdirSync(jarDir).filter(f => /^crm-service-.*\.jar$/.test(f));
  assert.equal(jars.length, 1, 'Package crm-service first');
  docker(['network', 'create', '--internal', net]);
  let crm;
  try {
    const pg = start('db', '384m', '-e', 'POSTGRES_DB=quality_scale', '-e', 'POSTGRES_PASSWORD=postgres',
      'postgres:16-alpine', '-c', 'shared_buffers=64MB', '-c', 'max_wal_size=512MB');
    start('cache', '96m', 'redis:7-alpine');
    const psql = ['exec', '-i', pg, 'psql', '-XqAt', '-U', 'postgres', '-d', 'quality_scale', '-v', 'ON_ERROR_STOP=1'];
    await until('PostgreSQL', () => {
      try { return docker(['exec', pg, 'pg_isready', '-h', '127.0.0.1']).includes('accepting connections'); }
      catch { return false; }
    });
    docker(psql, migrations('product') + '\n' + migrations('quote'));
    // This isolated service applies the CRM Flyway migrations, including schema placeholders.
    crm = start('crm', '640m', '-v', join(jarDir, jars[0]) + ':/app.jar:ro', '-e', 'DB_HOST=db',
      '-e', 'DB_NAME=quality_scale', '-e', 'DB_PASSWORD=postgres', '-e', 'SPRING_DATA_REDIS_HOST=cache',
      'maven:3.9-eclipse-temurin-25', 'java', '-Xmx256m', '-XX:ActiveProcessorCount=2', '-jar', '/app.jar',
      '--spring.profiles.active=dev', '--spring.jpa.show-sql=false', '--logging.level.com.opencrm=INFO',
      '--logging.level.org.hibernate.SQL=INFO', '--logging.level.org.hibernate.type.descriptor.sql.BasicBinder=INFO',
      '--spring.kafka.listener.auto-startup=false', '--opencrm.outbox.relay.enabled=false');
    const probe = () => {
      try { return docker(['exec', pg, 'wget', '-qO-', '-T', '4', 'http://crm:8081/actuator/health']).includes('"UP"'); }
      catch { return false; }
    };
    await until('CRM service', () => {
      if (docker(['inspect','-f','{{.State.Running}}',crm]) !== 'true') throw new Error('CRM stopped');
      return probe();
    });
    console.log('Seeding', name, 'in', net);
    const data = docker([...psql, ...names.flatMap((key, i) => ['-v', key + '=' + counts[i]])],
      readFileSync(join(root, 'performance/scale.sql'), 'utf8'));
    assert.equal(data, counts.join('|'));
    console.log('Verified counts', data);
    const query = 'SELECT count(*) FROM quote.quotes q JOIN quote.quote_line_items l ON l.quote_id=q.id ' +
      'JOIN product.products p ON p.sku=l.product_external_id WHERE q.id=1 AND p.list_price=l.list_price';
    assert.equal(Number(docker(psql, query)), counts[6] / counts[5]);
    console.log(docker(psql, 'EXPLAIN (ANALYZE, BUFFERS) ' + query));
    for (const entity of ['organizations','contacts','leads','deals']) {
      docker(['exec', pg, 'wget', '-qO-', 'http://crm:8081/api/v1/' + entity + '?page=0&size=20&sort=id,asc']);
    }
    const k6 = ['run', '--rm', '-i', '--network', net, '--memory', '192m', 'grafana/k6:1.0.0', 'run', '-q', '-'];
    docker(['stop', '-t', '5', pg]);
    assert.equal(docker(['inspect', '-f', '{{.State.Running}}', pg]), 'false');
    docker(['start', pg]);
    await until('CRM recovery', () => {
      try { return docker(['exec', pg, 'pg_isready', '-h', '127.0.0.1']).includes('accepting connections') && probe(); }
      catch { return false; }
    });
    assert.equal(Number(docker(psql, 'SELECT count(*) FROM quote.quote_line_items')), counts[6]);
    console.log('Database restart recovered, data retained');
    try {
      console.log(docker(k6, readFileSync(join(root, 'performance/k6/scale.js'), 'utf8')));
    } catch (error) {
      console.error(error.stdout, error.stderr);
      throw new Error('k6 checks or thresholds failed');
    }
  } catch (error) {
    if (crm) console.error(docker(['logs','--tail','15',crm]));
    throw error;
  } finally {
    for (const id of created.reverse()) {
      try { docker(['rm', '-fv', id]); } catch { console.error('Cleanup failed:', id); }
    }
    docker(['network','rm',net]);
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await runScaleProfile(process.argv[2] || 'small');
}

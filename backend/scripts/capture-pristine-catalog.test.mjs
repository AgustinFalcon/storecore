import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, existsSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import { catalogQuery, collect, publish } from './capture-pristine-catalog.mjs';

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'storecore-catalog-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const directory = join(root, 'backend/src/main/resources/db/migration');
  mkdirSync(directory, { recursive: true });
  writeFileSync(join(directory, 'V1__fixture.sql'), 'published fixture bytes');
  const env = { STORECORE_CATALOG_DISPOSABLE: 'pristine-pg16',
    STORECORE_CATALOG_PGHOST: 'localhost', STORECORE_CATALOG_PGPORT: '5432',
    STORECORE_CATALOG_PGDATABASE: 'disposable', STORECORE_CATALOG_PGUSER: 'observer',
    STORECORE_CATALOG_PGPASSWORD: 'secret-fixture', PATH: process.env.PATH,
    PGOPTIONS: '-c default_transaction_read_only=off', PGSERVICE: 'production',
    PSQLRC: '/untrusted', PGPASSWORD: 'unrelated-secret', GIT_DIR: '/untrusted' };
  const response = { format: 'storecore-pristine-catalog-v1',
    identity: { read_only: 'on', server_version_num: '160011' } };
  const calls = [];
  const execute = (command, args, options) => {
    calls.push({ command, args, options });
    return { status: 0, stdout: command === 'git'
      ? (args[0] === 'status' ? '' : 'a'.repeat(40)) : JSON.stringify(response) };
  };
  return { root, env, response, calls, execute };
}

test('collector isolates libpq environment, hashes migrations and keeps password off arguments/output', (t) => {
  const f = fixture(t);
  const evidence = collect(f.root, f.env, f.execute);
  const psql = f.calls.find((call) => call.command === 'psql');
  assert.equal(psql.options.shell, false);
  assert.equal(psql.options.env.PGPASSWORD, 'secret-fixture');
  for (const key of ['PGOPTIONS', 'PGSERVICE', 'PSQLRC']) assert.equal(psql.options.env[key], undefined);
  assert.equal(f.calls[0].options.env.GIT_DIR, undefined);
  assert.ok(psql.args.includes('-X'));
  assert.ok(psql.args.includes('--set=ON_ERROR_STOP=1'));
  assert.equal(psql.options.input, catalogQuery);
  assert.equal(evidence.migrations[0].sha256.length, 64);
  assert.ok(!JSON.stringify(psql.args).includes('secret-fixture'));
  assert.ok(!JSON.stringify(evidence).includes('secret-fixture'));
});

test('invalid acknowledgement, missing credentials and dirty checkout fail before psql', (t) => {
  for (const change of [ { STORECORE_CATALOG_DISPOSABLE: '' }, { STORECORE_CATALOG_PGPASSWORD: '' },
    { STORECORE_CATALOG_PGHOST: 'host dbname=other' } ]) {
    const f = fixture(t);
    assert.throws(() => collect(f.root, { ...f.env, ...change }, f.execute));
    assert.equal(f.calls.length, 0);
  }
  const f = fixture(t);
  assert.throws(() => collect(f.root, f.env, () => ({ status: 0, stdout: ' M tracked-file' })), /clean checkout/);
});

test('failure, malformed response, PG18 and writable transactions yield no evidence', (t) => {
  const f = fixture(t);
  for (const result of [ { status: 1, stderr: 'sensitive diagnostic' },
    { status: null, error: new Error('timeout') }, { status: 0, stdout: 'partial' },
    { status: 0, stdout: JSON.stringify({ ...f.response, identity: { read_only: 'on', server_version_num: '180001' } }) },
    { status: 0, stdout: JSON.stringify({ ...f.response, identity: { read_only: 'off', server_version_num: '160011' } }) } ]) {
    assert.throws(() => collect(f.root, f.env,
      (command, args, options) => command === 'psql' ? result : f.execute(command, args, options)));
  }
});

test('SQL bounds reads and never invokes application functions or mutation statements', () => {
  assert.match(catalogQuery, /BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;/);
  assert.match(catalogQuery, /BETWEEN 160000 AND 169999/);
  assert.match(catalogQuery, /\\gset/);
  assert.match(catalogQuery, /FROM public\.flyway_schema_history/);
  assert.doesNotMatch(catalogQuery, /\b(?:pg_authid|rolpassword|nextval|setval|INSERT|UPDATE|DELETE|GRANT|REVOKE|ALTER|CREATE|CALL|DO)\b/i);
  assert.doesNotMatch(catalogQuery, /public\.[a-z_]+\s*\(/i);
  assert.equal(catalogQuery.match(/\bCOMMIT;/g)?.length, 1);
});

test('checkout modification during catalog read rejects the receipt', (t) => {
  const f = fixture(t);
  let queried = false;
  assert.throws(() => collect(f.root, f.env, (command, args, options) => {
    if (command === 'git' && args[0] === 'status' && queried) return { status: 0, stdout: ' M changed-file' };
    const result = f.execute(command, args, options);
    if (command === 'psql') queried = true;
    return result;
  }), /Checkout changed/);
});

test('exclusive publication preserves existing receipt and writes verifiable checksum', (t) => {
  const f = fixture(t);
  const output = join(f.root, 'receipt');
  const evidence = collect(f.root, f.env, f.execute);
  publish(output, evidence);
  const before = readFileSync(join(output, 'catalog.json'), 'utf8');
  assert.deepEqual(JSON.parse(before), evidence);
  assert.equal(readFileSync(join(output, 'catalog.sha256'), 'utf8'),
    createHash('sha256').update(before).digest('hex') + '  catalog.json\n');
  assert.throws(() => publish(output, {}));
  assert.equal(readFileSync(join(output, 'catalog.json'), 'utf8'), before);
  assert.equal(existsSync(join(output, 'capture.pending')), false);
});

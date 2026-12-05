import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { ArtifactDecoder, ArtifactStatus, ArtifactProblem, ObjectIdentity, IdentityKind,
  BindingStatus, ArtifactReceipt, ReceiptTrust } from './catalog-artifact.mjs';
import { Coverage, ObjectKind } from './catalog-acl.mjs';

const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const commit = 'a'.repeat(40), base = 'b'.repeat(40), head = 'c'.repeat(40);
function fixture(change = () => {}) {
  const migration = Buffer.from('-- immutable migration\n'), executor = Buffer.from('offline executor');
  const raw = { commit, endpoint: { host: 'fixture.invalid', port: '5432', database: 'shop', observer: 'observer' },
    migrations: [{ name: 'V1__fixture.sql', sha256: hash(migration) }], catalog: {
      format: 'storecore-pristine-catalog-v1', scope: 'raw-pristine-observation-only',
      identity: { server_version_num: '160010', server_version: 'PostgreSQL 16', database: 'shop',
        session_user: 'observer', current_user: 'observer', snapshot: '1:2:', read_only: 'on' },
      roles: ['owner', 'observer'].map(rolname => ({ rolname, rolsuper: false, rolinherit: true, rolcreaterole: false,
        rolcreatedb: false, rolcanlogin: true, rolreplication: false, rolbypassrls: false })),
      memberships: null, database: { name: 'shop', owner: 'owner', acl: null },
      schemas: [{ name: 'public', owner: 'owner', acl: '{}' }],
      relations: [{ schema: 'public', name: 'a.b', relkind: 'r', owner: 'owner', acl: null,
        relrowsecurity: false, relforcerowsecurity: false },
      { schema: 'public', name: 'seq', relkind: 'S', owner: 'owner', acl: '{}',
        relrowsecurity: false, relforcerowsecurity: false }],
      columns: [{ schema: 'public', relation: 'a.b', attnum: 1, name: 'id', type: 'bigint', acl: '{}',
        attnotnull: true, attidentity: '', attgenerated: '', default_expression: null }],
      functions: [{ schema: 'public', name: 'f', arguments: 'arg numeric(10,2)', prokind: 'f',
        owner: 'owner', acl: null, prosecdef: true, proconfig: ['search_path=public, pg_temp'] },
      { schema: 'public', name: 'f', arguments: 'arg text', prokind: 'f', owner: 'owner',
        acl: '{}', prosecdef: false, proconfig: null }],
      default_acls: null, triggers: null, constraints: null, dependencies: null,
      flyway: [{ installed_rank: 1, version: '1', description: 'fixture', type: 'SQL',
        script: 'V1__fixture.sql', checksum: 123, installed_by: 'migrator', success: true }] },
    limitations: ['Raw observation only'] };
  change(raw);
  const catalogBytes = Buffer.from(JSON.stringify(raw) + '\n');
  return { raw, input: { catalogBytes, checksumBytes: Buffer.from(hash(catalogBytes) + '  catalog.json\n'),
    trustedReceipt: { runId: '47424025882', artifactId: '15888473398', artifactSha256: hash(catalogBytes),
      sourceCommit: commit, mergeCommit: commit, baseCommit: base, headCommit: head,
      mergeParents: [base, head], migrationExecutor: { identity: 'offline-executor', executableSha256: hash(executor) } },
    migrationBlobs: [{ name: 'V1__fixture.sql', bytes: migration }], executorBytes: executor } };
}
// This fixture helper stands for an external authenticated receipt provider.
// Production callers must establish that trust independently before translation.
const decode = input => new ArtifactDecoder().decode({ ...input,
  trustedReceipt: ArtifactReceipt.fromWire(input.trustedReceipt, ReceiptTrust.CallerAttestedExternalVerification) });
const identity = (kind, fields) => ObjectIdentity.fromWire({ kind: kind.label, ...fields });

test('source verification preserves original bytes, raw ACLs, metadata and exact tuple identities', () => {
  const { input } = fixture(), result = decode(input);
  assert.equal(result.status, ArtifactStatus.ConsistentSource);
  assert.equal(result.coverage, Coverage.Unknown);
  assert.deepEqual(result.originalBytes(), input.catalogBytes);
  const table = result.index.lookup(identity(IdentityKind.Relation, { schema: 'public', name: 'a.b' }));
  assert.equal(table.status, BindingStatus.Bound);
  assert.equal(table.row.aclRaw, null);
  assert.equal(table.row.kind, ObjectKind.Table);
  assert.equal(table.row.sourcePath, '$.catalog.relations[0]');
  assert.equal(table.row.digest, hash(input.catalogBytes));
  assert.equal(result.index.lookup(identity(IdentityKind.Schema, { name: 'public' })).row.aclRaw, '{}');
  assert.equal(result.index.lookup(identity(IdentityKind.Database, { name: 'shop' })).status, BindingStatus.Bound);
  const fn = result.index.lookup(identity(IdentityKind.Function, { schema: 'public', name: 'f', arguments: 'arg numeric(10,2)' }));
  assert.equal(fn.row.raw.prosecdef, true);
  assert.deepEqual(fn.row.raw.proconfig, ['search_path=public, pg_temp']);
  assert.equal(result.index.lookup(identity(IdentityKind.Column, { schema: 'public', relation: 'a.b', attnum: 1, name: 'id' })).status, BindingStatus.Bound);
  assert.equal(result.rawCatalog().catalog.flyway[0].checksum, 123);
});
test('absent trusted external receipt blocks self-consistent collector output', () => {
  const { input } = fixture(); delete input.trustedReceipt;
  assert.equal(decode(input).problem, ArtifactProblem.MissingProvenance);
  assert.equal(decode(input).index, null);
});
test('digest and provenance are independent; altered bytes, sidecars and receipts block', () => {
  for (const alter of [i => i.catalogBytes[0] = 32,
    i => i.checksumBytes = Buffer.from('0'.repeat(64) + '  catalog.json\n'),
    i => i.checksumBytes = Buffer.from(hash(i.catalogBytes) + '  ../catalog.json\n'),
    i => i.trustedReceipt.artifactSha256 = '0'.repeat(64),
    i => i.trustedReceipt.sourceCommit = base,
    i => i.trustedReceipt.mergeParents.reverse(),
    i => delete i.trustedReceipt.runId,
    i => delete i.trustedReceipt.migrationExecutor]) {
    const { input } = fixture(); alter(input);
    assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('exact function arguments and every column identity component participate in binding', () => {
  const { input } = fixture(), { index } = decode(input);
  for (const fields of [{ schema: 'public', name: 'f' }, { schema: 'public', name: 'f', arguments: 'numeric(10,2)' },
    { schema: 'public', name: 'f', arguments: 'arg numeric(10, 2)' }, { schema: 'other', name: 'f', arguments: 'arg text' }]) {
    assert.equal(index.lookup(identity(IdentityKind.Function, fields)).status, BindingStatus.Unknown);
  }
  for (const fields of [{ schema: 'public', relation: 'a.b', attnum: 2, name: 'id' },
    { schema: 'public', relation: 'a.b', attnum: 1, name: 'ID' },
    { schema: 'public', relation: 'a', attnum: 1, name: 'id' }]) {
    assert.equal(index.lookup(identity(IdentityKind.Column, fields)).status, BindingStatus.Unknown);
  }
});
test('duplicate identities and ambiguous column ordinals or names block the entire index', () => {
  for (const mutate of [r => r.catalog.functions.push({ ...r.catalog.functions[0] }),
    r => r.catalog.relations.push({ ...r.catalog.relations[0] }),
    r => r.catalog.columns.push({ ...r.catalog.columns[0], name: 'renamed' }),
    r => r.catalog.columns.push({ ...r.catalog.columns[0], attnum: 2 }),
    r => r.catalog.schemas.push({ ...r.catalog.schemas[0] })]) {
    const { input } = fixture(mutate);
    assert.equal(decode(input).problem, ArtifactProblem.AmbiguousIdentity);
    assert.equal(decode(input).index, null);
  }
});
test('PG18, unsupported versions/kinds, missing fields and orphan columns remain blocking Unknown', () => {
  for (const mutate of [r => r.catalog.identity.server_version_num = '180001',
    r => r.catalog.scope = 'future', r => r.catalog.relations[0].relkind = '?',
    r => r.catalog.functions[0].prokind = 'p', r => delete r.catalog.relations[0].acl,
    r => delete r.catalog.memberships, r => r.catalog.columns[0].relation = 'missing',
    r => r.catalog.identity.read_only = 'off', r => r.catalog.roles[0].rolsuper = 'false']) {
    const { input } = fixture(mutate); assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('migration and executor blobs must match immutable receipts and successful Flyway inventory', () => {
  for (const alter of [i => i.migrationBlobs[0].bytes[0] = 0, i => i.migrationBlobs = [],
    i => i.migrationBlobs.push(i.migrationBlobs[0]), i => i.executorBytes[0] = 0]) {
    const { input } = fixture(); alter(input); assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
  for (const mutate of [r => r.catalog.flyway[0].success = false,
    r => r.catalog.flyway[0].script = 'V2__other.sql', r => r.migrations[0].name = '../migration.sql',
    r => r.catalog.flyway.push({ ...r.catalog.flyway[0] })]) {
    const { input } = fixture(mutate); assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('invalid UTF8, NUL, lone surrogates and duplicate JSON keys cannot become valid evidence', () => {
  for (const name of ['a\0b', 'a\uD800b', 'a\uDC00b']) {
    const { input } = fixture(r => r.catalog.relations[0].name = name);
    assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
  for (const bytes of [Buffer.from([0xff]), Buffer.from('{"commit":"x","commit":"y"}'),
    Buffer.from('['.repeat(70) + ']'.repeat(70))]) {
    const { input } = fixture(); input.catalogBytes = bytes;
    input.checksumBytes = Buffer.from(hash(bytes) + '  catalog.json\n');
    input.trustedReceipt.artifactSha256 = hash(bytes);
    assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('valid unusual PostgreSQL identifiers and delimiter collisions preserve exact identity', () => {
  const { input } = fixture(r => { r.catalog.relations[0].name = 'a\n😀./"';
    r.catalog.columns[0].relation = 'a\n😀./"'; r.catalog.functions[0].arguments = ''; });
  const result = decode(input); assert.equal(result.status, ArtifactStatus.ConsistentSource);
  assert.equal(result.index.lookup(identity(IdentityKind.Relation, { schema: 'public', name: 'a\n😀./"' })).status, BindingStatus.Bound);
  assert.equal(result.index.lookup(identity(IdentityKind.Function, { schema: 'public', name: 'f', arguments: '' })).status, BindingStatus.Bound);
});
test('returned bytes, snapshots and rows cannot mutate later lookups', () => {
  const { input } = fixture(), result = decode(input);
  input.catalogBytes.fill(0); input.trustedReceipt.runId = 'changed';
  const copy = result.originalBytes(); copy.fill(0);
  const raw = result.rawCatalog(); raw.catalog.relations[0].acl = '{=r/owner}';
  const row = result.index.lookup(identity(IdentityKind.Relation, { schema: 'public', name: 'a.b' })).row;
  assert.equal(row.aclRaw, null);
  assert.throws(() => row.raw.acl = 'changed', TypeError);
  assert.equal(result.originalBytes()[0], 123);
  assert.equal(result.provenance.runId, '47424025882');
});
test('closed vocabularies and identity boundary never accept raw or forged identities', () => {
  for (const vocabulary of [ArtifactStatus, ArtifactProblem, IdentityKind, BindingStatus, ReceiptTrust]) {
    for (const value of Object.values(vocabulary)) assert.equal(vocabulary.fromWire(value.label), value);
    assert.equal(vocabulary.fromWire('future'), vocabulary.Unknown);
    assert.throws(() => new vocabulary(), TypeError);
    const original = vocabulary.Unknown;
    const replacement = Object.values(vocabulary).find(value => value !== original);
    try { assert.throws(() => { vocabulary.Unknown = replacement; }, TypeError); }
    finally { if (vocabulary.Unknown !== original) vocabulary.Unknown = original; }
    assert.equal(vocabulary.Unknown, original);
  }
  const base = Object.getPrototypeOf(IdentityKind), translator = base.fromWire;
  try {
    assert.throws(() => { base.fromWire = function (raw) { return raw === 'v' ? translator.call(this, 'r') : translator.call(this, raw); }; }, TypeError);
  } finally { if (base.fromWire !== translator) base.fromWire = translator; }
  assert.equal(IdentityKind.fromWire('future'), IdentityKind.Unknown);
  const { input: viewInput } = fixture(raw => { raw.catalog.relations[0].relkind = 'v'; });
  assert.equal(decode(viewInput).status, ArtifactStatus.Unknown);
  const { input } = fixture();
  assert.equal(decode(input).index.lookup({ kind: IdentityKind.Relation, schema: 'public', name: 'a.b' }).status, BindingStatus.Unknown);
});
test('untrusted wire receipts cannot authenticate themselves even with matching hashes', () => {
  const { input } = fixture();
  const trusted = ArtifactReceipt.fromWire(input.trustedReceipt, ReceiptTrust.CallerAttestedExternalVerification);
  const unknownReceipt = ArtifactReceipt.Unknown;
  try { assert.throws(() => { ArtifactReceipt.Unknown = trusted; }, TypeError); }
  finally { if (ArtifactReceipt.Unknown !== unknownReceipt) ArtifactReceipt.Unknown = unknownReceipt; }
  assert.equal(ArtifactReceipt.fromWire(input.trustedReceipt), unknownReceipt);
  for (const receipt of [input.trustedReceipt,
    ArtifactReceipt.fromWire(input.trustedReceipt),
    ArtifactReceipt.fromWire({ ...input.trustedReceipt, trust: 'CallerAttestedExternalVerification' }),
    Object.create(ArtifactReceipt.prototype)]) {
    assert.equal(new ArtifactDecoder().decode({ ...input, trustedReceipt: receipt }).problem, ArtifactProblem.MissingProvenance);
  }
});
test('missing observer/owner roles and schema identities block a source index', () => {
  for (const mutate of [r => r.catalog.roles = r.catalog.roles.filter(role => role.rolname !== 'observer'),
    r => r.catalog.schemas = null, r => r.catalog.functions[0].owner = 'missing',
    r => r.catalog.relations[0].name = 'x'.repeat(64)]) {
    const { input } = fixture(mutate); assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('oversized catalog and blob bytes are bounded before decoding or hashing', () => {
  const { input } = fixture();
  assert.equal(decode({ ...input, catalogBytes: new Uint8Array(32 * 1024 * 1024 + 1) }).status, ArtifactStatus.Unknown);
  assert.equal(decode({ ...input, executorBytes: new Uint8Array(8 * 1024 * 1024 + 1) }).status, ArtifactStatus.Unknown);
});
test('ancillary metadata stays raw but missing fields, unknown vocabulary and version mismatch block', () => {
  for (const mutate of [r => r.catalog.default_acls = [{ owner: 'owner', schema: 'public', defaclobjtype: '?', acl: '{}' }],
    r => r.catalog.constraints = [{}], r => r.catalog.dependencies = [{}], r => r.catalog.triggers = [{}],
    r => r.catalog.flyway[0].version = '2', r => r.catalog.columns[0].attidentity = '?']) {
    const { input } = fixture(mutate); assert.equal(decode(input).status, ArtifactStatus.Unknown);
  }
});
test('JSON grammar handles whitespace and escaped keys and rejects malformed syntax before any index', () => {
  const { input, raw } = fixture();
  for (const source of [JSON.stringify(raw, null, 2) + '\r\n', JSON.stringify(raw).replace('"commit"', '"co\\u006dmit"')]) {
    const bytes = Buffer.from(source);
    assert.equal(decode({ ...input, catalogBytes: bytes, checksumBytes: Buffer.from(hash(bytes) + '  catalog.json\n'),
      trustedReceipt: { ...input.trustedReceipt, artifactSha256: hash(bytes) } }).status, ArtifactStatus.ConsistentSource);
  }
  for (const source of ['{"commit":1,"co\\u006dmit":2}', '{"a":1,}', '{"a":[1,]}', '{"a":"\\x"}',
    '{"a":01}', '{"a":true}false', '{"a":1e999}', '\uFEFF' + JSON.stringify(raw)]) {
    const bytes = Buffer.from(source);
    assert.equal(decode({ ...input, catalogBytes: bytes, checksumBytes: Buffer.from(hash(bytes) + '  catalog.json\n'),
      trustedReceipt: { ...input.trustedReceipt, artifactSha256: hash(bytes) } }).status, ArtifactStatus.Unknown);
  }
});
test('known PG16 metadata cases remain observable without granting authority', () => {
  const { input } = fixture(r => {
    for (const relkind of ['p', 'i', 'I', 'c', 't']) r.catalog.relations.push({ ...r.catalog.relations[0], name: 'kind_' + relkind, relkind });
    r.catalog.default_acls = ['r', 'S', 'f', 'T', 'n'].map(defaclobjtype => ({ owner: 'owner', schema: null, defaclobjtype, acl: '{}' }));
    r.catalog.triggers = ['O', 'D', 'R', 'A'].map(tgenabled => ({ relation: 'a.b', name: 'trigger_' + tgenabled, tgenabled,
      tgdeferrable: false, tginitdeferred: false, tgisinternal: false, function_schema: 'public', function_name: 'f', function_arguments: '' }));
    r.catalog.constraints = ['c', 'f', 'p', 'u', 't', 'x'].map(contype => ({ relation: 'a.b', name: 'constraint_' + contype,
      contype, condeferrable: false, condeferred: false, convalidated: true, definition: 'opaque raw definition' }));
    r.catalog.dependencies = ['n', 'a', 'i', 'P', 'S', 'e', 'x'].map(deptype => ({ object: 'opaque object', referenced_object: 'opaque reference', deptype }));
    r.catalog.columns = ['a', 'd', ''].flatMap((attidentity, i) => ['', 's'].map((attgenerated, j) => ({ ...r.catalog.columns[0],
      attnum: 1 + 2 * i + j, name: 'col_' + i + '_' + j, attidentity, attgenerated })));
  });
  const result = decode(input);
  assert.equal(result.status, ArtifactStatus.ConsistentSource);
  assert.equal(result.coverage, Coverage.Unknown);
  assert.equal(result.index.lookup(identity(IdentityKind.Relation, { schema: 'public', name: 'kind_i' })).row.kind, ObjectKind.Unknown);
  assert.equal(result.rawCatalog().catalog.dependencies.length, 7);
});
test('numeric catalog lexemes cannot round into column ordinals, Flyway ranks or checksums', () => {
  for (const [key, original, lexemes] of [
    ['attnum', '1', ['1.0000000000000001', '1.0', '1e0', '10e-1']],
    ['installed_rank', '1', ['1.0000000000000001', '1.0', '1E+0']],
    ['checksum', '123', ['123.000000000000001', '123.0', '123e0', '-0']],
  ]) {
    for (const lexeme of lexemes) {
      const { input } = fixture();
      const source = input.catalogBytes.toString('utf8').replace(`"${key}":${original}`, `"${key}":${lexeme}`);
      const catalogBytes = Buffer.from(source);
      const result = decode({ ...input, catalogBytes, checksumBytes: Buffer.from(hash(catalogBytes) + '  catalog.json\n'),
        trustedReceipt: { ...input.trustedReceipt, artifactSha256: hash(catalogBytes) } });
      assert.equal(result.status, ArtifactStatus.Unknown, `${key}: ${lexeme}`);
      assert.equal(result.problem, ArtifactProblem.InvalidCatalog);
      assert.equal(result.index, null);
    }
  }
  for (const checksum of [-2147483648, 0, 2147483647]) {
    const { input } = fixture(raw => raw.catalog.flyway[0].checksum = checksum);
    assert.equal(decode(input).status, ArtifactStatus.ConsistentSource);
  }
});
test('checksum sidecar bytes must match exactly, including any leading BOM', () => {
  const { input } = fixture();
  for (const checksumBytes of [Buffer.concat([Buffer.from([0xef, 0xbb, 0xbf]), input.checksumBytes]),
    Buffer.from(input.checksumBytes.toString('utf8').replace('\n', '\r\n')),
    Buffer.concat([input.checksumBytes, Buffer.from('\n')])]) {
    const result = decode({ ...input, checksumBytes });
    assert.equal(result.status, ArtifactStatus.Unknown);
    assert.equal(result.problem, ArtifactProblem.Integrity);
    assert.equal(result.index, null);
  }
  assert.equal(decode(input).status, ArtifactStatus.ConsistentSource);
});

test('closed identity kind statics cannot redirect captured column identities', () => {
  const canonicalColumnKind = IdentityKind.Column;
  assert.throws(() => { IdentityKind.Column = { label: 'relation' }; }, TypeError);
  assert.equal(IdentityKind.Column, canonicalColumnKind);

  const { input } = fixture(raw => {
    raw.catalog.relations[0].acl = '{observer=r/owner}';
    raw.catalog.columns[0].acl = '{}';
  });
  const source = decode(input);
  assert.equal(source.status, ArtifactStatus.ConsistentSource);
  assert.equal(source.index.lookup(identity(IdentityKind.Relation, { schema: 'public', name: 'id' })).status,
    BindingStatus.Unknown);
});

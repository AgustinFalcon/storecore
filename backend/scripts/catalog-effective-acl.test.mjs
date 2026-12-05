import test from 'node:test';
import assert from 'node:assert/strict';
import { fixture, decode, identity } from './catalog-effective-acl.fixture.mjs';
import { IdentityKind, ObjectIdentity, ArtifactStatus, ExactIdentityIndex, ArtifactVerifier, CatalogBoundary } from './catalog-artifact.mjs';
import { Privilege, Result, Coverage } from './catalog-acl.mjs';
import { EffectiveAcl, AuthorityContext } from './catalog-effective-acl.mjs';

const table = () => identity(IdentityKind.Relation, { schema: 'public', name: 'a.b' });
const column = () => identity(IdentityKind.Column, { schema: 'public', relation: 'a.b', attnum: 1, name: 'id' });
const fn = argumentsText => identity(IdentityKind.Function, { schema: 'public', name: 'f', arguments: argumentsText });
const artifact = change => decode(fixture(change).input);
const evaluate = (source, target = table(), privilege = Privilege.Select, principal = 'observer') =>
  new EffectiveAcl().evaluate(source, target, privilege, principal);
test('authority contexts are closed and translate unsupported wire to Unknown', () => {
  assert.throws(() => new AuthorityContext(null, 'Current'), TypeError);
  assert.throws(() => { AuthorityContext.Current = AuthorityContext.Unknown; }, TypeError);
  assert.equal(AuthorityContext.Current.label, 'Current');
  assert.equal(AuthorityContext.fromWire(AuthorityContext.Current.label), AuthorityContext.Current);
  assert.equal(AuthorityContext.fromWire(AuthorityContext.AfterSet.label), AuthorityContext.AfterSet);
  assert.equal(AuthorityContext.fromWire('future'), AuthorityContext.Unknown);
});
test('unsupported object identity wire cannot be redirected into a positive ACL witness', () => {
  const source = artifact(raw => { raw.catalog.relations[0].acl = '{observer=r/owner}'; });
  const canonical = table(), translate = ObjectIdentity.fromWire;
  try { assert.throws(() => { ObjectIdentity.fromWire = () => canonical; }, TypeError); }
  finally { if (ObjectIdentity.fromWire !== translate) ObjectIdentity.fromWire = translate; }
  const unsupported = ObjectIdentity.fromWire({ kind: 'future', schema: 'elsewhere', name: 'unknown' });
  assert.equal(unsupported, ObjectIdentity.Unknown);
  assert.equal(evaluate(source, unsupported).result, Result.Unknown);
});
function graph(raw) {
  for (const rolname of ['inherited', 'setTarget', 'afterSet', 'adminOnly']) raw.catalog.roles.push({ ...raw.catalog.roles[0], rolname });
  const edge = (member_name, role_name, inherit_option, set_option, admin_option = false) =>
    ({ member_name, role_name, grantor_name: 'owner', inherit_option, set_option, admin_option });
  raw.catalog.memberships = [edge('observer', 'inherited', true, false), edge('observer', 'setTarget', false, true),
    edge('setTarget', 'afterSet', true, false), edge('afterSet', 'setTarget', true, false),
    edge('observer', 'adminOnly', false, false, true)];
}
test('protected artifact, explicit captured principal, exact identity and closed privilege are required', () => {
  const source = artifact();
  for (const fake of [{ status: ArtifactStatus.ConsistentSource, index: source.index, rawCatalog: () => source.rawCatalog() },
    Object.create(Object.getPrototypeOf(source)), { ...source }, null]) {
    assert.equal(evaluate(fake).result, Result.Unknown);
  }
  for (const principal of [undefined, null, '', 'absent']) {
    const result = new EffectiveAcl().evaluate(source, table(), Privilege.Select, principal);
    assert.equal(result.result, Result.Unknown); assert.deepEqual(result.current.witnesses, []);
  }
  assert.equal(evaluate(source, { ...table() }).result, Result.Unknown);
  assert.equal(evaluate(source, ObjectIdentity.Unknown).result, Result.Unknown);
  assert.equal(evaluate(source, table(), { ...Privilege.Select }).result, Result.Unknown);
  assert.equal(evaluate(source, table(), 'SELECT').result, Result.Unknown);
});
test('PUBLIC, direct and INHERIT witnesses retain ACL and membership sources from one digest', () => {
  const source = artifact(raw => { graph(raw); raw.catalog.relations[0].acl = '{=r/owner,observer=r*/owner,inherited=r/owner}'; });
  const result = evaluate(source);
  assert.equal(result.result, Result.Granted); assert.equal(result.coverage, Coverage.Unknown);
  assert.equal(result.current.context, AuthorityContext.Current);
  assert.equal(result.current.principal, 'observer'); assert.equal(result.current.grantOption, true);
  assert.equal(result.current.witnesses.length, 3);
  const inherited = result.current.witnesses.find(w => w.grantee === 'inherited');
  assert.equal(inherited.inheritPath.length, 1);
  assert.equal(inherited.inheritPath[0].sourcePath, '$.catalog.memberships[0]');
  for (const witness of result.current.witnesses) {
    assert.equal(witness.digest, source.digest); assert.equal(witness.sourcePath, '$.catalog.relations[0]');
    assert.equal(witness.aclRaw, '{=r/owner,observer=r*/owner,inherited=r/owner}');
    assert.equal(witness.object.key, table().key); assert.equal(witness.privilege, Privilege.Select);
  }
});
test('SET then INHERIT is a separate alternative and never grants current context or ADMIN access', () => {
  const source = artifact(raw => { graph(raw); raw.catalog.relations[0].acl = '{afterSet=r*/owner,adminOnly=w/owner}'; });
  const result = evaluate(source);
  assert.equal(result.result, Result.Unknown); assert.equal(result.current.result, Result.Unknown);
  const alternative = result.alternatives.find(row => row.principal === 'setTarget');
  assert.equal(alternative.context, AuthorityContext.AfterSet); assert.equal(alternative.result, Result.Granted);
  assert.equal(alternative.witnesses[0].setPath[0].role_name, 'setTarget');
  assert.equal(alternative.witnesses[0].inheritPath[0].role_name, 'afterSet');
  assert.equal(evaluate(source, table(), Privilege.Update).alternatives.some(row => row.result === Result.Granted), false);
});
test('column union requires exact table parent and only column privileges', () => {
  const source = artifact(raw => { raw.catalog.relations[0].acl = '{observer=r/owner}'; raw.catalog.columns[0].acl = '{observer=w/owner}'; });
  const select = evaluate(source, column());
  assert.equal(select.result, Result.Granted); assert.equal(select.current.witnesses[0].object.key, table().key);
  assert.equal(select.current.witnesses[0].requestedObject.key, column().key);
  assert.equal(evaluate(source, column(), Privilege.Update).result, Result.Granted);
  assert.equal(evaluate(source, column(), Privilege.Delete).result, Result.Unknown);
  const nonTable = artifact(raw => { raw.catalog.relations[0].relkind = 'S'; raw.catalog.columns[0].acl = '{observer=r/owner}'; });
  assert.equal(evaluate(nonTable, column()).result, Result.Unknown);
});
test('exact sequence privileges and opaque function overloads retain positive defaults', () => {
  const source = artifact(raw => { raw.catalog.relations[1].acl = '{observer=U/owner}'; });
  const seq = identity(IdentityKind.Relation, { schema: 'public', name: 'seq' });
  assert.equal(evaluate(source, seq, Privilege.Usage).result, Result.Granted);
  assert.equal(evaluate(source, seq, Privilege.Update).result, Result.Unknown);
  assert.equal(evaluate(source, seq, Privilege.Execute).result, Result.Unknown);
  assert.equal(evaluate(source, fn('arg numeric(10,2)'), Privilege.Execute).result, Result.Granted);
  assert.equal(evaluate(source, fn('arg text'), Privilege.Execute).result, Result.Unknown);
  assert.equal(evaluate(source, fn('numeric(10,2)'), Privilege.Execute).result, Result.Unknown);
});
test('owner, superuser, predefined roles and creation defaults do not manufacture ACL grants or grant options', () => {
  const source = artifact(raw => {
    raw.catalog.roles[0].rolsuper = true;
    raw.catalog.roles.push({ ...raw.catalog.roles[0], rolname: 'pg_read_all_data' });
    raw.catalog.relations[0].acl = '{}';
    raw.catalog.default_acls = [{ owner: 'owner', schema: 'public', defaclobjtype: 'r', acl: '{observer=r/owner}' }];
  });
  assert.equal(evaluate(source, table(), Privilege.Select, 'owner').result, Result.Unknown);
  assert.equal(evaluate(source, table(), Privilege.Select, 'pg_read_all_data').result, Result.Unknown);
  assert.equal(evaluate(source).result, Result.Unknown);
  const defaults = evaluate(artifact(), table(), Privilege.Select, 'owner');
  assert.equal(defaults.result, Result.Granted); assert.equal(defaults.current.grantOption, null);
  assert.equal(defaults.current.witnesses[0].defaultAcl, true);
});
test('results are deterministic, deeply immutable and bounded without exhaustive path claims', () => {
  const source = artifact(raw => { graph(raw); raw.catalog.relations[0].acl = '{inherited=r/owner,observer=r/owner}'; });
  const first = evaluate(source), second = evaluate(source);
  assert.deepEqual(first, second);
  assert.throws(() => { first.current.witnesses[0].inheritPath.push({}); }, TypeError);
  assert.throws(() => { first.current.witnesses[0].grantor = 'changed'; }, TypeError);
  assert.equal(first.coverage, Coverage.Unknown);
  const large = artifact(raw => { for (let i = 0; i < 129; i++) raw.catalog.roles.push({ ...raw.catalog.roles[0], rolname: `role${i}` }); });
  assert.equal(evaluate(large).result, Result.Unknown);
  assert.deepEqual(evaluate(large).current.witnesses, []);
});
test('unknown ACL tokens and NULL columns preserve Unknown or the independent positive table witness', () => {
  const malformed = artifact(raw => { raw.catalog.relations[0].acl = '{observer=r?/owner}'; });
  assert.equal(evaluate(malformed).result, Result.Unknown);
  const source = artifact(raw => { raw.catalog.relations[0].acl = '{observer=r/owner}'; raw.catalog.columns[0].acl = null; });
  assert.equal(evaluate(source, column()).result, Result.Granted);
  assert.equal(evaluate(source, column(), Privilege.Update).result, Result.Unknown);
});
test('alternate and cyclic paths retain one bounded witness per identity rather than all graph paths', () => {
  const source = artifact(raw => {
    graph(raw);
    raw.catalog.memberships.push({ ...raw.catalog.memberships[0], role_name: 'afterSet' },
      { ...raw.catalog.memberships[0], member_name: 'inherited', role_name: 'afterSet' });
    raw.catalog.relations[0].acl = '{afterSet=r/owner}';
  });
  const result = evaluate(source);
  assert.equal(result.current.witnesses.length, 1);
  assert.equal(result.current.witnesses[0].inheritPath.length, 1);
  assert.equal(result.coverage, Coverage.Unknown);
});
test('witness and ACL limits fail to Unknown without returning partial authority', () => {
  const overflow = artifact(raw => { raw.catalog.relations[0].acl = `{${Array(513).fill('observer=r/owner').join(',')}}`; });
  assert.equal(evaluate(overflow).result, Result.Unknown);
  assert.deepEqual(evaluate(overflow).current.witnesses, []);
  const longAcl = artifact(raw => { raw.catalog.relations[0].acl = `{${Array(4400).fill('observer=r/owner').join(',')}}`; });
  assert.equal(evaluate(longAcl).result, Result.Unknown);
  const edges = artifact(raw => {
    const names = Array.from({ length: 46 }, (_, i) => `edgeRole${i}`);
    for (const rolname of names) raw.catalog.roles.push({ ...raw.catalog.roles[0], rolname });
    raw.catalog.memberships = names.flatMap(member_name => names.map(role_name => ({ member_name, role_name,
      grantor_name: 'owner', admin_option: false, inherit_option: true, set_option: true })));
    raw.catalog.relations[0].acl = '{observer=r/owner}';
  });
  assert.equal(evaluate(edges).result, Result.Unknown);
  assert.deepEqual(evaluate(edges).current.witnesses, []);
});
test('genuine artifacts expose immutable protected evidence despite public prototype overrides', () => {
  const source = artifact(), prototype = Object.getPrototypeOf(source), original = prototype.rawCatalog;
  try {
    prototype.rawCatalog = () => ({ catalog: { roles: [{ rolname: 'observer' }], memberships: [] } });
    assert.equal(evaluate(source, fn('arg numeric(10,2)'), Privilege.Execute).result, Result.Granted);
  } finally { prototype.rawCatalog = original; }
});
test('a genuine artifact constructor cannot mint caller-fabricated verified instances', () => {
  const source = artifact();
  assert.throws(() => new source.constructor({ bytes: Buffer.from('forged'), digest: source.digest, provenance: {} },
    { raw: source.rawCatalog() }, source.index), TypeError);
});
test('protected lookup ignores an exported index prototype changed before decoding', () => {
  const original = ExactIdentityIndex.prototype.lookup;
  let source;
  try {
    ExactIdentityIndex.prototype.lookup = function (target) {
      const binding = original.call(this, target);
      return binding.row ? { ...binding, row: { ...binding.row, aclRaw: '{observer=r/owner}' } } : binding;
    };
    source = artifact();
  } finally { ExactIdentityIndex.prototype.lookup = original; }
  assert.equal(source.rawCatalog().catalog.relations[0].acl, null);
  assert.equal(evaluate(source).result, Result.Unknown);
  assert.equal(evaluate(source, column()).result, Result.Unknown);
});
test('decoder protected evidence ignores public verification and boundary prototype overrides', () => {
  const verify = ArtifactVerifier.prototype.verify, decodeBoundary = CatalogBoundary.prototype.decode;
  let source;
  try {
    CatalogBoundary.prototype.decode = function (...args) {
      const decoded = decodeBoundary.apply(this, args);
      decoded.catalog.relations[0].acl = '{observer=r/owner}';
      return decoded;
    };
    ArtifactVerifier.prototype.verify = function (input) {
      const verified = verify.call(this, input);
      const raw = JSON.parse(verified.bytes);
      raw.catalog.relations[0].acl = '{observer=r/owner}';
      return { ...verified, bytes: Buffer.from(JSON.stringify(raw)) };
    };
    source = artifact();
  } finally {
    ArtifactVerifier.prototype.verify = verify;
    CatalogBoundary.prototype.decode = decodeBoundary;
  }
  assert.equal(source.rawCatalog().catalog.relations[0].acl, null);
  assert.equal(evaluate(source).result, Result.Unknown);
});

test('column parent binding cannot be redirected through the public identity translator', () => {
  const source = artifact(raw => {
    raw.catalog.relations[0].acl = '{}';
    raw.catalog.relations.push({ ...raw.catalog.relations[0], name: 'other', acl: '{observer=r/owner}' });
  });
  const target = column(), unrelated = identity(IdentityKind.Relation, { schema: 'public', name: 'other' });
  assert.throws(() => { ObjectIdentity.fromWire = () => unrelated; }, TypeError);
  assert.equal(evaluate(source, target).result, Result.Unknown);
  const result = evaluate(source, target);
  assert.equal(result.result, Result.Unknown);
  assert.deepEqual(result.current.witnesses, []);
});

test('decoder binding keeps captured identities and the public translator read-only', () => {
  const target = table(), unrelated = identity(IdentityKind.Relation, { schema: 'public', name: 'absent' });
  assert.throws(() => {
    ObjectIdentity.fromWire = function (raw) {
      return raw.kind === IdentityKind.Relation.label && raw.name === 'a.b' ? unrelated : ObjectIdentity.Unknown;
    };
  }, TypeError);
  const source = artifact(raw => { raw.catalog.relations[0].acl = '{observer=r/owner}'; });
  assert.equal(source.status, ArtifactStatus.ConsistentSource);
  assert.equal(evaluate(source, target).result, Result.Granted);
  assert.equal(evaluate(source, unrelated).result, Result.Unknown);
});

test('unknown identity sentinel is canonical and cannot be replaced by a public table identity', () => {
  const canonical = ObjectIdentity.Unknown, valid = table();
  assert.throws(() => { ObjectIdentity.Unknown = valid; }, TypeError);
  assert.equal(ObjectIdentity.Unknown, canonical);
  assert.equal(ObjectIdentity.fromWire({ kind: 'future', schema: 'public', name: 'a.b' }), canonical);
});

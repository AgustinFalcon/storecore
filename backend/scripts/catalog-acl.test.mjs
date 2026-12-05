import test from 'node:test';
import assert from 'node:assert/strict';
import { Acl, ObjectKind, Privilege, Result, Coverage, Reachability } from './catalog-acl.mjs';

const acl = (wire, kind = ObjectKind.Table) => Acl.fromWire(wire, kind, 'owner');
const pgArray = item => '{"' + item.replaceAll('\\', '\\\\').replaceAll('"', '\\"') + '"}';
test('impossible PostgreSQL text in ACL identifiers and owners cannot yield grants', () => {
  for (const invalid of ['own\0er', 'own\uD800er', 'own\uDC00er']) {
    assert.equal(acl(pgArray('=r/"' + invalid + '"')).evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
    assert.equal(acl(pgArray('"' + invalid + '"=r/owner')).evaluate([invalid], Privilege.Select).result, Result.Unknown);
    assert.equal(Acl.fromWire(null, ObjectKind.Table, invalid).evaluate([invalid], Privilege.Select).result, Result.Unknown);
    assert.equal(acl('{=r/owner}').evaluate([invalid], Privilege.Select).result, Result.Unknown);
  }
  const valid = 'new\nline\u{1F600}';
  assert.equal(acl(pgArray('"' + valid + '"=r/owner')).evaluate([valid], Privilege.Select).result, Result.Granted);
  assert.equal(acl('{=r/owner}').evaluate(['runtime'], Privilege.Select).result, Result.Granted);
});
test('impossible role text invalidates graph input and requested identities', () => {
  const edge = { member_name: 'runtime', role_name: 'reader', grantor_name: 'owner',
    inherit_option: true, set_option: true, admin_option: false };
  for (const invalid of ['bad\0role', 'bad\uD800role', 'bad\uDC00role']) {
    for (const key of ['member_name', 'role_name', 'grantor_name']) {
      assert.deepEqual(Reachability.fromWire([{ ...edge, [key]: invalid }]).forIdentity('runtime').inherited, []);
    }
    assert.deepEqual(Reachability.fromWire([edge]).forIdentity(invalid).inherited, []);
  }
});
test('closed vocabularies translate known cases and reject unrecognized wire', () => {
  for (const vocabulary of [ObjectKind, Privilege, Result, Coverage]) {
    for (const value of Object.values(vocabulary)) assert.equal(vocabulary.fromWire(value.label), value);
    for (const unknown of [undefined, null, {}, 'future']) assert.equal(vocabulary.fromWire(unknown), vocabulary.Unknown);
    assert.throws(() => new vocabulary(), /Closed vocabulary/);
  }
});
test('closed ACL cases cannot be replaced to forge grants or complete coverage', () => {
  for (const [vocabulary, name, replacement] of [
    [ObjectKind, 'Database', ObjectKind.Table], [Privilege, 'Unknown', Privilege.Select],
    [Result, 'Unknown', Result.Granted], [Coverage, 'Unknown', Coverage.Complete],
  ]) {
    const original = vocabulary[name];
    try { assert.throws(() => { vocabulary[name] = replacement; }, TypeError); }
    finally { if (vocabulary[name] !== original) vocabulary[name] = original; }
    assert.equal(vocabulary[name], original);
  }
  assert.equal(ObjectKind.fromWire('future'), ObjectKind.Unknown);
  assert.equal(Privilege.fromWire('future'), Privilege.Unknown);
  assert.equal(Acl.fromWire('{observer=r/owner}', ObjectKind.Table, 'owner')
    .evaluate(['observer'], Privilege.fromWire('future')).result, Result.Unknown);
  const { result, coverage } = Acl.fromWire('unsupported', ObjectKind.Table, 'owner')
    .evaluate(['observer'], Privilege.Select);
  assert.equal(result, Result.Unknown); assert.equal(coverage, Coverage.Unknown);
});
test('NULL defaults and empty ACL are distinct, including owner self revocation', () => {
  assert.equal(acl(null).evaluate(['owner'], Privilege.Select).result, Result.Granted);
  assert.equal(acl('{}').evaluate(['owner'], Privilege.Select).result, Result.Unknown);
  assert.equal(acl(null, ObjectKind.Function).evaluate(['runtime'], Privilege.Execute).result, Result.Granted);
  assert.equal(acl('{}', ObjectKind.Function).evaluate(['runtime'], Privilege.Execute).result, Result.Unknown);
  assert.equal(acl(null, ObjectKind.Column).evaluate(['owner'], Privilege.Select).result, Result.Unknown);
  assert.equal(acl(null).evaluate(['owner'], Privilege.Select).grantOption, null);
  assert.equal(acl('{}').evaluate(['owner'], Privilege.Select).paths.length, 0);
});
test('array quoting and ACL identifier quoting preserve special characters and PUBLIC distinction', () => {
  const item = '"a,=/\\b"=r*/"gr""antor"';
  const encoded = '{' + JSON.stringify(item) + '}';
  const parsed = acl(encoded);
  const answer = parsed.evaluate(['a,=/\\b'], Privilege.Select);
  assert.equal(answer.result, Result.Granted);
  assert.equal(answer.grantOption, true);
  assert.equal(answer.paths[0].grantor, 'gr"antor');
  assert.equal(acl('{"\\"PUBLIC\\"=r/owner"}').evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
  assert.equal(acl('{=r/owner}').evaluate(['runtime'], Privilege.Select).result, Result.Granted);
});
test('unknown, absent, unsupported and malformed ACL evidence cannot deny', () => {
  for (const wire of [undefined, '{runtime=z/owner}', '{runtime=X/owner}', '{runtime=r**/owner}', '[1:1]={runtime=r/owner}', '{runtime=r/owner,}']) {
    assert.equal(acl(wire).evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
  }
  assert.equal(Acl.fromWire('{}', ObjectKind.Unknown, 'owner').evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
  assert.equal(Privilege.fromWire('future'), Privilege.Unknown);
  assert.equal(ObjectKind.fromWire('future'), ObjectKind.Unknown);
});
test('sequence and database defaults are kind-specific; explicit entries replace defaults', () => {
  assert.equal(acl(null, ObjectKind.Database).evaluate(['runtime'], Privilege.Connect).result, Result.Granted);
  assert.equal(acl(null, ObjectKind.Schema).evaluate(['runtime'], Privilege.Usage).result, Result.Unknown);
  assert.equal(acl(null, ObjectKind.Sequence).evaluate(['owner'], Privilege.Update).result, Result.Granted);
  assert.equal(acl('{runtime=r/owner}', ObjectKind.Function).evaluate(['runtime'], Privilege.Execute).result, Result.Unknown);
  assert.equal(acl('{runtime=X/owner}', ObjectKind.Function).evaluate(['other'], Privilege.Execute).result, Result.Unknown);
});
test('INHERIT and SET edges are independent, cycles terminate and ordering is stable', () => {
  const edges = [
    { member_name: 'runtime', role_name: 'reader', inherit_option: true, set_option: false, admin_option: false },
    { member_name: 'reader', role_name: 'runtime', inherit_option: true, set_option: true, admin_option: false },
    { member_name: 'runtime', role_name: 'writer', inherit_option: false, set_option: true, admin_option: true },
  ];
  const graph = Reachability.fromWire(edges);
  assert.deepEqual(graph.forIdentity('runtime').inherited.map(p => p.identity), ['reader', 'runtime']);
  assert.deepEqual(graph.forIdentity('runtime').settable.map(p => p.identity), ['runtime', 'writer']);
  assert.deepEqual(graph.forIdentity('runtime'), Reachability.fromWire([...edges].reverse()).forIdentity('runtime'));
  assert.equal(Reachability.fromWire([{}]).forIdentity('runtime').coverage, Coverage.Unknown);
});

test('adversarial syntax and wrong-kind queries fail closed without partial grants', () => {
  for (const wire of ['{NULL}', '{"runtime=r/owner"', '{runtime=r}', '{runtime=r/}',
    '{runtime=r/owner}junk', '{runtime=r/owner,other=z/owner}', '{{runtime=r/owner}}',
    '{"\\"unclosed=r/owner"}', '{"\\"\\"=r/owner"}', '{runtime=r/owner/other}']) {
    assert.equal(acl(wire).evaluate(['runtime'], Privilege.Select).result, Result.Unknown, wire);
  }
  assert.equal(acl('{}').evaluate(['runtime'], Privilege.Execute).result, Result.Unknown);
  assert.equal(acl('{=r/owner}').evaluate([], Privilege.Select).result, Result.Unknown);
  assert.equal(Acl.fromWire(null, ObjectKind.Table, undefined).evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
});

test('ordinary privileges and grant options are distinct; returned evidence cannot mutate evaluator', () => {
  const parsed = acl('{runtime=rw*/grantor}');
  const read = parsed.evaluate(['runtime'], Privilege.Select);
  assert.equal(read.result, Result.Granted);
  assert.equal(read.grantOption, null);
  assert.equal(parsed.evaluate(['runtime'], Privilege.Update).grantOption, true);
  assert.equal(parsed.evaluate(['grantor'], Privilege.Select).result, Result.Unknown);
  read.paths[0].grantee = 'other';
  assert.equal(parsed.evaluate(['runtime'], Privilege.Select).result, Result.Granted);
  assert.equal(read.coverage, Coverage.Unknown);
  assert.throws(() => new Result(), /Closed vocabulary/);
});

test('column-kind ACL cannot create relation-only privileges', () => {
  assert.equal(acl('{runtime=r/owner}', ObjectKind.Column).evaluate(['runtime'], Privilege.Select).result, Result.Granted);
  assert.equal(acl('{}', ObjectKind.Column).evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
  assert.equal(acl('{runtime=d/owner}', ObjectKind.Column).evaluate(['runtime'], Privilege.Select).result, Result.Unknown);
  assert.equal(acl('{}', ObjectKind.Column).evaluate(['runtime'], Privilege.Delete).result, Result.Unknown);
});

test('ADMIN-only edges confer no access and SET-then-INHERIT is not current inheritance', () => {
  const edge = (member_name, role_name, inherit_option, set_option) =>
    ({ member_name, role_name, inherit_option, set_option, admin_option: true });
  const graph = Reachability.fromWire([
    edge('runtime', 'admin', false, false), edge('runtime', 'switch', false, true),
    edge('switch', 'reader', true, false), edge('runtime', 'read', true, false),
    edge('read', 'reader', true, true),
  ]);
  const result = graph.forIdentity('runtime');
  assert.deepEqual(result.inherited.map(p => p.identity), ['read', 'reader', 'runtime']);
  assert.deepEqual(result.settable.map(p => p.identity), ['runtime', 'switch']);
  assert.deepEqual(graph.forIdentity('switch').inherited.map(p => p.identity), ['reader', 'switch']);
  assert.equal(Reachability.fromWire(null).forIdentity('runtime').coverage, Coverage.Unknown);
  assert.equal(Reachability.fromWire([edge('runtime', 'admin', 'true', false)]).forIdentity('runtime').inherited.length, 0);
});

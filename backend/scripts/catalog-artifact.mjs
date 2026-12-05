import { createHash } from 'node:crypto';
import { Coverage, ObjectKind } from './catalog-acl.mjs';
const token = Symbol('closed artifact vocabulary');
class ClosedValue {
  constructor(key, label) {
    if (key !== token) throw new TypeError('Closed vocabulary');
    this.label = label; Object.freeze(this);
  }
  static fromWire(raw) { return Object.values(this).find(value => value.label === raw) ?? this.Unknown; }
}
Object.freeze(ClosedValue);
export class ArtifactStatus extends ClosedValue {
  static ConsistentSource = new ArtifactStatus(token, 'ConsistentSource');
  static Unknown = new ArtifactStatus(token, 'Unknown');
}
Object.freeze(ArtifactStatus);
export class ArtifactProblem extends ClosedValue {
  static MissingProvenance = new ArtifactProblem(token, 'MissingProvenance');
  static Integrity = new ArtifactProblem(token, 'Integrity');
  static InvalidCatalog = new ArtifactProblem(token, 'InvalidCatalog');
  static AmbiguousIdentity = new ArtifactProblem(token, 'AmbiguousIdentity');
  static Unsupported = new ArtifactProblem(token, 'Unsupported');
  static MigrationMismatch = new ArtifactProblem(token, 'MigrationMismatch');
  static MissingIdentity = new ArtifactProblem(token, 'MissingIdentity');
  static Unknown = new ArtifactProblem(token, 'Unknown');
}
Object.freeze(ArtifactProblem);
export class BindingStatus extends ClosedValue {
  static Bound = new BindingStatus(token, 'Bound');
  static Unknown = new BindingStatus(token, 'Unknown');
}
Object.freeze(BindingStatus);
export class IdentityKind extends ClosedValue {
  static Database = new IdentityKind(token, 'database');
  static Schema = new IdentityKind(token, 'schema');
  static Relation = new IdentityKind(token, 'relation');
  static Column = new IdentityKind(token, 'column');
  static Function = new IdentityKind(token, 'function');
  static Unknown = new IdentityKind(token, 'Unknown');
}
Object.freeze(IdentityKind);
export class ReceiptTrust extends ClosedValue {
  static CallerAttestedExternalVerification = new ReceiptTrust(token, 'CallerAttestedExternalVerification');
  static Unknown = new ReceiptTrust(token, 'Unknown');
}
Object.freeze(ReceiptTrust);
export class ArtifactReceipt {
  constructor(key, wire) {
    if (key !== token) throw new TypeError('Use ArtifactReceipt.fromWire');
    this.wire = wire; receipts.add(this); Object.freeze(this);
  }
  // Explicit caller assertion, not authentication performed by this module.
  // Only pass CallerAttestedExternalVerification after a separate trusted-source verification.
  static fromWire(raw, trust = ReceiptTrust.Unknown) {
    try {
      if (trust !== ReceiptTrust.CallerAttestedExternalVerification) return this.Unknown;
      requireThat(raw && numericId(raw.runId) && numericId(raw.artifactId) && digest(raw.artifactSha256) &&
        [raw.sourceCommit, raw.mergeCommit, raw.baseCommit, raw.headCommit].every(sha));
      requireThat(Array.isArray(raw.mergeParents) && raw.mergeParents.length === 2 && raw.mergeParents.every(sha));
      requireThat(text(raw.migrationExecutor?.identity) && raw.migrationExecutor.identity.length > 0 &&
        raw.migrationExecutor.identity.length <= 1024 && digest(raw.migrationExecutor.executableSha256));
      // Copy only bounded known fields. Do not clone arbitrary caller graphs.
      const wire = { runId: raw.runId, artifactId: raw.artifactId, artifactSha256: raw.artifactSha256,
        sourceCommit: raw.sourceCommit, mergeCommit: raw.mergeCommit, baseCommit: raw.baseCommit, headCommit: raw.headCommit,
        mergeParents: [...raw.mergeParents], migrationExecutor: { identity: raw.migrationExecutor.identity,
          executableSha256: raw.migrationExecutor.executableSha256 } };
      return new ArtifactReceipt(token, freeze(wire));
    } catch { return this.Unknown; }
  }
}
const receipts = new WeakSet();
const unknownReceipt = new ArtifactReceipt(token, null);
Object.defineProperty(ArtifactReceipt, 'Unknown', { value: unknownReceipt, enumerable: true });
Object.freeze(ArtifactReceipt);
export class ObjectIdentity {
  constructor(key, kind, parts) {
    if (key !== token) throw new TypeError('Use ObjectIdentity.fromWire');
    this.kind = kind; this.key = parts === null ? null : JSON.stringify([kind.label, ...parts]);
    identities.add(this); Object.freeze(this);
  }
  static fromWire(raw) {
    return decodeObjectIdentity(raw);
  }
}
const identities = new WeakSet();
const unknownObjectIdentity = new ObjectIdentity(token, IdentityKind.Unknown, null);
Object.defineProperty(ObjectIdentity, 'Unknown', { value: unknownObjectIdentity, enumerable: true });
Object.freeze(ObjectIdentity);
const identityKindsByWire = new Map([
  ['database', IdentityKind.Database], ['schema', IdentityKind.Schema], ['relation', IdentityKind.Relation],
  ['column', IdentityKind.Column], ['function', IdentityKind.Function]
]);
function decodeObjectIdentity(raw) {
  try {
    const kind = identityKindsByWire.get(raw?.kind) ?? IdentityKind.Unknown;
    let parts;
    if (kind === IdentityKind.Database || kind === IdentityKind.Schema) parts = [name(raw.name)];
    else if (kind === IdentityKind.Relation) parts = [name(raw.schema), name(raw.name)];
    else if (kind === IdentityKind.Column) {
      requireThat(Number.isInteger(raw.attnum) && raw.attnum > 0 && raw.attnum <= 32767);
      parts = [name(raw.schema), name(raw.relation), raw.attnum, name(raw.name)];
    } else if (kind === IdentityKind.Function) {
      requireThat(text(raw.arguments)); parts = [name(raw.schema), name(raw.name), raw.arguments];
    } else return unknownObjectIdentity;
    return new ObjectIdentity(token, kind, parts);
  } catch { return unknownObjectIdentity; }
}

const MAX_CATALOG = 32 * 1024 * 1024, MAX_BLOB = 8 * 1024 * 1024;
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const text = raw => typeof raw === 'string' && raw.length <= 1024 * 1024 && !raw.includes('\0') && raw.isWellFormed();
const named = raw => text(raw) && raw.length > 0 && Buffer.byteLength(raw, 'utf8') <= 63;
const name = raw => { requireThat(named(raw)); return raw; };
const digest = raw => typeof raw === 'string' && /^[a-f0-9]{64}$/.test(raw);
const sha = raw => typeof raw === 'string' && /^[a-f0-9]{40}$/.test(raw);
const numericId = raw => typeof raw === 'string' && /^[1-9][0-9]{0,29}$/.test(raw);
const migrationName = raw => typeof raw === 'string' && raw.length <= 255 && /^V[0-9]+(?:\.[0-9]+)*__[A-Za-z0-9_]+\.sql$/.test(raw);
function requireThat(condition, problem = ArtifactProblem.InvalidCatalog) {
  if (!condition) throw new DecodeFailure(problem);
}
class DecodeFailure extends Error { constructor(problem) { super(problem.label); this.problem = problem; } }
function copyBytes(raw, limit, problem = ArtifactProblem.Integrity) {
  requireThat(raw instanceof Uint8Array && !(raw.buffer instanceof SharedArrayBuffer) && raw.byteLength > 0 && raw.byteLength <= limit, problem);
  return Buffer.from(raw);
}
function freeze(raw) {
  if (raw && typeof raw === 'object') { for (const value of Object.values(raw)) freeze(value); Object.freeze(raw); }
  return raw;
}

// Strict JSON grammar preflight detects duplicate decoded keys, even escaped ones.
// JSON.parse alone silently replaces them. Depth/node limits bound later recursion.
function parseCatalog(bytes) {
  const source = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes);
  let cursor = 0, nodes = 0;
  const whitespace = () => { while (/[\x20\t\r\n]/.test(source[cursor] ?? '') && cursor < source.length) cursor++; };
  function string() {
    requireThat(source[cursor++] === '"'); const start = cursor - 1;
    while (cursor < source.length) {
      const char = source[cursor++];
      if (char === '\\') { cursor++; continue; }
      if (char === '"') { const value = JSON.parse(source.slice(start, cursor)); requireThat(text(value)); return value; }
    }
    throw new DecodeFailure(ArtifactProblem.InvalidCatalog);
  }
  function value(depth) {
    requireThat(depth <= 64 && ++nodes <= 250000); whitespace();
    const char = source[cursor];
    if (char === '"') { string(); return; }
    if (char === '{' || char === '[') {
      cursor++; whitespace(); const end = char === '{' ? '}' : ']', keys = new Set();
      if (source[cursor] === end) { cursor++; return; }
      while (cursor < source.length) {
        if (char === '{') {
          const key = string(); requireThat(!keys.has(key)); keys.add(key); whitespace(); requireThat(source[cursor++] === ':');
        }
        value(depth + 1); whitespace();
        if (source[cursor] === end) { cursor++; return; }
        requireThat(source[cursor++] === ','); whitespace();
      }
      throw new DecodeFailure(ArtifactProblem.InvalidCatalog);
    }
    const literal = /^(?:true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)/.exec(source.slice(cursor));
    requireThat(literal);
    // Collector numeric fields are integers. Validate the lexeme before Number
    // conversion: decimals/exponents can round to an unrelated integer identity.
    if (/[-0-9]/.test(char)) requireThat(/^(?:0|-?[1-9][0-9]*)$/.test(literal[0]) &&
      Number.isSafeInteger(Number(literal[0])));
    cursor += literal[0].length;
  }
  value(0); whitespace(); requireThat(cursor === source.length);
  return JSON.parse(source);
}

// This verifier checks consistency with a receipt authenticated by the caller.
// Neither the artifact nor its checksum sidecar can authenticate that receipt.
export class ArtifactVerifier {
  verify(input) { return verifyArtifactInput(input); }
}
function verifyArtifactInput(input) {
    requireThat(receipts.has(input?.trustedReceipt) && input.trustedReceipt !== ArtifactReceipt.Unknown, ArtifactProblem.MissingProvenance);
    const bytes = copyBytes(input.catalogBytes, MAX_CATALOG), checksum = copyBytes(input.checksumBytes, 128);
    const receipt = input.trustedReceipt.wire, actual = hash(bytes);
    requireThat(checksum.equals(Buffer.from(`${actual}  catalog.json\n`, 'utf8')), ArtifactProblem.Integrity);
    requireThat(digest(receipt.artifactSha256) && receipt.artifactSha256 === actual, ArtifactProblem.Integrity);
    const provenance = ArtifactProblem.MissingProvenance;
    requireThat(numericId(receipt.runId) && numericId(receipt.artifactId) &&
      [receipt.sourceCommit, receipt.mergeCommit, receipt.baseCommit, receipt.headCommit].every(sha), provenance);
    requireThat(receipt.sourceCommit === receipt.mergeCommit && receipt.baseCommit !== receipt.headCommit &&
      Array.isArray(receipt.mergeParents) && receipt.mergeParents.length === 2 &&
      receipt.mergeParents[0] === receipt.baseCommit && receipt.mergeParents[1] === receipt.headCommit, provenance);
    requireThat(text(receipt.migrationExecutor?.identity) && receipt.migrationExecutor.identity.length > 0 &&
      digest(receipt.migrationExecutor.executableSha256), provenance);
    requireThat(hash(copyBytes(input.executorBytes, MAX_BLOB)) === receipt.migrationExecutor.executableSha256, ArtifactProblem.Integrity);
    return { bytes, digest: actual, provenance: freeze(receipt) };
}

class RelationKind extends ClosedValue {
  static Table = new RelationKind(token, 'r');
  static Partitioned = new RelationKind(token, 'p');
  static Sequence = new RelationKind(token, 'S');
  static Index = new RelationKind(token, 'i');
  static PartitionedIndex = new RelationKind(token, 'I');
  static Composite = new RelationKind(token, 'c');
  static Toast = new RelationKind(token, 't');
  static Unknown = new RelationKind(token, 'Unknown');
}
class ColumnIdentityMode extends ClosedValue {
  static None = new ColumnIdentityMode(token, '');
  static Always = new ColumnIdentityMode(token, 'a');
  static ByDefault = new ColumnIdentityMode(token, 'd');
  static Unknown = new ColumnIdentityMode(token, 'Unknown');
}
class ColumnGeneration extends ClosedValue {
  static None = new ColumnGeneration(token, '');
  static Stored = new ColumnGeneration(token, 's');
  static Unknown = new ColumnGeneration(token, 'Unknown');
}
class FunctionKind extends ClosedValue {
  static Function = new FunctionKind(token, 'f');
  static Unknown = new FunctionKind(token, 'Unknown');
}
class DefaultAclKind extends ClosedValue {
  static Table = new DefaultAclKind(token, 'r');
  static Sequence = new DefaultAclKind(token, 'S');
  static Function = new DefaultAclKind(token, 'f');
  static Type = new DefaultAclKind(token, 'T');
  static Schema = new DefaultAclKind(token, 'n');
  static Unknown = new DefaultAclKind(token, 'Unknown');
}
class TriggerMode extends ClosedValue {
  static Origin = new TriggerMode(token, 'O');
  static Disabled = new TriggerMode(token, 'D');
  static Replica = new TriggerMode(token, 'R');
  static Always = new TriggerMode(token, 'A');
  static Unknown = new TriggerMode(token, 'Unknown');
}
class ConstraintKind extends ClosedValue {
  static Check = new ConstraintKind(token, 'c');
  static ForeignKey = new ConstraintKind(token, 'f');
  static PrimaryKey = new ConstraintKind(token, 'p');
  static Unique = new ConstraintKind(token, 'u');
  static Trigger = new ConstraintKind(token, 't');
  static Exclusion = new ConstraintKind(token, 'x');
  static Unknown = new ConstraintKind(token, 'Unknown');
}
class DependencyKind extends ClosedValue {
  static Normal = new DependencyKind(token, 'n');
  static Auto = new DependencyKind(token, 'a');
  static Internal = new DependencyKind(token, 'i');
  static PartitionPrimary = new DependencyKind(token, 'P');
  static PartitionSecondary = new DependencyKind(token, 'S');
  static Extension = new DependencyKind(token, 'e');
  static AutoExtension = new DependencyKind(token, 'x');
  static Unknown = new DependencyKind(token, 'Unknown');
}
class MigrationKind extends ClosedValue {
  static Sql = new MigrationKind(token, 'SQL');
  static Unknown = new MigrationKind(token, 'Unknown');
}
const relationObjectKinds = new Map([[RelationKind.Table, ObjectKind.Table], [RelationKind.Partitioned, ObjectKind.Table],
  [RelationKind.Sequence, ObjectKind.Sequence]]);
const collectionNames = ['roles', 'memberships', 'schemas', 'relations', 'columns', 'functions',
  'default_acls', 'triggers', 'constraints', 'dependencies', 'flyway'];
const object = raw => raw !== null && typeof raw === 'object' && !Array.isArray(raw);
const bools = (raw, keys) => keys.every(key => typeof raw[key] === 'boolean');
const rawAcl = raw => raw === null || text(raw);
function rows(catalog, key) {
  requireThat(Object.hasOwn(catalog, key) && (catalog[key] === null || Array.isArray(catalog[key])));
  const result = catalog[key] ?? []; requireThat(result.length <= 100000 && result.every(object)); return result;
}
export class CatalogBoundary {
  decode(bytes, provenance) { return decodeCatalogBytes(bytes, provenance); }
}
function decodeCatalogBytes(bytes, provenance) {
    const raw = parseCatalog(bytes), catalog = raw?.catalog;
    requireThat(object(raw) && object(catalog));
    requireThat(raw.commit === provenance.sourceCommit, ArtifactProblem.MissingProvenance);
    requireThat(catalog.format === 'storecore-pristine-catalog-v1' && catalog.scope === 'raw-pristine-observation-only', ArtifactProblem.Unsupported);
    const identity = catalog.identity;
    requireThat(object(identity) && /^16[0-9]{4}$/.test(identity.server_version_num) && identity.read_only === 'on', ArtifactProblem.Unsupported);
    for (const key of ['database', 'session_user', 'current_user']) name(identity[key]);
    requireThat(text(identity.server_version) && text(identity.snapshot) && identity.snapshot.length > 0);
    requireThat(object(raw.endpoint) && raw.endpoint.database === identity.database && raw.endpoint.observer === identity.session_user);
    requireThat(object(catalog.database) && catalog.database.name === identity.database);
    const collections = Object.fromEntries(collectionNames.map(key => [key, rows(catalog, key)]));
    const roles = new Set();
    for (const role of collections.roles) {
      name(role.rolname); requireThat(!roles.has(role.rolname), ArtifactProblem.AmbiguousIdentity); roles.add(role.rolname);
      requireThat(bools(role, ['rolsuper', 'rolinherit', 'rolcreaterole', 'rolcreatedb', 'rolcanlogin', 'rolreplication', 'rolbypassrls']));
    }
    const memberships = new Set();
    for (const edge of collections.memberships) {
      for (const key of ['role_name', 'member_name', 'grantor_name']) { name(edge[key]); requireThat(roles.has(edge[key])); }
      requireThat(bools(edge, ['admin_option', 'inherit_option', 'set_option']));
      const key = JSON.stringify([edge.role_name, edge.member_name, edge.grantor_name]);
      requireThat(!memberships.has(key), ArtifactProblem.AmbiguousIdentity); memberships.add(key);
    }
    requireThat(roles.has(identity.session_user) && roles.has(identity.current_user));
    for (const entry of collections.default_acls) {
      name(entry.owner); requireThat(roles.has(entry.owner) && (entry.schema === null || named(entry.schema)) &&
        DefaultAclKind.fromWire(entry.defaclobjtype) !== DefaultAclKind.Unknown && rawAcl(entry.acl));
    }
    for (const trigger of collections.triggers) {
      for (const key of ['relation', 'name', 'function_schema', 'function_name']) name(trigger[key]);
      requireThat(text(trigger.function_arguments) && TriggerMode.fromWire(trigger.tgenabled) !== TriggerMode.Unknown &&
        bools(trigger, ['tgdeferrable', 'tginitdeferred', 'tgisinternal']));
    }
    for (const constraint of collections.constraints) {
      name(constraint.relation); name(constraint.name);
      requireThat(ConstraintKind.fromWire(constraint.contype) !== ConstraintKind.Unknown && text(constraint.definition) &&
        constraint.definition.length > 0 && bools(constraint, ['condeferrable', 'condeferred', 'convalidated']));
    }
    for (const dependency of collections.dependencies) {
      requireThat(text(dependency.object) && dependency.object.length > 0 && text(dependency.referenced_object) &&
        dependency.referenced_object.length > 0 && DependencyKind.fromWire(dependency.deptype) !== DependencyKind.Unknown);
    }
    return { raw, catalog, collections, roles };
}

function verifyMigrations(raw, input) {
  const problem = ArtifactProblem.MigrationMismatch;
  requireThat(Array.isArray(raw.migrations) && raw.migrations.length > 0 && raw.migrations.length <= 1000 &&
    Array.isArray(input.migrationBlobs) && input.migrationBlobs.length === raw.migrations.length, problem);
  const expected = new Map(), blobs = new Set(); let total = 0;
  for (const entry of raw.migrations) {
    requireThat(migrationName(entry?.name) && digest(entry.sha256) && !expected.has(entry.name), problem);
    expected.set(entry.name, entry.sha256);
  }
  for (const blob of input.migrationBlobs) {
    const bytes = copyBytes(blob?.bytes, MAX_BLOB, problem); total += bytes.length;
    requireThat(total <= 64 * 1024 * 1024 && migrationName(blob.name) && !blobs.has(blob.name) && hash(bytes) === expected.get(blob.name), problem);
    blobs.add(blob.name);
  }
  const scripts = new Set(), ranks = new Set();
  requireThat(raw.catalog.flyway?.length === expected.size, problem);
  for (const row of raw.catalog.flyway) {
    requireThat(row.success === true && MigrationKind.fromWire(row.type) === MigrationKind.Sql && expected.has(row.script) && !scripts.has(row.script) &&
      Number.isInteger(row.installed_rank) && row.installed_rank > 0 && !ranks.has(row.installed_rank) &&
      Number.isInteger(row.checksum) && row.checksum >= -2147483648 && row.checksum <= 2147483647 &&
      row.version === row.script.slice(1, row.script.indexOf('__')) && text(row.installed_by) && row.installed_by.length > 0, problem);
    scripts.add(row.script); ranks.add(row.installed_rank);
  }
}

// Identity binding is deliberately separate from ACL evaluation. Recognized
// irrelevant relation kinds are retained with ObjectKind.Unknown, never grants.
const protectedIndexLookups = new WeakMap();
export class ExactIdentityIndex {
  #rows = new Map();
  constructor(key, decoded, digest) {
    if (key !== token) throw new TypeError('Use ArtifactDecoder');
    const { catalog, collections, roles } = decoded;
    const schemas = new Set(collections.schemas.map(raw => raw.name));
    const add = (kind, raw, sourcePath, objectKind, owner = true) => {
      requireThat(rawAcl(raw.acl));
      if (kind === IdentityKind.Relation || kind === IdentityKind.Column || kind === IdentityKind.Function) requireThat(schemas.has(raw.schema));
      if (owner) { name(raw.owner); requireThat(roles.has(raw.owner)); }
      const identity = decodeObjectIdentity({ ...raw, kind: kind.label });
      requireThat(identity !== unknownObjectIdentity);
      requireThat(!this.#rows.has(identity.key), ArtifactProblem.AmbiguousIdentity);
      this.#rows.set(identity.key, freeze({ identity, kind: objectKind, sourcePath, digest, aclRaw: raw.acl, raw }));
    };
    add(IdentityKind.Database, catalog.database, '$.catalog.database', ObjectKind.Database);
    collections.schemas.forEach((raw, i) => add(IdentityKind.Schema, raw, `$.catalog.schemas[${i}]`, ObjectKind.Schema));
    const relations = new Set();
    collections.relations.forEach((raw, i) => {
      const relation = RelationKind.fromWire(raw.relkind);
      requireThat(relation !== RelationKind.Unknown, ArtifactProblem.Unsupported);
      requireThat(bools(raw, ['relrowsecurity', 'relforcerowsecurity']));
      add(IdentityKind.Relation, raw, `$.catalog.relations[${i}]`, relationObjectKinds.get(relation) ?? ObjectKind.Unknown);
      relations.add(JSON.stringify([raw.schema, raw.name]));
    });
    const ordinals = new Set(), names = new Set();
    collections.columns.forEach((raw, i) => {
      requireThat(relations.has(JSON.stringify([raw.schema, raw.relation])));
      const ordinal = JSON.stringify([raw.schema, raw.relation, raw.attnum]), columnName = JSON.stringify([raw.schema, raw.relation, raw.name]);
      requireThat(!ordinals.has(ordinal) && !names.has(columnName), ArtifactProblem.AmbiguousIdentity);
      ordinals.add(ordinal); names.add(columnName);
      requireThat(text(raw.type) && raw.type.length > 0 && typeof raw.attnotnull === 'boolean' &&
        ColumnIdentityMode.fromWire(raw.attidentity) !== ColumnIdentityMode.Unknown && ColumnGeneration.fromWire(raw.attgenerated) !== ColumnGeneration.Unknown &&
        (raw.default_expression === null || text(raw.default_expression)));
      add(IdentityKind.Column, raw, `$.catalog.columns[${i}]`, ObjectKind.Column, false);
    });
    collections.functions.forEach((raw, i) => {
      requireThat(FunctionKind.fromWire(raw.prokind) === FunctionKind.Function, ArtifactProblem.Unsupported);
      requireThat(typeof raw.prosecdef === 'boolean' && (raw.proconfig === null ||
        (Array.isArray(raw.proconfig) && raw.proconfig.every(text))));
      add(IdentityKind.Function, raw, `$.catalog.functions[${i}]`, ObjectKind.Function);
    });
    protectedIndexLookups.set(this, Object.freeze({
      lookup: identity => this.#lookup(identity),
      lookupColumnParent: column => this.#lookupKey(JSON.stringify([
        IdentityKind.Relation.label, column.raw.schema, column.raw.relation
      ]))
    }));
    Object.freeze(this);
  }
  lookup(identity) { return this.#lookup(identity); }
  #lookup(identity) {
    return this.#binding(identities.has(identity) && identity.key !== null ? this.#rows.get(identity.key) : null);
  }
  #lookupKey(key) { return this.#binding(this.#rows.get(key) ?? null); }
  #binding(row) {
    return Object.freeze({ status: row ? BindingStatus.Bound : BindingStatus.Unknown,
      problem: row ? null : ArtifactProblem.MissingIdentity, coverage: Coverage.Unknown, row: row ?? null });
  }
}

// Identity, not caller-supplied status/prototype, authenticates decoder output.
// Protected lookup closes over the index's private rows; no public prototype
// method is captured or consulted while producing trusted composition evidence.
const verifiedArtifacts = new WeakMap();
export function verifiedArtifactEvidence(artifact) { return verifiedArtifacts.get(artifact) ?? null; }
class VerifiedArtifact {
  #bytes; #raw;
  constructor(key, verified, decoded, index) {
    if (key !== token) throw new TypeError('Use ArtifactDecoder');
    this.#bytes = verified.bytes; this.#raw = freeze(decoded.raw);
    this.status = ArtifactStatus.ConsistentSource; this.problem = null; this.coverage = Coverage.Unknown;
    this.digest = verified.digest; this.provenance = verified.provenance; this.index = index;
    const protectedLookup = protectedIndexLookups.get(index);
    verifiedArtifacts.set(this, Object.freeze({ digest: verified.digest, raw: this.#raw,
      lookup: protectedLookup.lookup, lookupColumnParent: protectedLookup.lookupColumnParent }));
    Object.freeze(this);
  }
  originalBytes() { return Buffer.from(this.#bytes); }
  rawCatalog() { return structuredClone(this.#raw); }
}
export class ArtifactDecoder {
  decode(input) {
    try {
      const verified = verifyArtifactInput(input);
      const decoded = decodeCatalogBytes(verified.bytes, verified.provenance);
      verifyMigrations(decoded.raw, input);
      return new VerifiedArtifact(token, verified, decoded, new ExactIdentityIndex(token, decoded, verified.digest));
    } catch (error) {
      return Object.freeze({ status: ArtifactStatus.Unknown,
        problem: error instanceof DecodeFailure ? error.problem : ArtifactProblem.InvalidCatalog,
        coverage: Coverage.Unknown, index: null });
    }
  }
}

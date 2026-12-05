// Preparatory, unvalidated ACL semantics. No database/process/file adapters.
const construction = Symbol('closed vocabulary');
// PG text cannot contain NUL; synthetic JS/JSON strings may also carry lone
// UTF-16 surrogates that cannot represent a valid UTF-8 catalog identity.
const postgresText = value => typeof value === 'string' && !value.includes('\0') && value.isWellFormed();
const identifierText = value => postgresText(value) && value.length > 0;
class ClosedValue {
  constructor(token, label) {
    if (token !== construction) throw new TypeError('Closed vocabulary');
    this.label = label;
    Object.freeze(this);
  }
}
export class Result extends ClosedValue {
  static Granted = new Result(construction, 'Granted');
  static Denied = new Result(construction, 'Denied');
  static Unknown = new Result(construction, 'Unknown');
  static fromWire(value) { return [this.Granted, this.Denied].find(v => v.label === value) ?? this.Unknown; }
}
Object.freeze(Result);
export class Coverage extends ClosedValue {
  static Complete = new Coverage(construction, 'Complete');
  static Unknown = new Coverage(construction, 'Unknown');
  static fromWire(value) { return value === this.Complete.label ? this.Complete : this.Unknown; }
}
Object.freeze(Coverage);
export class ObjectKind extends ClosedValue {
  static Table = new ObjectKind(construction, 'table');
  static Column = new ObjectKind(construction, 'column');
  static Sequence = new ObjectKind(construction, 'sequence');
  static Function = new ObjectKind(construction, 'function');
  static Database = new ObjectKind(construction, 'database');
  static Schema = new ObjectKind(construction, 'schema');
  static Unknown = new ObjectKind(construction, 'Unknown');
  static fromWire(value) { return kinds.find(v => v.label === value) ?? this.Unknown; }
}
Object.freeze(ObjectKind);
const kinds = [ObjectKind.Table, ObjectKind.Column, ObjectKind.Sequence, ObjectKind.Function, ObjectKind.Database, ObjectKind.Schema];
export class Privilege extends ClosedValue {
  static Select = new Privilege(construction, 'SELECT');
  static Insert = new Privilege(construction, 'INSERT');
  static Update = new Privilege(construction, 'UPDATE');
  static Delete = new Privilege(construction, 'DELETE');
  static Truncate = new Privilege(construction, 'TRUNCATE');
  static References = new Privilege(construction, 'REFERENCES');
  static Trigger = new Privilege(construction, 'TRIGGER');
  static Execute = new Privilege(construction, 'EXECUTE');
  static Usage = new Privilege(construction, 'USAGE');
  static Create = new Privilege(construction, 'CREATE');
  static Connect = new Privilege(construction, 'CONNECT');
  static Temporary = new Privilege(construction, 'TEMPORARY');
  static Unknown = new Privilege(construction, 'Unknown');
  static fromWire(value) { return Object.values(privileges).find(v => v.label === value) ?? this.Unknown; }
}
Object.freeze(Privilege);
const privileges = { r: Privilege.Select, a: Privilege.Insert, w: Privilege.Update, d: Privilege.Delete,
  D: Privilege.Truncate, x: Privilege.References, t: Privilege.Trigger, X: Privilege.Execute,
  U: Privilege.Usage, C: Privilege.Create, c: Privilege.Connect, T: Privilege.Temporary };
export class Acl {
  #entries;
  #known;
  #kind;
  constructor(token, entries, known, kind) {
    if (token !== construction) throw new TypeError('Use Acl.fromWire');
    this.#entries = entries;
    this.#known = known;
    this.#kind = kind;
  }
  static fromWire(wire, kind, owner) {
    let entries = [], known = false;
    try {
      if (!allowed.has(kind) || !identifierText(owner)) throw new Error('Unknown kind/owner');
      if (wire === null) {
        entries = defaults(kind, owner);
      } else {
        if (!postgresText(wire)) throw new Error('Invalid PostgreSQL text');
        entries = parseArray(wire).flatMap(item => parseItem(item, kind));
      }
      known = true;
    } catch { /* Unsupported evidence stays Unknown; never partially authorize. */ }
    return new Acl(construction, entries, known, kind);
  }
  evaluate(identities, privilege) {
    if (!this.#known || !allowed.get(this.#kind)?.includes(privilege) ||
        !Array.isArray(identities) || !identities.length || identities.some(i => !identifierText(i))) {
      return { result: Result.Unknown, coverage: Coverage.Unknown, grantOption: null, paths: [] };
    }
    const paths = this.#entries.filter(entry => entry.privilege === privilege &&
      (entry.public || identities.includes(entry.grantee))).map(entry => ({ ...entry }));
    return { result: paths.length ? Result.Granted : Result.Unknown,
      coverage: Coverage.Unknown, grantOption: paths.some(entry => entry.grantOption) ? true : null, paths };
  }
}
const allowed = new Map([
  [ObjectKind.Table, [Privilege.Select, Privilege.Insert, Privilege.Update, Privilege.Delete, Privilege.Truncate, Privilege.References, Privilege.Trigger]],
  [ObjectKind.Column, [Privilege.Select, Privilege.Insert, Privilege.Update, Privilege.References]],
  [ObjectKind.Sequence, [Privilege.Usage, Privilege.Select, Privilege.Update]],
  [ObjectKind.Function, [Privilege.Execute]],
  [ObjectKind.Database, [Privilege.Create, Privilege.Connect, Privilege.Temporary]],
  [ObjectKind.Schema, [Privilege.Usage, Privilege.Create]],
]);
function defaults(kind, owner) {
  const ownerEntries = kind === ObjectKind.Column ? [] : allowed.get(kind).map(privilege =>
    ({ grantee: owner, public: false, grantor: owner, privilege, grantOption: false, defaultAcl: true }));
  const publicPrivileges = kind === ObjectKind.Function ? [Privilege.Execute] :
    kind === ObjectKind.Database ? [Privilege.Connect, Privilege.Temporary] : [];
  return [...ownerEntries, ...publicPrivileges.map(privilege =>
    ({ grantee: null, public: true, grantor: owner, privilege, grantOption: false, defaultAcl: true }))];
}

// PostgreSQL array quoting is a separate grammar from aclitem identifier quoting.
function parseArray(wire) {
  if (typeof wire !== 'string' || wire[0] !== '{' || wire.at(-1) !== '}') throw new Error('Array required');
  if (wire === '{}') return [];
  const items = [];
  let i = 1;
  while (i < wire.length - 1) {
    let item = '';
    if (wire[i] === '"') {
      i++;
      let closed = false;
      while (i < wire.length - 1) {
        const char = wire[i++];
        if (char === '\\') {
          if (i >= wire.length - 1) throw new Error('Escape');
          item += wire[i++];
        } else if (char === '"') { closed = true; break; }
        else item += char;
      }
      if (!closed) throw new Error('Quote');
    } else {
      while (i < wire.length - 1 && wire[i] !== ',') {
        const char = wire[i++];
        if ('{}"'.includes(char) || /\s/.test(char)) throw new Error('Unsupported array token');
        if (char === '\\') {
          if (i >= wire.length - 1) throw new Error('Escape');
          item += wire[i++];
        } else item += char;
      }
    }
    if (!item.length) throw new Error('Empty ACL item');
    items.push(item);
    if (i === wire.length - 1) break;
    if (wire[i++] !== ',' || i === wire.length - 1) throw new Error('Separator');
  }
  return items;
}

function parseItem(item, kind) {
  let i = 0;
  const identifier = (delimiter, emptyAllowed = false) => {
    let value = '';
    const quoted = item[i] === '"';
    if (quoted) {
      i++;
      let closed = false;
      while (i < item.length) {
        const char = item[i++];
        if (char === '"') {
          if (item[i] === '"') { value += '"'; i++; }
          else { closed = true; break; }
        } else value += char;
      }
      if (!closed || !value.length) throw new Error('Identifier quote');
    } else {
      while (i < item.length && item[i] !== delimiter) {
        const char = item[i++];
        if (!/[A-Za-z0-9_$]/.test(char)) throw new Error('Identifier');
        value += char;
      }
    }
    if (!value.length && !emptyAllowed) throw new Error('Missing identifier');
    return { value, public: !quoted && !value.length };
  };
  const grantee = identifier('=', true);
  if (item[i++] !== '=') throw new Error('Grantee delimiter');
  const grants = [];
  while (i < item.length && item[i] !== '/') {
    const privilege = privileges[item[i++]];
    if (!allowed.get(kind).includes(privilege)) throw new Error('Unknown privilege');
    const grantOption = item[i] === '*';
    if (grantOption) i++;
    grants.push({ privilege, grantOption });
  }
  if (item[i++] !== '/') throw new Error('Grantor delimiter');
  const grantor = identifier(null).value;
  if (i !== item.length) throw new Error('Trailing ACL item');
  return grants.map(grant => ({ ...grant, grantee: grantee.public ? null : grantee.value,
    public: grantee.public, grantor, defaultAcl: false }));
}
export class Reachability {
  #edges;
  constructor(token, edges) {
    if (token !== construction) throw new TypeError('Use Reachability.fromWire');
    this.#edges = edges;
  }
  static fromWire(wire) {
    const valid = Array.isArray(wire) && wire.every(edge => edge &&
      ['member_name', 'role_name'].every(key => identifierText(edge[key])) &&
      (edge.grantor_name === undefined || identifierText(edge.grantor_name)) &&
      ['inherit_option', 'set_option', 'admin_option'].every(key => typeof edge[key] === 'boolean'));
    const edges = valid ? wire.map(edge => ({ member_name: edge.member_name,
      role_name: edge.role_name, grantor_name: edge.grantor_name,
      inherit_option: edge.inherit_option, set_option: edge.set_option,
      admin_option: edge.admin_option })).sort((a, b) =>
      compare(JSON.stringify(a), JSON.stringify(b))) : null;
    return new Reachability(construction, edges);
  }
  forIdentity(identity) {
    if (!this.#edges || !identifierText(identity)) {
      return { inherited: [], settable: [], coverage: Coverage.Unknown };
    }
    const traverse = option => {
      const paths = new Map([[identity, []]]), queue = [identity];
      for (let i = 0; i < queue.length; i++) {
        for (const edge of this.#edges.filter(edge => edge.member_name === queue[i] && edge[option])) {
          if (paths.has(edge.role_name)) continue;
          paths.set(edge.role_name, [...paths.get(queue[i]), edge]);
          queue.push(edge.role_name);
        }
      }
      return [...paths].sort(([a], [b]) => compare(a, b)).map(([identity, edges]) =>
        ({ identity, edges: edges.map(edge => ({ ...edge })) }));
    };
    return { inherited: traverse('inherit_option'), settable: traverse('set_option'), coverage: Coverage.Unknown };
  }
}
const compare = (a, b) => a < b ? -1 : a > b ? 1 : 0;

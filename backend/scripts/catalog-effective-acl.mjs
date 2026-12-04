import { Acl, Reachability, Result, Coverage, Privilege, ObjectKind } from './catalog-acl.mjs';
import { verifiedArtifactEvidence, ObjectIdentity, IdentityKind, BindingStatus } from './catalog-artifact.mjs';
const token = Symbol('authority context');
export class AuthorityContext {
  constructor(key, label) {
    if (key !== token) throw new TypeError('Closed authority context');
    this.label = label; Object.freeze(this);
  }
  static Current = new AuthorityContext(token, 'Current');
  static AfterSet = new AuthorityContext(token, 'AfterSet');
  static Unknown = new AuthorityContext(token, 'Unknown');
  static fromWire(raw) { return [this.Current, this.AfterSet].find(value => value.label === raw) ?? this.Unknown; }
}
export class EffectiveAcl {
  // A hypothetical offline context for an explicit captured role. The captured
  // observer/current_user is never silently treated as the runtime principal.
  evaluate(artifact, identity, privilege, principal) {
    try {
      const source = verifiedArtifactEvidence(artifact);
      if (!source || !knownPrivileges.has(privilege) || !validName(principal)) return unknown();
      const catalog = source.raw.catalog, roles = catalog.roles ?? [], memberships = catalog.memberships ?? [];
      if (roles.length > MAX_ROLES || memberships.length > MAX_EDGES || !roles.some(role => role.rolname === principal)) return unknown();
      const bound = source.lookup(identity);
      if (bound.status !== BindingStatus.Bound || bound.row.kind === ObjectKind.Unknown) return unknown();
      const rows = aclRows(source, bound.row, privilege);
      if (!rows) return unknown();
      const graph = Reachability.fromWire(memberships), reach = graph.forIdentity(principal);
      const edges = new Map(memberships.map((edge, i) => [edgeKey(edge), { ...edge,
        sourcePath: `$.catalog.memberships[${i}]`, digest: source.digest }]));
      const path = route => route.map(edge => edges.get(edgeKey(edge)));
      let count = 0;
      const context = (contextKind, contextPrincipal, setPath) => {
        const inherited = graph.forIdentity(contextPrincipal).inherited;
        const witnesses = [];
        for (const row of rows) {
          if (row.aclRaw !== null && row.aclRaw.length > MAX_ACL) throw new RangeError('Bounded ACL');
          const owner = row.raw.owner ?? rows.find(candidate => candidate.kind === ObjectKind.Table)?.raw.owner;
          const grants = Acl.fromWire(row.aclRaw, row.kind, owner).evaluate(inherited.map(route => route.identity), privilege);
          for (const grant of grants.paths) {
            if (++count > MAX_WITNESSES) throw new RangeError('Bounded witnesses');
            const inheritPath = grant.public ? [] : path(inherited.find(route => route.identity === grant.grantee).edges);
            witnesses.push({ ...grant, object: row.identity, requestedObject: identity, privilege,
              digest: source.digest, sourcePath: row.sourcePath, aclRaw: row.aclRaw, setPath, inheritPath });
          }
        }
        witnesses.sort((a, b) => compare(JSON.stringify(a), JSON.stringify(b)));
        return { context: contextKind, principal: contextPrincipal, result: witnesses.length ? Result.Granted : Result.Unknown,
          coverage: Coverage.Unknown, grantOption: witnesses.some(witness => witness.grantOption) ? true : null, witnesses };
      };
      const current = context(AuthorityContext.Current, principal, []);
      const alternatives = reach.settable.filter(route => route.identity !== principal)
        .map(route => context(AuthorityContext.AfterSet, route.identity, path(route.edges)));
      return freeze({ result: current.result, coverage: Coverage.Unknown, digest: source.digest, current, alternatives });
    } catch { return unknown(); }
  }
}
const MAX_ROLES = 128, MAX_EDGES = 2048, MAX_ACL = 65536, MAX_WITNESSES = 512;
const knownPrivileges = new Set(Object.values(Privilege).filter(value => value !== Privilege.Unknown));
const columnPrivileges = new Set([Privilege.Select, Privilege.Insert, Privilege.Update, Privilege.References]);
const validName = value => typeof value === 'string' && value.length > 0 && value.length <= 63 && !value.includes('\0') && value.isWellFormed();
const compare = (a, b) => a < b ? -1 : a > b ? 1 : 0;
const edgeKey = edge => JSON.stringify([edge.member_name, edge.role_name, edge.grantor_name,
  edge.inherit_option, edge.set_option, edge.admin_option]);
function aclRows(source, row, privilege) {
  if (row.kind !== ObjectKind.Column) return [row];
  if (!columnPrivileges.has(privilege)) return null;
  const parent = source.lookup(ObjectIdentity.fromWire({ kind: IdentityKind.Relation.label, schema: row.raw.schema, name: row.raw.relation }));
  if (parent.status !== BindingStatus.Bound || parent.row.kind !== ObjectKind.Table || parent.row.digest !== row.digest) return null;
  return [parent.row, row];
}
function freeze(value) {
  if (value && typeof value === 'object' && !Object.isFrozen(value)) {
    for (const child of Object.values(value)) freeze(child);
    Object.freeze(value);
  }
  return value;
}
function unknown() {
  return freeze({ result: Result.Unknown, coverage: Coverage.Unknown, digest: null,
    current: { context: AuthorityContext.Unknown, principal: null, result: Result.Unknown,
      coverage: Coverage.Unknown, grantOption: null, witnesses: [] }, alternatives: [] });
}

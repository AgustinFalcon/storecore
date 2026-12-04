import { createHash } from 'node:crypto';
import { ArtifactDecoder, ArtifactReceipt, ReceiptTrust, ObjectIdentity } from './catalog-artifact.mjs';
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const commit = 'a'.repeat(40), base = 'b'.repeat(40), head = 'c'.repeat(40);
export function fixture(change = () => {}) {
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
export const decode = input => new ArtifactDecoder().decode({ ...input,
  trustedReceipt: ArtifactReceipt.fromWire(input.trustedReceipt, ReceiptTrust.CallerAttestedExternalVerification) });
export const identity = (kind, fields) => ObjectIdentity.fromWire({ kind: kind.label, ...fields });

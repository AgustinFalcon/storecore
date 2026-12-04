import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readdirSync, readFileSync, renameSync, writeFileSync, unlinkSync, rmdirSync, existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// Raw observation only. No application function body, role password, row payload,
// ACL repair or readiness decision belongs in this collector.
export const catalogQuery = `
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '60s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;
SELECT 1 / CASE WHEN current_setting('server_version_num')::int BETWEEN 160000 AND 169999 THEN 1 ELSE 0 END AS version_guard \\gset
SELECT json_build_object(
  'format', 'storecore-pristine-catalog-v1',
  'scope', 'raw-pristine-observation-only',
  'identity', json_build_object('server_version_num', current_setting('server_version_num'),
    'server_version', version(), 'database', current_database(),
    'session_user', session_user, 'current_user', current_user,
    'snapshot', pg_current_snapshot()::text,
    'read_only', current_setting('transaction_read_only')),
  'roles', (SELECT json_agg(x ORDER BY x.rolname) FROM
    (SELECT rolname, rolsuper, rolinherit, rolcreaterole, rolcreatedb, rolcanlogin,
      rolreplication, rolbypassrls FROM pg_roles) x),
  'memberships', (SELECT json_agg(x ORDER BY x.role_name, x.member_name, x.grantor_name) FROM
    (SELECT r.rolname role_name, m.rolname member_name, g.rolname grantor_name,
      a.admin_option, a.inherit_option, a.set_option FROM pg_auth_members a
      JOIN pg_roles r ON r.oid=a.roleid JOIN pg_roles m ON m.oid=a.member
      JOIN pg_roles g ON g.oid=a.grantor) x),
  'database', (SELECT json_build_object('name', datname, 'owner', pg_get_userbyid(datdba),
    'acl', datacl::text) FROM pg_database WHERE datname=current_database()),
  'schemas', (SELECT json_agg(x ORDER BY x.name) FROM
    (SELECT nspname name, pg_get_userbyid(nspowner) owner, nspacl::text acl
      FROM pg_namespace WHERE nspname='public') x),
  'relations', (SELECT json_agg(x ORDER BY x.schema, x.name) FROM
    (SELECT n.nspname schema, c.relname name, c.relkind, pg_get_userbyid(c.relowner) owner,
      c.relacl::text acl, c.relrowsecurity, c.relforcerowsecurity
      FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public') x),
  'columns', (SELECT json_agg(x ORDER BY x.schema, x.relation, x.attnum) FROM
    (SELECT n.nspname schema, c.relname relation, a.attnum, a.attname name,
      format_type(a.atttypid,a.atttypmod) type, a.attacl::text acl,
      a.attnotnull, a.attidentity, a.attgenerated,
      pg_get_expr(d.adbin,d.adrelid) default_expression
      FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid
      JOIN pg_namespace n ON n.oid=c.relnamespace
      LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
      WHERE n.nspname='public' AND a.attnum>0 AND NOT a.attisdropped) x),
  'functions', (SELECT json_agg(x ORDER BY x.schema, x.name, x.arguments) FROM
    (SELECT n.nspname schema, p.proname name,
      pg_get_function_identity_arguments(p.oid) arguments, p.prokind,
      pg_get_userbyid(p.proowner) owner, p.prosecdef, p.proconfig, p.proacl::text acl
      FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public') x),
  'default_acls', (SELECT json_agg(x ORDER BY x.owner, x.schema, x.defaclobjtype) FROM
    (SELECT pg_get_userbyid(d.defaclrole) owner, n.nspname schema,
      d.defaclobjtype, d.defaclacl::text acl FROM pg_default_acl d
      LEFT JOIN pg_namespace n ON n.oid=d.defaclnamespace
      WHERE d.defaclnamespace=0 OR n.nspname='public') x),
  'triggers', (SELECT json_agg(x ORDER BY x.relation, x.name) FROM
    (SELECT c.relname relation, t.tgname name, t.tgenabled,
      t.tgdeferrable, t.tginitdeferred, t.tgisinternal,
      pn.nspname function_schema, p.proname function_name,
      pg_get_function_identity_arguments(p.oid) function_arguments
      FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid
      JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_proc p ON p.oid=t.tgfoid
      JOIN pg_namespace pn ON pn.oid=p.pronamespace WHERE n.nspname='public') x),
  'constraints', (SELECT json_agg(x ORDER BY x.relation, x.name) FROM
    (SELECT c.relname relation, k.conname name, k.contype,
      k.condeferrable, k.condeferred, k.convalidated,
      pg_get_constraintdef(k.oid) definition FROM pg_constraint k
      JOIN pg_class c ON c.oid=k.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
      WHERE n.nspname='public') x),
  'dependencies', (SELECT json_agg(x ORDER BY x.object, x.referenced_object, x.deptype) FROM
    (SELECT pg_describe_object(d.classid,d.objid,d.objsubid) object,
      pg_describe_object(d.refclassid,d.refobjid,d.refobjsubid) referenced_object, d.deptype
      FROM pg_depend d WHERE
      (d.classid='pg_catalog.pg_class'::regclass AND d.objid IN
        (SELECT c.oid FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public'))
      OR (d.classid='pg_catalog.pg_proc'::regclass AND d.objid IN
        (SELECT p.oid FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public'))
      OR (d.classid='pg_catalog.pg_attrdef'::regclass AND d.objid IN
        (SELECT a.oid FROM pg_attrdef a JOIN pg_class c ON c.oid=a.adrelid
          JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public'))
      OR (d.classid='pg_catalog.pg_rewrite'::regclass AND d.objid IN
        (SELECT r.oid FROM pg_rewrite r JOIN pg_class c ON c.oid=r.ev_class
          JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public'))) x),
  'flyway', (SELECT json_agg(x ORDER BY x.installed_rank) FROM
    (SELECT installed_rank, version, description, type, script, checksum,
      installed_by, success FROM public.flyway_schema_history) x)
);
COMMIT;
`;

const hash = (bytes) => createHash('sha256').update(bytes).digest('hex');

export function collect(root, sourceEnvironment, execute = spawnSync) {
  if (sourceEnvironment.STORECORE_CATALOG_DISPOSABLE !== 'pristine-pg16') {
    throw new Error('Explicit pristine disposable PostgreSQL 16 acknowledgement required');
  }
  const connection = {};
  for (const name of ['PGHOST', 'PGPORT', 'PGDATABASE', 'PGUSER', 'PGPASSWORD']) {
    const value = sourceEnvironment[`STORECORE_CATALOG_${name}`];
    if (!value?.trim() || /[\r\n\0]/.test(value)) throw new Error(`Missing or invalid ${name}`);
    connection[name] = value;
  }
  if (!/^[A-Za-z0-9_.:-]+$/.test(connection.PGHOST) ||
      !/^[0-9]+$/.test(connection.PGPORT) ||
      !/^[A-Za-z0-9_][A-Za-z0-9_.-]*$/.test(connection.PGDATABASE)) {
    throw new Error('Plain host, port and database required');
  }
  const executableEnvironment = {};
  for (const name of ['PATH', 'SystemRoot', 'WINDIR']) {
    if (sourceEnvironment[name]) executableEnvironment[name] = sourceEnvironment[name];
  }
  const git = (args) => {
    const result = execute('git', args, { cwd: root, env: executableEnvironment, encoding: 'utf8', shell: false });
    if (result.status !== 0) throw new Error('Cannot establish checkout provenance');
    return result.stdout.trim();
  };
  if (git(['status', '--porcelain']).length) throw new Error('A clean checkout is required');
  const commit = git(['rev-parse', 'HEAD']);
  if (!/^[a-f0-9]{40,64}$/.test(commit)) throw new Error('Invalid checkout identity');
  const migrationDirectory = resolve(root, 'backend/src/main/resources/db/migration');
  const migrations = readdirSync(migrationDirectory).filter((name) => name.endsWith('.sql')).sort()
    .map((name) => ({ name, sha256: hash(readFileSync(resolve(migrationDirectory, name))) }));
  // Do not inherit service files, PGOPTIONS, PSQLRC, connection URIs or passwords
  // from the invoking environment. The password is never a process argument.
  const environment = { ...executableEnvironment, ...connection,
    PGCONNECT_TIMEOUT: '10', PGAPPNAME: 'storecore-pristine-catalog' };
  const result = execute('psql', ['-X', '--no-password', '--quiet', '--tuples-only', '--no-align',
    '--set=ON_ERROR_STOP=1', '--file=-'], {
    cwd: root, env: environment, input: catalogQuery, encoding: 'utf8', shell: false,
    timeout: 90000, maxBuffer: 32 * 1024 * 1024,
  });
  // Do not relay stderr: server errors may contain connection details.
  if (result.error || result.status !== 0) throw new Error('Catalog capture failed; no evidence published');
  let catalog;
  try { catalog = JSON.parse(result.stdout); } catch { throw new Error('Invalid catalog response'); }
  if (catalog.format !== 'storecore-pristine-catalog-v1' || catalog.identity?.read_only !== 'on' ||
      !/^16\d{4}$/.test(catalog.identity?.server_version_num ?? '')) {
    throw new Error('Catalog response does not establish PostgreSQL 16 read-only capture');
  }
  if (git(['status', '--porcelain']).length || git(['rev-parse', 'HEAD']) !== commit) {
    throw new Error('Checkout changed during capture; no evidence published');
  }
  return { commit, endpoint: { host: connection.PGHOST, port: connection.PGPORT,
    database: connection.PGDATABASE, observer: connection.PGUSER }, migrations, catalog, limitations: [
    'Raw pristine observation only; no runtime GO or effective privilege verdict.',
    'ACL expansion, reachability, column-use reconciliation and historical mixed ownership remain pending.',
    'Schema scope is public; omitted/inaccessible fields do not establish denial.',
  ] };
}

export function publish(destination, evidence) {
  // Exclusive output directory: avoid replacing an earlier immutable receipt.
  mkdirSync(destination);
  const temporary = resolve(destination, 'capture.pending');
  try {
    const bytes = JSON.stringify(evidence, null, 2) + '\n';
    writeFileSync(temporary, bytes, { flag: 'wx' });
    renameSync(temporary, resolve(destination, 'catalog.json'));
    writeFileSync(resolve(destination, 'catalog.sha256'), hash(bytes) + '  catalog.json\n', { flag: 'wx' });
  } catch (error) {
    for (const name of ['capture.pending', 'catalog.json', 'catalog.sha256']) {
      const file = resolve(destination, name);
      if (existsSync(file)) unlinkSync(file);
    }
    rmdirSync(destination);
    throw error;
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    if (process.argv.length !== 3) throw new Error('Exactly one new output directory required');
    const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
    const evidence = collect(root, process.env);
    publish(resolve(process.argv[2]), evidence);
    console.log('Raw pristine catalog captured; R0A and runtime GO remain pending');
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}

VERDICT: APPROVED
Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: da93b91ca6a9781eae038f11f0790a4d05c59f9a
Merge commit: 89c0ab1a73e3827fa134ec126f67492d287b0d80
Base SHA: 1651228ade2f02b4290e2f411ef0f61f9516e3b6

# Post-merge security review — PR 506

Independent review of the already merged pull request. The working tree was not on the merge commit (`HEAD` was `a81a247c2e32a881aa54dfa96382963373913786`). Every code claim below is from `git diff 1651228ade2f02b4290e2f411ef0f61f9516e3b6...da93b91ca6a9781eae038f11f0790a4d05c59f9a` and from `git show` of those SHAs. No repository file was edited.

PR title: `feat(loyalty): add inert terminal settlement entrypoint`. The body describes an inert V52 entrypoint and says E30 schema, codecs, writer, grants, and activation are out of scope. Those sentences were not used as evidence.

Plan guardrails read from `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md` at the reviewed head: guardrail 3 (V41–V51 byte-for-byte; V49 unchanged; one owner-only `loyalty_terminal_settle_v1(JSONB)` with no PUBLIC/runtime grant), residual 4 (fixed search path on the new function without rewriting history), the E31 inert-writer rule (every value including SQL NULL raises `0A000`), and guardrail 1 (E2 stays dormant).

Merge commit `89c0ab1a73e3827fa134ec126f67492d287b0d80` parents are `1651228ade2f02b4290e2f411ef0f61f9516e3b6` and `da93b91ca6a9781eae038f11f0790a4d05c59f9a`. The V52 blob is `96b3746fdbd20d047dd5f53e2d1347b385b8092f` on both the PR head and the merge commit. `git diff da93b91ca6a9781eae038f11f0790a4d05c59f9a 89c0ab1a73e3827fa134ec126f67492d287b0d80 -- backend` is empty.

## Diff scope

21 files, +281/−18. The only production source is new `backend/src/main/resources/db/migration/V52__loyalty_bound_terminal_inert_entrypoint.sql` (11 lines, SHA-256 `66504e768fd2c8c55decc82275d05403840eec946ff1adbd3bdcd4e37fdcb9cf`, zero CR bytes). Sixteen existing tests change only the expected latest Flyway version from `51` to `52`. New `LoyaltyBoundTerminalContractMigrationTest` asserts the inert contract. Three added markdown files are review notes and evidence; they grant nothing.

## Security answers

`public.loyalty_terminal_settle_v1(JSONB)` is `LANGUAGE plpgsql SECURITY DEFINER CALLED ON NULL INPUT`, then `ALTER FUNCTION ... OWNER TO storecore_migrator`. The source sets `search_path=pg_catalog,pg_temp`. On PostgreSQL 16.14 that stores `proconfig` as `{"search_path=pg_catalog, pg_temp"}` and `pg_get_functiondef` as `SET search_path TO 'pg_catalog', 'pg_temp'`. That is exactly `pg_catalog`, then `pg_temp`. `public` is not on the path. `prosecdef` is true, `proisstrict` is false, owner is `storecore_migrator`.

`REVOKE ALL ON FUNCTION public.loyalty_terminal_settle_v1(JSONB) FROM PUBLIC, storecore_runtime` is the only privilege statement. There is no `GRANT`. After applying the exact git blob on PostgreSQL 16.14, with `storecore_migrator` and `storecore_runtime` created `NOLOGIN` and with no role membership between them, `proacl` was `{storecore_migrator=X/storecore_migrator}`. `has_function_privilege` was false for `storecore_runtime` and `public`, true for `storecore_migrator`. `aclexplode` rows whose grantee is not the owner: 0. `SET ROLE storecore_runtime`, a PUBLIC-only `NOLOGIN` role, and a role created `INHERIT` with `GRANT storecore_runtime` each failed `SELECT public.loyalty_terminal_settle_v1(NULL)` with SQLSTATE `42501`. V3 creates those two roles separately and does not grant one to the other. No `ALTER DEFAULT PRIVILEGES` exists at the reviewed head.

The body is only `RAISE EXCEPTION 'LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED' USING ERRCODE='0A000'`. `p_request` is unread. There is no `INSERT`, `UPDATE`, `DELETE`, `EXECUTE`, or `SELECT`. `CALLED ON NULL INPUT` means SQL NULL enters the body instead of returning NULL. On the exact blob, owner execution of SQL NULL and of `'null'::jsonb` both raised `0A000`. A non-owner call is rejected with `42501` before the body runs, so it does not write either. The parameter is not interpolated into the exception.

`V49__loyalty_terminal_settlement_alignment.sql` is the same blob on the base and the head (`65c1efeb0868cb2dd68ccff262fd4cac7aa1b6bd`). Normalized SHA-256 is `734971dc8ec642342c6d64673bb59878f3b6ec9f81e8817432032a8bb0946bbb`, the pin in the new test. V52 does not name `loyalty_terminal_settle(UUID, BIGINT)`. It does not `CREATE OR REPLACE` or `ALTER` that function, so this migration does not replace its `prosrc` or `proconfig`. V51's historical `SET search_path` on the V49 stub remains in the unchanged V51 file (SHA-256 `8f2d9aa53035fe2af47be8121c1497f420be156c40e6c51abbb838f3f23116ca`). The new test compares `pg_get_functiondef`, `proconfig`, and `proacl` of the V49 signature before and after migrating to V52. That JUnit class was not executed here.

`loyalty_project_unbound_earning` is unchanged. V50 still ends in `REVOKE ALL ... FROM PUBLIC, storecore_runtime` for that signature. `git grep` of `GRANT EXECUTE ON FUNCTION public.loyalty_project_unbound_earning` at the reviewed head found no line. `JdbcLoyaltyEarningProjection` has no Spring stereotype, route, or `@Scheduled` method, and this diff does not touch it or any other `backend/src/main/kotlin` file. No bean, route, scheduler, or runtime `EXECUTE` grant was added for E2.

`git diff --exit-code 1651228ade2f02b4290e2f411ef0f61f9516e3b6 da93b91ca6a9781eae038f11f0790a4d05c59f9a` on `V41` through `V51` exited 0. Those files are untouched.

The new function has no dynamic SQL. Its only statement is `RAISE`. With `search_path` fixed to `pg_catalog`, `pg_temp` and with no unqualified call, a `pg_temp` or `public` object cannot shadow a name this body resolves. The sole privilege change revokes `EXECUTE` from `PUBLIC` and `storecore_runtime`. Nothing in the diff grants `storecore_runtime` a path to call `loyalty_terminal_settle_v1`.

## Validation

PostgreSQL 16.14 (`postgres:16-alpine`) was started outside the repository. The exact V52 git bytes (zero CR) were applied after creating the two `NOLOGIN` roles. Catalog results and the `42501` / `0A000` calls above are from that session. The container was removed. Maven and `LoyaltyBoundTerminalContractMigrationTest` were not run. That skip is not a pass. The working tree was not used, because it is a later commit with a different V52 filename.

## Findings

None.

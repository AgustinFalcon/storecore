VERDICT: APPROVED

Provider: grok
Model: grok-4.7-medium
Effort: medium
Reviewed head SHA: da93b91ca6a9781eae038f11f0790a4d05c59f9a
Merge commit: 89c0ab1a73e3827fa134ec126f67492d287b0d80
Base SHA: 1651228ade2f02b4290e2f411ef0f61f9516e3b6

Findings: none.

## What was read, in order

1. PR #506, merged, title `feat(loyalty): add inert terminal settlement entrypoint`. The body limits the cut to forward-only V52 `public.loyalty_terminal_settle_v1(JSONB)`, owner calls failing with SQLSTATE `0A000`, and no EXECUTE for runtime or PUBLIC. It defers the E30 schema, request codec, settlement writer, grants, caller, and activation. Published V41–V51 stay unchanged. Closeout is E31B only.
2. Plan at merge commit `89c0ab1a73e3827fa134ec126f67492d287b0d80`: `sdd/wip/20261122-phase1-commercial-coordination/3-tasks/plan.md`. Guardrail 3 requires V41–V51 byte-for-byte, V49 ungranted and unused, and exactly one owner-only `public.loyalty_terminal_settle_v1(JSONB)` with no PUBLIC/runtime grant and no alternate overload. Missing-scope item 4 keeps the V49 `(UUID, BIGINT)` stub at `0A000` and leaves scaffold labeling plus full closure to a later V52+ cut. E31 places the inert v1 writer before the operational body. E32/E33 may replace only that body and must keep runtime denied EXECUTE. E2 (`loyalty_project_unbound_earning`) stays without runtime EXECUTE, bean, route, scheduler, or caller.
3. Full three-dot diff `1651228ade2f02b4290e2f411ef0f61f9516e3b6...da93b91ca6a9781eae038f11f0790a4d05c59f9a`: 21 files, +281/−18. Production SQL is only the new 11-line V52. Sixteen existing tests change a latest-schema literal from 51 to 52. New coverage is `LoyaltyBoundTerminalContractMigrationTest`. The other additions are the E31B evidence note and the two persisted Sol review receipts.
4. Prior architecture review `sdd/reviews/20261130-grok-pr502-e3t3-architecture-r3.md` (V51 residuals, V49 still the `0A000` stub, E2 dormant). The closed-domain rule: this cut introduces no case, reason, resolution, or command-rejection type and does not translate a wire value into one. Codecs remain deferred, which the PR states.

Merge parents of `89c0ab1a` are `1651228a` and `da93b91c`. `git diff 7e8c4a6a9cf2cd9893b2cf69c93b81072ad5e589 da93b91ca6a9781eae038f11f0790a4d05c59f9a` is the six-line documentation recheck only. The SQL and tests reviewed at `7e8c4a6` are the merged code.

## Validations

PostgreSQL Testcontainers and Flyway were not run. A skipped suite is not a pass. A separate read-only probe was run and did pass.

- `git diff --check` on the three-dot range: clean.
- `git ls-tree` of `backend/src/main/resources/db/migration` from base to head: 52 files, one difference, the added V52 blob `96b3746fdbd20d047dd5f53e2d1347b385b8092f`. V41–V51 blob ids are identical, including V49 `65c1efeb0868cb2dd68ccff262fd4cac7aa1b6bd` and V51 `5f863840123abbe47b17fdcbd7a9d62207eb378d`.
- Raw SHA-256 of those two blobs matches the pins in `LoyaltyBoundTerminalContractMigrationTest`: V49 `734971dc8ec642342c6d64673bb59878f3b6ec9f81e8817432032a8bb0946bbb`, V51 `8f2d9aa53035fe2af47be8121c1497f420be156c40e6c51abbb838f3f23116ca`.
- Every base test that asserted latest schema `"51"` / target version 51 is in the diff and now asserts 52. `LoyaltyEarningProjectionMigrationTest` stays pinned at 50. No production Kotlin file changes.
- Ephemeral `postgres:16-alpine` container, removed afterward, with roles `storecore_migrator` and `storecore_runtime` and the V52 script applied through `psql` (not Flyway). Result: owner `storecore_migrator`, `prosecdef=true`, `proisstrict=false`, `proconfig={"search_path=pg_catalog, pg_temp"}`, ACL `{storecore_migrator=X/storecore_migrator}`, zero non-owner grants, `has_function_privilege` false for `storecore_runtime` and for PUBLIC. As `storecore_migrator`, SQL NULL, JSON null, and `{}` raise `0A000`. As `storecore_runtime`, SQL NULL raises `42501`.

## Implementation

`V52__loyalty_bound_terminal_inert_entrypoint.sql` creates one function:

`public.loyalty_terminal_settle_v1(JSONB) RETURNS JSONB`, `SECURITY DEFINER`, `CALLED ON NULL INPUT`, `search_path=pg_catalog,pg_temp`, body a single `RAISE EXCEPTION ... ERRCODE='0A000'`. Owner is `storecore_migrator`. `REVOKE ALL` removes the default PUBLIC execute privilege and any runtime execute privilege. There is no `GRANT`, no second signature, no call to `loyalty_terminal_settle(UUID, BIGINT)`, and no read or write.

`CALLED ON NULL INPUT` is required. A `STRICT` function would return SQL NULL without raising. The probe confirmed SQL NULL enters the body and raises `0A000`.

`search_path` lists `pg_catalog` first and `pg_temp` explicitly last, and it omits `public`. That is the same hardening V51 applied to the V49 stub and to the V51 helpers: an explicit trailing `pg_temp` stops the implicit temp-schema-first relation search. The body has no SQL expression that could resolve a name. The later E32/E33 replacement is still required to stay schema-qualified; this slice does not weaken that rule.

The contract test counts one `loyalty_terminal_settle_v1`, checks owner, definer, non-strict, jsonb result, and the exact proconfig text observed on PostgreSQL 16. It requires zero ACL rows whose grantee is not the owner, then `SET ROLE` for `storecore_runtime`, a PUBLIC-only role, and an `INHERIT` member of runtime, expecting `42501` on SQL NULL. As migrator it expects `0A000` for SQL NULL, JSON null, `{}`, an unknown envelope, a representative bound request, and a legacy-shaped request. Clean install and V51-to-V52 both run that probe. The upgrade test inserts a V51 command binding, generic receipt, settlement receipt, and audit row, then asserts loyalty row snapshots and the V49 `pg_get_functiondef` / `proconfig` / `proacl` are unchanged, and that invoking v1 does not rewrite those rows. Flyway history at versions `<=51` is unchanged, and `validate` plus a second migrate executes nothing.

Latest-schema edits are literal `51` to `52` only. They do not grant execute, register a bean, or open a route.

E2 is untouched. `JdbcLoyaltyEarningProjection` remains an explicitly constructed class with no stereotype annotation. The diff contains no `@Scheduled`, `@Service`, `@Component`, `@Bean`, or `loyalty_project_unbound_earning`. V50 is byte-identical. No caller of `loyalty_terminal_settle_v1` exists under `backend/src/main`.

Closed types are not added here. The inert function does not classify the JSONB argument. The plan's sealed request, observation, snapshot, and case types stay in the deferred E31 codec slice.

## Deferred, not findings

Operational writer, V51 scaffold labeling, request/observation codecs, E32/E33 body replacement, E34 guards, and E2/E3 activation are outside this claim. V51's older reconciliation vocabulary is unchanged published history. The pre-amendment note that a later cut would replace the V49 signature is superseded by guardrail 3; this PR correctly leaves that stub in place.

# PCC-015E31 V54 terminal-authority hotfix contract

## Why this forward migration exists

Published V53 introduced a dormant fractional-instant guard for terminal
`REDEEM` and `EXPIRE` evidence. Its correlation is incomplete in two ways:

1. a `VERIFIED_UNPAID` witness can authorize fractional `REDEEM`, although
   redemption is an accredited-only effect;
2. fractional `EXPIRE` requires the expired lot to be one of the reservation's
   immutable allocations. E30 also requires every terminal settlement to
   materialize due free expiry under the wallet lock, so a due free lot may be
   unrelated to the bound reservation.

V53 is published and immutable. V54 may only replace the dormant timestamp
validator and preserve every V41-V53 migration byte-for-byte.

## Frozen closed rules

- A `REDEEM` ledger row, including a whole-second one, requires one reservation-correlated
  terminal witness whose closed authority is exactly `ACCREDITED`, whose
  `observed_at` equals the ledger `recorded_at`, and whose wallet is the source
  wallet. `VERIFIED_UNPAID`, unknown or absent authority is non-actionable.
- A terminal `EXPIRE` ledger row requires one reservation-correlated
  terminal witness whose closed authority is `ACCREDITED` or
  `VERIFIED_UNPAID`, whose `observed_at` equals the ledger `recorded_at`, and at
  least one due lot in the same wallet with free or held points to expire. The
  reservation itself belongs to that wallet; historical nonterminal whole-second
  expiry remains accepted.
- A fractional allocation event inherits the exact ledger movement, wallet and
  instant. `REDEEM` remains constrained to the immutable reservation
  allocation. `EXPIRE` requires the event lot to belong to the same wallet and
  be due at the exact instant, but it does not require that lot to be a
  reservation allocation: it may be global free expiry materialized before
  either accredited commit or verified-unpaid release.
- A foreign-wallet lot, not-yet-due lot, wrong instant, wrong movement or wrong
  authority fails closed with SQLSTATE `23514`.
- V54 adds no writer, route, bean, scheduler, grant, DML privilege or runtime
  activation. The V49 and V52 settlement stubs remain dormant.

## RED and acceptance matrix

The PostgreSQL 16 test must use legitimate witness rows plus complete attempt
membership; it must not disable triggers or use
`session_replication_role='replica'` to manufacture authority.

1. On V53, a legitimate `VERIFIED_UNPAID` witness incorrectly admits
   fractional `REDEEM`; V54 must reject it.
2. A legitimate `ACCREDITED` witness admits fractional `REDEEM`, and the
   matching immutable reservation allocation event succeeds.
3. Under `ACCREDITED`, fractional `EXPIRE` of an unrelated due free lot in the
   same wallet succeeds.
4. Under `VERIFIED_UNPAID`, fractional `EXPIRE` of the due held reservation lot
   succeeds.
5. An unrelated not-yet-due lot and a due foreign-wallet lot both fail.
   A source, ledger and due lot all in wallet B cannot borrow a reservation
   and witness from wallet A.
6. Clean install and V53-to-V54 upgrade reach exactly V54, preserve V41-V53
   checksums, retain fixed search path/migrator ownership/revocations, keep
   runtime and PUBLIC denied, and leave protected rows unchanged on denied
   attempts.

Two independent exact-head GPT-6.1 Sol reviews, repository hygiene, hosted CI
and postmerge CI remain mandatory. E31/E3 remain open after this hotfix.

## Executed RED

Before any V54 SQL existed, the PostgreSQL 16.14 acceptance fixture was added
with normal triggers enabled and complete witness-attempt membership. The
focused Maven run failed as required with **expected 54 but was 53** at the
forward-migration gate: **1 test, 1 failure, 0 errors, 0 skipped**, finished
**2026-12-01T06:12:50-03:00**. No production SQL was changed to obtain RED.

## Implemented GREEN

V54 replaces only `loyalty_validate_terminal_timestamp`, keeps it
migrator-owned with fixed `pg_catalog,pg_temp` search path and revokes PUBLIC
and runtime execution. `REDEEM` now validates an `ACCREDITED` witness even at a
whole-second instant. Terminal `EXPIRE` accepts either closed terminal
authority and validates the actual due same-wallet lot without requiring it to
be a reservation allocation. Non-terminal historical expiry remains restricted
to whole-second evidence.

The expanded PostgreSQL 16.14 test uses legitimate witness and complete attempt
rows with triggers enabled. It covers fractional and whole-second unpaid
redemption rejection, accredited redemption, accredited unrelated free expiry,
verified-unpaid held expiry, future-lot rejection and foreign-wallet rejection.
The focused run passed **1 test, 0 failures/errors/skips**, **BUILD SUCCESS**,
finished **2026-12-01T06:21:56-03:00**. Eighteen repository-wide
latest-schema expectations were advanced mechanically from V53 to V54; the
explicit historical `migration("53")` assertion remains pinned to V53.

## Additional RED/GREEN after independent security audit

The security reviewer found that V54 initially matched the source and due lot
wallet but did not tie the referenced reservation wallet to them. The new
cross-wallet authority-borrowing fixture failed RED as expected: **1 test, 1
failure, 0 errors**, at the new assertion (no exception thrown), finished
**2026-12-01T11:47:07-03:00**. The validator now joins the reservation with
the ledger/event wallet in both terminal EXPIRE paths. The older V51 schema
fixture was repaired using a legitimate ACCREDITED attempt, application,
witness and attempt membership in the same transaction; no trigger bypass was
added. The two focused PostgreSQL 16.14 tests passed **2 tests, 0 failures,
0 errors, 0 skipped**, BUILD SUCCESS at **2026-12-01T11:51:30-03:00**.

The complete backend suite then passed against PostgreSQL 16.14:
`mvn -B test`, **1,160 tests, 0 failures, 0 errors, 9 skipped**, BUILD
SUCCESS at **2026-12-01T12:17:38-03:00** (25:34). `git diff --check` passed.

PR #526 architecture review of `78204b4` requested a P3 fixture correction:
the finite terminal authority in the test helper was a `String`. It is now a
closed `TerminalAuthority` enum carrying its wire and confirmed amount; the
focused PostgreSQL test passed **1/1** at **2026-12-01T12:24:10-03:00**.
The security review of the earlier head approved without findings. Both
reviews must be repeated on the final head after base reconciliation.

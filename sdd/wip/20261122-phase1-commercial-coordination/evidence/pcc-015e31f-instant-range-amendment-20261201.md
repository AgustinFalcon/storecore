# PCC-015E31F — PostgreSQL astronomical instant amendment (SDD/RED)

## Rebase and scope

Before any GREEN code, remote master was read as
`a846da7429798c70a1d6f20d6a324706266a7503` and fetched by exact SHA.
No V53 exists in that tree. Its difference from `0342c208` is confined to
media-broker sources, media WIP/reviews and shared STATUS. No loyalty/migration
path overlaps Phase 1.

The two Phase 1 commits were rebased cleanly, with no conflicts:
`6da5128 -> 015cda5` and `188ef29 -> 26232d1`.
`git range-diff 0342c208..188ef29 a846da7..26232d1` reported both patches
equivalent (`=`). The rebased Phase 1 head before this amendment is
`26232d16e948fa608932d660e65e276d0c4838f6`.
No push or production implementation is authorized by this amendment.

## Read-only PostgreSQL investigation

A disposable local `postgres:16-alpine` container reported PostgreSQL **16.14**.
Only SELECTs were executed; no functions or production SQL files were created.
The container was stopped and removed after investigation.

Literal casts and UTC calendar extraction established:

- `0001-01-01 00:00:00+00 BC` is finite, with extracted year -1.
  It represents astronomical ISO `0000-01-01T00:00:00.000000Z`.
- 2 BC has extracted year -2 and maps to ISO -0001.
- AD year 0001 and year 9999 are finite; year 10000 is finite and canonical
  appendInstant(6) uses the explicit plus sign.
- The actual minimum is `4714-11-24 00:00:00+00 BC`, astronomical
  `-4713-11-24T00:00:00.000000Z`. One microsecond before it is rejected.
  The approximate documentation shorthand “4713 BC” is not the exact boundary.
- The maximum is `294276-12-31 23:59:59.999999+00`, astronomical
  `+294276-12-31T23:59:59.999999Z`. The next microsecond is rejected.
- PostgreSQL literal year 0000 is rejected even though its corresponding
  astronomical instant exists as 1 BC. +/-infinity are accepted SQL values but
  are non-finite and must fail helper admission.

A read-only SELECT independently mapped extracted UTC year p to ISO y:
p<0 gives p+1, otherwise p. Formatting this year with ISO signs and directly
appending UTC month/day/time/microsecond components reproduced the fixed year0,
negative-year, extended-year and endpoint expectations. No epoch/double
conversion is necessary; such conversion risks losing endpoint microseconds.

## Decision and fixture changes

Choose exact parity for **every finite value representable by PostgreSQL 16
TIMESTAMPTZ**, not a narrower year1..9999 cut. The frozen contract now explicitly
states the inclusive interval, astronomical mapping, plus/minus signs and
six-digit precision. Kotlin's existing `LoyaltyObservationScalars.instant`
already represents that complete interval. No Kotlin production change or
arbitrary range restriction is introduced.

`sql-wire-golden.json` adds fourteen independent cases: year0, negative year,
0001, 9999, 10000, minimum/maximum with adjacent admitted microseconds, two
out-of-range instants, invalid PostgreSQL literal year0 and both infinities.
The finite canonical values are literal reviewed expectations, not generated
from either production encoder. Closed test kind
`FINITE|NON_FINITE|OUT_OF_RANGE|INVALID_LITERAL|UNKNOWN` crosses one fixture
translator; UNKNOWN fails the test.

The existing Kotlin scalar test checks every finite literal against
appendInstant(6). A dedicated real PostgreSQL test first verifies all fourteen
parser/calendar expectations with read-only SELECTs and fixed SQLSTATEs. Only
after those checks does it invoke `loyalty_terminal_instant_v1`; absent V53,
this invocation is the specific expected undefined-function RED.

SQL JSON observation/receipt datetime parsing must later apply the inverse
astronomical mapping and exact canonical round trip within this interval.
Values outside PostgreSQL's signature range have no promised SQL admission;
the existing Kotlin domain remains wider. Infinity is an admitted PostgreSQL
value but a rejected formatter input; parser-invalid text cannot reach the
formatter. No raw sub-microsecond precision promise is added after PostgreSQL's
parser has rounded a timestamptz.

## Validation and gates

The complete RED command (including Kotlin compilation) was executed:

```powershell
mvn -B '-Dtest=LoyaltyTerminalGoldenVectorsTest,LoyaltyTerminalSqlWireParityTest,LoyaltyTerminalWireParityMigrationTest' test
```

Result: **2026-12-01T04:39:53-03:00**, **02:18 total**, **8 tests,
0 failures, 4 errors, 0 skips**. All **4 Kotlin tests passed**, including every
new finite boundary. All four SQL errors are intentional missing-helper gaps:
the new astronomical test completed all fourteen read-only PostgreSQL boundary
checks, then failed solely on the absent
`loyalty_terminal_instant_v1(timestamp with time zone)` at its invocation.
The other three errors remain the missing frame-hash invocation/regprocedure
lookups. Actual PostgreSQL 16.14 clean and V51-to-V52 migration paths succeeded.
No test failed from compilation, parser-state mismatch, or broken expectation.

Hygiene self-tests passed **11/11**, staged scanner passed **2,843 tracked
files**, and staged diff whitespace checks passed. Surefire reports remain
generated local artifacts under backend/target/surefire-reports. This RED does
not claim the unimplemented formatter or later gates passed.

Two independent reviews must approve this explicit contract amendment before
GREEN resumes. V53, production SQL, JDBC/Spring/writer registration, runtime
grants and activation remain absent. STATUS and media-broker are untouched.
E31 and E3 remain open; this is neither financial authority nor E32/E33 closure.

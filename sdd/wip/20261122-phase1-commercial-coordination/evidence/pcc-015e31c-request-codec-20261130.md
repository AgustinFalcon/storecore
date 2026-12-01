# PCC-015E31C — strict request JSON boundary (2026-11-30)

## Contract decision before RED

Base: origin/master `fbc39e7` (PR #504/E31A). E30 technical spec's frozen 16-field request tuple and E31A request factories are authoritative. This slice freezes only their JSON representation; it does not change request identity or implement a writer.

The exact flat object has 17 mandatory keys (including explicit JSON nulls):

```json
{"kind":"loyalty-bound-terminal-request-v1","schema":1,"requestKind":"BOUND_SETTLEMENT","commandId":"00000000-0000-0000-0000-000000000001","actorId":"1","operation":"TERMINAL_SETTLE","aggregateType":"ORDER","orderId":"10","reservationId":"00000000-0000-0000-0000-000000000002","policy":"loyalty-policy-v1","expectedReservationRevision":"1","sourceKind":"APPLICATION","applicationId":"20","observationHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","caseId":null,"expectedCaseRevision":null,"requestHash":"e1726ade48f171c52c7107bc3f901e75daab9dd94a0f5d05af4df32aeb3d4915"}
```

`kind` and numeric integral `schema:1` map to the first two frozen tuple fields. `requestKind` maps to the closed request kind. Remaining tuple members map in tuple order; SYSTEM is implicit in the domain factory (the tuple includes its fixed actor `1`, not a separately caller-selected realm). `requestHash` is required and must equal the hash independently reconstructed by the existing domain factory, never adopted as authority. `operation` and `aggregateType` cross existing closed translators and must match the terminal ORDER binding. Every decimal identity/revision is a positive signed-64-bit canonical ASCII decimal **string**, matching existing loyalty JSON codecs; schema alone is a JSON integer. UUIDs are canonical lower-case nonzero UUID strings. Hashes are exactly 64 lower-case hex characters.

All keys are required and extra keys fail closed. APPLICATION requires a positive applicationId; NO_APPLICATION/CONTRADICTORY_SET require null. BOUND_SETTLEMENT requires null caseId/expectedCaseRevision; BOUND_RECHECK requires a nonzero canonical UUID and positive revision. Unknown kinds/schema/policy/enums, invalid numbers/UUIDs/hashes, duplicate keys, trailing tokens, null/scalar/array/truncated JSON and E2/V51 shapes return only the closed `Unknown`; valid input returns `Decoded(request)`. No raw value, default or exception crosses decode. Encoding accepts only an existing valid request, emits the exact shape above, and must roundtrip all two-by-three request/source variants. This boundary validates immutable intent only; live authority observation recomputation remains E32/E33.

## Scope and evidence plan

Only `LoyaltyTerminalRequestCodec` in infrastructure, its closed decode result and behavior tests. Jackson remains infrastructure-only. No SQL/JDBC/Spring registration/caller/grant/activation/final snapshot, and no edits to published V41–V52. RED command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestCodecTest" test`. GREEN also covers existing E31A request/observation/results, E2 codec and ArchitectureBoundaryTest; repository hygiene and diff checks follow. Full E31/E3 and hosted/review gates stay pending.

## RED execution

The sandbox Maven invocation failed before compilation because Java could not resolve the working-directory real path. The escalated RED command reached test compilation and failed on missing `LoyaltyTerminalRequestCodec` and `LoyaltyTerminalRequestDecodeResult`; inference/readTree overload diagnostics were consequences of those absent types. BUILD FAILURE, 01:56, finished 2026-11-30T22:54:08-03:00. No production codec existed at this point. This is a compile RED, not a claimed failing runtime assertion.

The first expanded GREEN attempt compiled an earlier expression-bodied decode and failed with Kotlin's prohibition on early returns in expression bodies (43.588s, 22:55:56-03:00). The corrected block-bodied decode preserves closed early Unknown returns. This failed attempt is retained as evidence, not counted as GREEN.

The six maximum-Long tuple hashes in the test were independently generated with Node `Buffer.writeInt32BE` and `node:crypto` SHA-256: count 16, then each UTF-8 field's signed 32-bit byte length and bytes, with -1 for null. They cover both request variants and all three source variants. The small initial APPLICATION fixture is the pre-existing E31A independent golden.

## GREEN and hygiene

Command: `mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestCodecTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionSnapshotCodecTest,ArchitectureBoundaryTest" test` (escalated for Java real-path access).

Result: BUILD SUCCESS, 23 tests, zero failures/errors/skips, 02:04, finished 2026-11-30T22:58:16-03:00. Six new behavior tests cover the strict codec; twelve existing E31A tests, three E2 codec tests and two architecture tests also passed. Existing unrelated compiler warnings remain; this slice does not change them.

`node --test .github/scripts/repository-hygiene.test.mjs`: 11/11 passed. `node .github/scripts/repository-hygiene.mjs`: PASS, 2,792 indexed files, including these three staged additions. `git diff --check` and `git diff --cached --check`: clean. The change adds only the infrastructure codec/result, its tests and this evidence; published migrations and all existing files remain unchanged.

Local E31C implementation is verified within this boundary. No full backend regression, PostgreSQL/SQL parity, final snapshot codec, live-authority recomputation, E31/E3 closure, hosted CI, independent exact-head review, push, PR or merge is claimed. Those remain separate gates/cuts. No runtime registration, caller, grant or activation was added.

## Post-E31B rebase verification (2026-12-01)

After PR #506 merged, this slice was rebased without conflict onto `master` merge
`89c0ab1a73e3827fa134ec126f67492d287b0d80` (published V52 inert entrypoint).
The rebased implementation head before this evidence-only amendment was
`30f4a5f95e287e5b155f8e147c4cfbc9dfeeaf48`.

Command:
`mvn -B -f backend/pom.xml "-Dtest=LoyaltyTerminalRequestCodecTest,LoyaltyTerminalRequestTest,LoyaltyTerminalObservationTest,LoyaltyTerminalCommandResultTest,LoyaltyEarningProjectionSnapshotCodecTest,ArchitectureBoundaryTest,LoyaltyBoundTerminalContractMigrationTest" test`.

Result: `BUILD SUCCESS`, 25 tests, zero failures/errors/skips, 02:10, finished
2026-12-01T00:21:35-03:00. This includes the real PostgreSQL 16 V52 clean and
V51-to-V52 migration contract tests in addition to the strict request boundary.
The first sandboxed invocation did not reach Maven because Java could not resolve
the worktree real path; the identical command was rerun outside that filesystem
isolation and is the only run counted as GREEN.

Repository hygiene: 11/11 tests passed; scanner PASS over 2,802 tracked files.
`git diff --check origin/master...HEAD` passed and the worktree was clean before
this evidence-only amendment. Hosted CI, exact final-head receipts and merge remain
pending and are not claimed by this section.

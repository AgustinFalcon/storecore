VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: architecture
- independent of the security lane (this review did not read a security receipt)
- PR: #470, `feat(media): attest PID 1 ReadyAttestation::Ready from quota and families`
- URL: https://github.com/AgustinFalcon/storecore/pull/470
- branch: `feat/media-broker-4c-ready-attestation-20261128`
- base branch: `master`
- base SHA: `943164bbb12424cee41f79d8054d671e5804abf7`
- head SHA: `704c1f6baf931abd0c01fbb4ffd7063251d20790`
- exact range: `943164bbb12424cee41f79d8054d671e5804abf7...704c1f6baf931abd0c01fbb4ffd7063251d20790`
- diff identity: 5 files, 224 insertions, 39 deletions; the full three-dot diff was read
- numstat: `dbus.rs` 7/6, `ready.rs` 192/21, `sdd/STATUS.md` 11/10, `4-implementation/progress.md` 11/0, `meta.md` 3/2
- `git diff --check origin/master...HEAD` exited 0 with no output
- `git rev-parse HEAD` is `704c1f6baf931abd0c01fbb4ffd7063251d20790`
- `git rev-parse origin/master` is `943164bbb12424cee41f79d8054d671e5804abf7`. `git merge-base origin/master HEAD` is the same SHA
- `gh pr view 470` reports head `704c1f6baf931abd0c01fbb4ffd7063251d20790`, base `943164bbb12424cee41f79d8054d671e5804abf7`, the same five files
- hosted Verify run `46454504531` is `success` / `completed` on that exact head (`pull_request`, workflow Verify)
- no checkout, commit, push, or merge was performed. The worktree was already on `feat/media-broker-4c-ready-attestation-20261128` and was left there
- this review is not a GitHub approval, does not merge or retarget, and does not close or check off `003B-4C`, `003B-4B-3`, `003B-4B-4`, the Spring factory, HTTP, or TASK-005

## PR intent and SDD why

`gh pr view 470` reports the expected implementation PR. The body makes `Ready` a closed-type case of live readings ADR-001 already names, without amending ADR-001. `ReadyAttestation` is `Ready | Unavailable | Unknown`. `from_wire("READY")` is `Ready`; any other string that is not `UNAVAILABLE` stays `Unknown`. `from_effective` returns `Ready` only when `CPUQuotaPerSecUSec` is 100% (`1000000` / `1s` / `1000000us`, plus the timespan forms the parser accepts) and `RestrictAddressFamilies` denies `AF_INET`/`AF_INET6` (systemd dump `~AF_INET AF_INET6`, per-token `~AF_INET ~AF_INET6`, or an allow-list that does not name those families). Absence, a laxer value, or a token that is not a closed `AF_*` name stays `Unavailable`. PID 1 JobId `[0x3c;16]` asserts that evaluation on the live unit. The body does not close `MEDIA-NORMALIZE-003B-4C`. The Spring factory stays `Unavailable`. `003B-4B-3` and `003B-4B-4` stay open. There is no media HTTP, secret, deploy, tag, or publish, and no ADR change. The GitHub test-plan boxes remain unchecked.

On head `704c1f6baf931abd0c01fbb4ffd7063251d20790`:

- `sdd/STATUS.md` stays `En implementación`. The 2026-11-28 banner still says `4C sigue abierto`. Restart after `Allocated`, `InputSealed`, `Starting`, `Running`, `Terminating`, `Terminal`, and `Quarantined`, expected and unexpected Active inventory, mmap, FD, terminals without ACK, global quota, and RLIMIT stay attested. `CPUQuotaPerSecUSec` and `RestrictAddressFamilies` are now listed as attested. `ProtectHome` stays attested absent. The banner says this cut evaluates `ReadyAttestation::Ready` when PID 1 applies 100% quota and an inet deny-list, and that a family token outside the closed `AF_*` names stays `Unavailable`. It says the next cut is factory `Ready` (the broker already attests `ReadyAttestation::Ready`). It does not close `003B-4C`: the factory stays `Unavailable`. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. No media HTTP. The range does not add a master-vigente section for #470.
- WIP `progress.md` prepends `arranque 4C ReadyAttestation::Ready`. It records the `Ready` case, `from_wire("READY")`, `from_effective` of 100% `CPUQuotaPerSecUSec` plus an inet deny-list, JobId `[0x3c;16]`, and fail-closed `Unavailable` for absence, a laxer value, or a non-closed `AF_*` token. It does not mark `003B-4C`. The factory stays `Unavailable`. Media HTTP stays missing. Older entries that still say `Ready` was missing are the historical record of earlier cuts.
- WIP `meta.md` stays `implementation_in_progress`. After the merged #464 record, the handoff says `ReadyAttestation` stayed `Unavailable` on that merge, and that the `ReadyAttestation::Ready` cut evaluates 100% quota and the inet deny-list on PID 1 without closing `003B-4C` or the factory. It does not record a merge SHA for #470. `003B-4B-3`, `003B-4B-4`, `003B-4C`, and aggregate `003B-4B` remain open. HTTP stays behind those gates. Issue #7 stays the open issue.
- `plan.md` and `tasks.json` are outside the diff. `MEDIA-NORMALIZE-003B-4`, `003B-4B-3`, `003B-4B-4`, `MEDIA-NORMALIZE-003B-4C`, and TASK-005 remain `[ ]` / `pending`. The aggregate `003B-4` is still the only cut that may return factory `Ready`. `003B-4C` is still the real Linux harness (distinct principals, effective limits, SELF_TEST/NORMALIZE, termination, cleanup, and recovery). TASK-005 still closes only after the four sub-cuts, and none of them enable HTTP.
- ADR-001 is outside the diff. `Ready` still requires Linux amd64/arm64, cgroup v2, the dedicated user, `NoNewPrivileges`, namespaces, no `AF_INET`/`AF_INET6`, `KillMode=control-group`, `MemorySwapMax=0`, `memory.oom.group`, `TasksMax`, `CPUQuota`, RLIMIT, and SELF_TEST `Matched` inside that unit. Effective attestation must read the live unit and the real cgroup v2 files. Absence, `Unknown`, a looser value, or an unreadable property produces `Unavailable`. `003B-4B` sub-cuts still do not enable `Ready` individually. Only `4A+4B+4C` completes `003B-4`. This cut does not amend that text.

## Hosted Verify and focused validations

Verify run `46454504531` is a completed `pull_request` run with conclusion `success` on exact head `704c1f6baf931abd0c01fbb4ffd7063251d20790`. `gh run view 46454504531 --json conclusion,headSha,event,status,name,url,jobs` returns that identity. The workflow name is Verify. All 7 jobs concluded `success` and `completed`:

- repository-hygiene `141973662837`
- backend `141973889257`
- productive-routes-real-e2e `141973889203`
- media-broker-pid1 `141973889123`
- media-broker `141973889361`
- unified-access-real-e2e `141973889127`
- frontend `141973889374`

`gh run view 46454504531 --job 141973889123 --log` shows step `Start derived tmpfs and worker units through PID 1` completed with `dbus::tests::pid1_worker_ready_from_applied_properties ... ok`, then `test result: ok. 46 passed; 0 failed; 0 ignored` for the `pid1_` filter, and the mmap integration test `1 passed; 0 failed`.

Focused commands run in `/workspace/backend/media-broker` on this head, toolchain `1.100.0` from `rust-toolchain.toml`:

- `cargo +1.100.0 fmt --check` exited 0 with no output
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings` exited 0 (`Finished dev profile`)
- `cargo +1.100.0 test --locked` exited 0. Library tests: 97 passed, 0 failed, 46 ignored. `tests/pid1_mmap_after_seal.rs`: 0 passed, 1 ignored. `tests/protocol_vectors.rs`: 5 passed. `tests/snapshot.rs`: 6 passed. `tests/transport.rs`: 4 passed. Doc-tests: 0. Ignored tests are the root/PID 1 harness; this command did not run them. Hosted `media-broker-pid1` is the evidence for `pid1_worker_ready_from_applied_properties`

Name-only diff is exactly:

- `backend/media-broker/src/dbus.rs`
- `backend/media-broker/src/ready.rs`
- `sdd/STATUS.md`
- `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/4-implementation/progress.md`
- `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/meta.md`

`backend/media-broker/src/lib.rs` is outside the diff. It still begins with `#![cfg(target_os = "linux")]` and `#![forbid(unsafe_code)]`, and still declares `pub mod ready`. Kotlin, protocol, journal, reconcile, and the Spring factory are outside the diff. `BrokeredMediaCapabilityFactory.observe` still returns `Unknown` for a null command and `Unavailable` otherwise.

## Architecture review

- `ReadyAttestation` is a closed enum: `Ready`, `Unavailable`, `Unknown`. `from_wire` accepts only the exact literals `READY` and `UNAVAILABLE`. `from_wire("ready")` and `from_wire("unknown")` are `Unknown`. That is the wire decoder. It does not read PID 1.
- `from_effective` is the effective derivation. It returns `Ready` only when both arms pass, and `Unavailable` otherwise. It never returns `Unknown`. Unreadable, absent, or laxer readings stay `Unavailable`, which matches ADR-001's evaluation rule for a bad reading. `Unknown` stays the wire vocabulary for a string that is neither `READY` nor `UNAVAILABLE`.
- CPU matching is exact after `trim`: `1000000`, `1s`, `1 s`, `1000000us`, `1,000,000`. Those are the same literals as the pre-existing `cpu_quota_per_sec_applied` helper. `100%`, empty, `~`, `infinity`, and `n/a` stay `Unavailable`. The unit-file name `CPUQuota` is still not a property key. `CPUQuotaPerSecUSec` remains `Value::from(1_000_000u64)` with signature `t`. This diff does not change that encoding.
- `RestrictAddressFamilies` remains `(false, ["AF_INET", "AF_INET6"])` with signature `(bas)`. `PrivateNetwork=true` stays in the same derived list. The client still cannot supply method names, unit names, `Where`, or `ExecStart`.
- Family parsing is a closed `AddressFamily` enum. `AF_UNIX` and `AF_LOCAL` are `Unix`. `AF_INET` and `AF_INET6` are the only inet variants. Any other token, after stripping one leading `~`, surrounding quotes, and ASCII uppercasing, is `AddressFamily::Unknown`. A leading `~` on the whole string is the deny-list form (`~AF_INET AF_INET6` and `~AF_INET ~AF_INET6`). Deny-list `Ready` requires both inet families in that list. An allow-list without a leading `~` is `Ready` only when no token is inet. Empty, bare `~`, an empty token list, or any `Unknown` token returns false, so `from_effective` is `Unavailable`. The enum comment's "Unknown wire is `Unknown`" names `AddressFamily::Unknown`. The attestation result of that token is `Unavailable`, which is the fail-closed outcome this cut specifies.
- Tests lock that fail-closed path: `n/a`, `yes`, `error`, `AF_INET,`, `AF_INET6/AF_INET`, and `~AF_INET AF_INET6 n/a` are `Unavailable` beside a 100% quota. `AF_UNIX AF_INET AF_INET6` is `Unavailable`. The positive cases are `1000000` with `~AF_INET AF_INET6`, `1s` with `~AF_INET ~AF_INET6`, and `1000000` with `AF_UNIX AF_NETLINK`. The pre-existing `restrict_address_families_applied` helper still answers only "are inet families denied or absent" and does not reject unknown tokens. `Ready` does not use that helper. PID 1 `[0x3c;16]` calls `from_effective` on the live `systemctl show` strings.
- `derived_worker_ready_from_applied_properties` still feeds literal strings into `from_effective` after checking that the derived keys exist. It does not decode the zbus `Value`. The signature locks stay in `derived_worker_cpu_quota` and `derived_worker_restrict_address_families`. The live proof is `[0x3c;16]`, which hosted `media-broker-pid1` recorded as `ok` on this head. `[0x3a;16]` and `[0x3b;16]` still attest the applied family and quota properties. `SELF_TEST` `[0x22;16]` and `NORMALIZE` `[0x33;16]` are outside this diff and still start through the same `worker_properties` list.
- `ReadyAttestation` is still referenced from `ready.rs` and the dbus tests only. No broker job state becomes `Ready`. Daemon, protocol, journal, and reconcile are unchanged. The Spring factory is unchanged and still cannot return `Ready`. ADR-001's remaining requirements — cgroup v2 files, namespaces as a positive reading, `KillMode`, swap, OOM group, `TasksMax`, RLIMIT, and SELF_TEST `Matched` counted together — stay outside `from_effective`. Returning `Ready` from these two readings does not complete `003B-4` or `003B-4C`.
- The module comment says ADR-001 allows `Ready` when those two readings match, and the next sentence says this module does not close the factory or `003B-4C`. ADR-001 itself still requires the full sandbox. The comment is narrower than the ADR paragraph. STATUS, progress, and meta keep the gate open, and ADR-001 is not edited. That wording is not a separate behavior defect.
- STATUS, progress, and meta describe the broker attestation and leave `003B-4C` unmarked. No checkbox moves to `[x]`. `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, issue #7, and media HTTP stay open. The range adds no secret, tag, deploy, or publish step. No `store_id`, `store_hosts`, or shared-runtime type appears. The single-tenant baseline is unchanged.
- The GitHub body test-plan boxes remain unchecked. Hosted Verify `46454504531` is the evidence for this head. This review does not check off those boxes and does not treat `ReadyAttestation::Ready` as the close of `003B-4C`.

## P0–P3

- P0: none
- P1: none
- P2: none
- P3: none

## Residuals

- `003B-4C` stays open. `003B-4B-3`, `003B-4B-4`, aggregate `003B-4`, TASK-005, issue #7, and media HTTP stay open. The Spring factory stays `Unavailable`.
- ADR-001 is not amended. `from_effective` does not read the live cgroup v2 CPU file, namespaces, `KillMode`, swap, OOM group, `TasksMax`, RLIMIT, or SELF_TEST `Matched`. Those remain required before aggregate `003B-4` can return factory `Ready`.
- `ProtectHome` stays attested absent.
- `restrict_address_families_applied` remains the weaker pre-existing "property applied" check. The Ready predicate is the closed-enum parser.

## Conclusion

The exact range adds `ReadyAttestation::Ready` and derives it from live `CPUQuotaPerSecUSec` at 100% plus a `RestrictAddressFamilies` reading that denies `AF_INET` and `AF_INET6`. Unknown family tokens fail closed to `Unavailable`. `from_wire("READY")` is `Ready`; other non-`UNAVAILABLE` strings stay `Unknown`. D-Bus encodings stay `CPUQuotaPerSecUSec` type `t` at `1_000_000` and `RestrictAddressFamilies` type `(bas)` deny-list `(false, AF_INET, AF_INET6)`. PID 1 `[0x3c;16]` evaluated the live unit to `Ready` on Verify `46454504531`. `lib.rs` keeps `#![forbid(unsafe_code)]` and `pub mod ready`. The factory, `003B-4C`, `003B-4B-3`, `003B-4B-4`, HTTP, and TASK-005 stay open. Architecture verdict: APPROVED with no P0–P3. This file is not a GitHub approval, and does not merge, retarget, or close those gates.

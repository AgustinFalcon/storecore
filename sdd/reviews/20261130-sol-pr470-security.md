VERDICT: APPROVED

## Evidence identity

- provider: xAI
- model: grok-4.7-medium-fast (authorized substitute for gpt-5.6-sol-medium)
- effort: medium
- lane: security
- independent of the architecture lane (this review did not read `sdd/reviews/20261130-sol-pr470-architecture.md`)
- PR: #470 OPEN, `feat(media): attest PID 1 ReadyAttestation::Ready from quota and families`
- URL: https://github.com/AgustinFalcon/storecore/pull/470
- branch: `feat/media-broker-4c-ready-attestation-20261128`
- base branch: `master`
- base SHA: `943164bbb12424cee41f79d8054d671e5804abf7`
- head SHA: `704c1f6baf931abd0c01fbb4ffd7063251d20790`
- exact range: `943164bbb12424cee41f79d8054d671e5804abf7...704c1f6baf931abd0c01fbb4ffd7063251d20790`
- diff identity: 5 files, 224 insertions, 39 deletions; the full three-dot diff was read
- `git rev-parse HEAD` is `704c1f6baf931abd0c01fbb4ffd7063251d20790`
- `git rev-parse origin/master` is `943164bbb12424cee41f79d8054d671e5804abf7`
- `git ls-remote origin refs/heads/feat/media-broker-4c-ready-attestation-20261128` is `704c1f6baf931abd0c01fbb4ffd7063251d20790`
- `git ls-remote origin refs/heads/master` is `943164bbb12424cee41f79d8054d671e5804abf7`
- `git merge-base origin/master HEAD` is `943164bbb12424cee41f79d8054d671e5804abf7`
- `git merge-base --is-ancestor` of the base into the head exited 0
- `gh pr view 470` reports state OPEN, `isDraft` false, `mergeable` MERGEABLE, the same title, base `master`, head SHA, and 224/39 counts across 5 files
- commits in the range, oldest first: `1b2eee22af2c9d2cbbf07f5db6673442ff529149`, `b1bd36b79a32885af3f31fdaf596ec2558f036d7`, then `704c1f6baf931abd0c01fbb4ffd7063251d20790`. The reviewed tree is the head. The second commit is the unknown-token fail-closed fix. The third switches the unknown check to `AddressFamily::contains` for clippy
- `git diff --check origin/master...HEAD` exited 0 with no output
- `plan.md` blob `aceb276819fae6de78697002324060bd2327aed1` and ADR-001 blob `ede6364dd2230533a21c05012cfae0b14d2b8947` are identical on base and head
- toolchain used for local commands: `rustc 1.100.0 (0ef1bc386 2026-11-09)`, `cargo 1.100.0 (3acc79c0c 2026-11-05)`
- the worktree was already on the feature branch and was not checked out, committed, pushed, merged, or retargeted
- this file is not a GitHub approval, does not merge or retarget PR #470, and does not close or check off `003B-4C`, `003B-4B-3`, `003B-4B-4`, the Spring factory, HTTP, or TASK-005

## PR intent and SDD why

`gh pr view 470` says PID 1 already applies `CPUQuotaPerSecUSec=1000000` (`t`) and `RestrictAddressFamilies` deny-list (`(bas)`). ADR-001 does not need amendment. This cut makes `Ready` a closed-type case of those live readings. `ReadyAttestation` is `Ready | Unavailable | Unknown`. `from_wire("READY")` is `Ready`. Other non-`UNAVAILABLE` strings stay `Unknown`. `from_effective` returns `Ready` only when `CPUQuotaPerSecUSec` is 100% (`1000000` / `1s` / `1000000us`) and families deny `AF_INET`/`AF_INET6` (systemd dump `~AF_INET AF_INET6`, per-token `~AF_INET ~AF_INET6`, or an allow-list without those families). Absence or a laxer value stays `Unavailable`. PID 1 JobId `[0x3c;16]` asserts that evaluation on the live unit. The body says this cut does not close `MEDIA-NORMALIZE-003B-4C`, the Spring factory stays `Unavailable`, `003B-4B-3` and `003B-4B-4` stay open, and it does not add media HTTP, secrets, deploy, tag, or publish, and does not amend ADR-001. The GitHub test-plan boxes stay unchecked. The PR is OPEN and not merged.

On head `704c1f6baf931abd0c01fbb4ffd7063251d20790`:

- `sdd/STATUS.md` stays `En implementación`. The banner says the next cut is factory `Ready` and that the broker already attests `ReadyAttestation::Ready`. Restart after `Allocated`, `InputSealed`, `Starting`, `Running`, `Terminating`, `Terminal`, and `Quarantined`, expected and unexpected Active inventory, mmap, FD, terminals without ACK, global quota, RLIMIT, `CPUQuotaPerSecUSec`, and `RestrictAddressFamilies` stay attested. `ProtectHome` stays attested absent. This cut evaluates `ReadyAttestation::Ready` when PID 1 applies 100% quota and an inet deny-list. A family token that is not a closed `AF_*` name stays `Unavailable`. The banner says this document does not close `003B-4C`, the factory stays `Unavailable`, and `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. It adds no media HTTP.
- WIP `progress.md` adds `arranque 4C ReadyAttestation::Ready`. It says `from_wire("READY")` is `Ready`, `from_effective` produces it when quota is 100% and `RestrictAddressFamilies` denies `AF_INET`/`AF_INET6`, JobId `[0x3c;16]` evaluates the live readings, and absence, a laxer value, or a non-closed `AF_*` token stays `Unavailable`. It says `003B-4C` is not marked, the factory stays `Unavailable`, and media HTTP is still missing.
- WIP `meta.md` stays `implementation_in_progress`. The edited sentence says PR #464 left `ReadyAttestation` `Unavailable` on that merge, and that this cut evaluates 100% quota and the inet deny-list on PID 1 and does not close `003B-4C` or the factory. `003B-4B-3`, `003B-4B-4`, and `003B-4C` stay open. No live GO for Cloudinary, credentials, HTTP upload, deploy, or external homologation is added.
- `plan.md` is outside the diff. `MEDIA-NORMALIZE-003B-4C`, `003B-4B-3`, `003B-4B-4`, and TASK-005 remain `[ ]`. TASK-005 still closes only after the four sub-cuts, and none of them enable HTTP, live provider, secrets, deploy, or homologation.
- ADR-001 is outside the diff. `Ready` still requires Linux amd64/arm64, cgroup v2, the dedicated user, `NoNewPrivileges`, namespaces, no `AF_INET`/`AF_INET6`, `KillMode=control-group`, `MemorySwapMax=0`, `memory.oom.group`, `TasksMax`, `CPUQuota`, RLIMIT, and SELF_TEST `Matched` inside that unit. Any failure is `Unavailable`. This cut attests the quota and inet-family readings only. It does not satisfy the rest of that paragraph and does not close `003B-4C`.

## Hosted Verify and focused validations

Verify run `46454504531` is a completed `pull_request` run with conclusion `success` on exact head `704c1f6baf931abd0c01fbb4ffd7063251d20790`. `gh run view 46454504531 --json conclusion,headSha,event,status` returns that tuple. The run name is Verify, attempt 1, workflow Verify, display title `feat(media): attest PID 1 ReadyAttestation::Ready from quota and families`. All 7 jobs concluded `success` and `completed`:

- repository-hygiene `141973662837`
- media-broker-pid1 `141973889123`
- unified-access-real-e2e `141973889127`
- productive-routes-real-e2e `141973889203`
- backend `141973889257`
- media-broker `141973889361`
- frontend `141973889374`

`media-broker-pid1` step `Start derived tmpfs and worker units through PID 1` concluded success. The workflow file, outside this diff, runs `cargo +1.100.0 test --locked --all-targets -- --ignored --test-threads=1 pid1_`, which includes `pid1_worker_ready_from_applied_properties`. `media-broker` steps `Verify broker format, lints and Linux tests with the lockfile`, `Verify broker dependency licenses`, `Generate broker CycloneDX SBOM`, and `Fail closed on HIGH and CRITICAL broker CVEs` all concluded success.

Name-only diff is exactly:

- `backend/media-broker/src/dbus.rs`
- `backend/media-broker/src/ready.rs`
- `sdd/STATUS.md`
- `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/4-implementation/progress.md`
- `sdd/wip/20261116-catalog-media-upload-and-variant-gallery/meta.md`

`Cargo.toml`, `Cargo.lock`, workflows, `plan.md`, ADR-001, `tasks.json`, protocol, daemon, and the Spring factory are outside the range.

Commands run from `/workspace/backend/media-broker`:

- `cargo +1.100.0 fmt --check` exited 0 with no output
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings` exited 0 (`Finished dev profile in 0.08s`; the crate was already fingerprint-fresh)
- `cargo +1.100.0 test --locked` exited 0. Lib unit tests: 97 passed, 0 failed, 46 ignored. `tests/pid1_mmap_after_seal.rs`: 1 ignored. `tests/protocol_vectors.rs`: 5 passed. `tests/snapshot.rs`: 6 passed. `tests/transport.rs`: 4 passed. Doc-tests: 0. The ignored tests include the local PID 1 harness; this host did not run them. Ready unit tests that ran: `from_wire_ready_is_the_ready_literal`, `unbounded_cpu_quota_is_unavailable`, `unrestricted_address_families_is_unavailable`, `hundred_percent_quota_and_inet_deny_list_are_ready`, `allow_list_that_includes_inet_is_unavailable`, and `derived_worker_ready_from_applied_properties`

Additional probe, not a repo change: `/tmp/ready-probe` called the public `ReadyAttestation::from_wire` and `from_effective` of this crate (`cargo +1.100.0 run --manifest-path /tmp/ready-probe/Cargo.toml --offline`). The first run exited 2 because the probe expected `"1 s "` to be `Unavailable`; `cpu_quota_is_100_percent` trims, so that string is the accepted `1 s` spelling and is `Ready`. The corrected probe exited 0. Recorded `Ready` inputs: quota `1000000`, ` 1000000 `, `1s`, `1 s`, `1 s `, `1000000us`, `1,000,000` paired with `~AF_INET AF_INET6`; families `~AF_INET AF_INET6`, `~AF_INET ~AF_INET6`, `~af_inet af_inet6`, surrounding whitespace, duplicate `AF_INET`, `~AF_INET AF_INET6 AF_UNIX`, `AF_UNIX`, `AF_LOCAL`, `AF_UNIX AF_NETLINK`, `af_unix`, and `AF_PACKET`, each with quota `1000000`. Recorded `Unavailable` families with quota `1000000`: empty, whitespace, `~`, `~ `, `~~`, `n/a`, `yes`, `error`, `AF_INET,`, `~AF_INET`, `~AF_INET6`, `~AF_INET AF_INET`, `AF_INET`, `AF_INET6`, `AF_UNIX AF_INET6`, `AF_UNIX AF_INET AF_INET6`, `~AF_INET AF_INET6 n/a`, `~AF_INET AF_INET6 AF_NOT_A_FAMILY`, `AF_NOT_A_FAMILY`, `AF_PACKET AF_NOT`, `~AF_UNIX`, `AF_INET ~AF_INET6`, `"~AF_INET" "~AF_INET6"`, and `2 10`. Recorded `Unavailable` quotas even with `~AF_INET AF_INET6`: empty, whitespace, `~`, `infinity`, `n/a`, `N/A`, `100%`, `1S`, `2000000`, `2s`, `500000`, `01000000`, `+1000000`, `1000000 usec`, `10000000`, `1.0s`. Wire: exact `READY` is `Ready`; `ready`, `Ready`, `READY `, ` READY`, `READY\n`, and empty are `Unknown`; `UNAVAILABLE` is `Unavailable`.

`backend/media-broker/src/lib.rs` is outside the diff. Line 2 is still `#![forbid(unsafe_code)]`. The new `ready.rs` lines and the `dbus.rs` test edits contain no `unsafe`. `Cargo.toml` still has `unsafe_code = "deny"` and is outside the diff.

## Security review

`worker_properties` is unchanged. `CPUQuotaPerSecUSec` remains internal `Value::from(WORKER_CPU_QUOTA_PER_SEC_USEC)` with `WORKER_CPU_QUOTA_PER_SEC_USEC = 1_000_000`. `restrict_address_families` still takes no arguments and returns `Value::from((false, vec!["AF_INET".to_owned(), "AF_INET6".to_owned()]))`. The client cannot supply the quota or the family list. `PrivateNetwork` stays `true` immediately before those properties. `LimitCPU` stays `RLIMIT_CPU`. The string key `CPUQuota` stays absent. `ProtectHome` stays omitted. The diff does not change that unit.

`ReadyAttestation` is a closed enum: `Ready`, `Unavailable`, `Unknown`. It has no `Display` or serde impl. `from_wire` matches the exact strings `READY` and `UNAVAILABLE` and maps every other string to `Unknown`. It does not trim, case-fold, or accept a prefix. `ready`, `Ready`, surrounding whitespace, and a trailing newline stay `Unknown`. There is no production caller. Workspace search shows `ReadyAttestation` only in `ready.rs` and the `dbus.rs` tests. The broker protocol, daemon, and Spring factory are outside the diff, so a wire token cannot elevate the factory. `BrokeredMediaCapabilityFactory.observe` still returns `Unknown` when the helper command is null and `Unavailable` otherwise.

`from_effective` returns `Ready` only when both predicates hold, and `Unavailable` otherwise. It never returns `Unknown`. An unreadable or laxer reading is not promoted.

`cpu_quota_is_100_percent` trims and then requires exact equality with `1000000`, `1s`, `1 s`, `1000000us`, or `1,000,000`. Those are spellings of one CPU-second per second, matching the internal `1_000_000` usec constant. Empty, whitespace, `~`, `infinity`, `n/a`, `N/A`, `100%`, a different magnitude (`500000`, `2000000`, `2s`, `10000000`), a leading zero, a leading plus, and `1.0s` stay `Unavailable`. Case-distinct `1S` stays `Unavailable`. The comma form is an exact alternate spelling of 1000000, not a smaller value.

`families_deny_inet` fails closed on empty, whitespace, a bare `~`, and `~~`. A leading `~` selects deny-list semantics: `Ready` requires both `AF_INET` and `AF_INET6` after a closed-name parse. Partial deny (`~AF_INET`, `~AF_INET6`, `~AF_INET AF_INET`) is `Unavailable`. A deny-list that also names `AF_UNIX` still requires both inet families and does not drop the inet denial. Without a leading `~`, the string is an allow-list: any `AF_INET` or `AF_INET6` token, including a second token that itself carries `~`, is `Unavailable`. `AF_UNIX` and its alias `AF_LOCAL` are non-inet. An allow-list of only those names is `Ready` because inet is absent, which is the PR contract, not an unrestricted reading. `~AF_UNIX` does not deny inet and is `Unavailable`.

`AddressFamily` is a closed list. `from_wire` uppercases ASCII and maps every other token to `Unknown`. `families_deny_inet` returns false if the token list is empty or contains `Unknown`. That covers `n/a`, `yes`, `error`, a trailing comma, a slash-joined pair, numeric ids `2 10`, a glued quote form `"~AF_INET" "~AF_INET6"`, and a deny-list that also carries `AF_NOT_A_FAMILY`. Unknown tokens are not treated as non-inet and cannot complete an allow-list. Duplicate inet names do not weaken a deny-list that also contains both families. Case folding accepts `~af_inet af_inet6` and `af_unix` as the same closed names.

The predicate does not claim full network-egress denial. A deny-list of `AF_INET` and `AF_INET6` still permits other known families. An allow-list of `AF_PACKET` or `AF_UNIX AF_NETLINK` is `Ready` because those lists omit inet. That matches the PR body. It does not read `PrivateNetwork`, namespaces, or `AF_PACKET`. The derived unit still sets `PrivateNetwork=true` and the `(bas)` deny tuple beside that parser. STATUS, progress, and meta describe inet denial and 100% quota, and they keep the factory and `003B-4C` open. They do not say this `Ready` is the ADR-001 sandbox or that egress is fully closed.

`pid1_worker_ready_from_applied_properties` (JobId `[0x3c;16]`) panics if `StartTransientUnit` fails, then requires `from_effective` of the live `CPUQuotaPerSecUSec` and `RestrictAddressFamilies` strings to be `Ready`. A failed start is not `Ready`. The assertion text prints those property values only on failure of this ignored test. No production log or `eprintln` was added. The pre-existing `#[cfg(test)]` helper `restrict_address_families_applied` still ignores unknown tokens. It is not called by `from_effective`. The Ready PID 1 test uses `from_effective`. Hosted success of that test means the live readings parsed as `Ready` under the strict parser.

The diff adds no secret, credential, HTTP route, deploy, tag, or publish step. It does not retarget Java. `plan.md` checkboxes stay `[ ]`.

## Open residuals

- `003B-4B-3`, `003B-4B-4`, `003B-4C`, `003B-4`, TASK-005, and #7 stay open. The Spring brokered factory stays `Unavailable` or `Unknown`. Media HTTP stays absent
- ADR-001 `Ready` still requires the rest of the sandbox paragraph. This attestation is only 100% `CPUQuotaPerSecUSec` plus inet denial. `ProtectHome` stays absent. `LimitCPU` stays `RLIMIT_CPU` and distinct from `CPUQuotaPerSecUSec`
- `Ready` does not attest `PrivateNetwork` or the absence of `AF_PACKET`, `AF_NETLINK`, or other non-inet families. The applied unit remains a deny-list of `AF_INET`/`AF_INET6` with `PrivateNetwork=true`, which still permits those other families. An allow-list that simply omits inet is also `Ready`
- the `#[cfg(test)]` helper `restrict_address_families_applied` still accepts unknown tokens. It cannot change `ReadyAttestation`. The production parser fails closed on them
- `from_wire("READY")` is an exact closed token with no production caller and no authentication of its own
- media HTTP, multipart, provider live, secrets, deploy, tag, and publish

## Findings

P0: none.

P1: none.

P2: none.

P3: none.

## Verdict

APPROVED for exact head `704c1f6baf931abd0c01fbb4ffd7063251d20790` over base `943164bbb12424cee41f79d8054d671e5804abf7`. Verify `46454504531` is 7/7 on that head, including `media-broker-pid1` `141973889123` and `media-broker` `141973889361`. The range is `ready.rs`, `dbus.rs` tests, `STATUS.md`, `progress.md`, and `meta.md`: 224 insertions and 39 deletions. `from_effective` returns `Ready` only for an exact 100% quota spelling and a closed-name family reading that denies both `AF_INET` and `AF_INET6`, either as a deny-list containing both or as an allow-list containing neither. Empty, `~`, partial deny, allow-lists that include inet, and unknown tokens stay `Unavailable`. `from_wire` elevates only the exact string `READY`. `lib.rs` still has `#![forbid(unsafe_code)]`. No new HTTP, secret, dependency, deploy, or tag. `003B-4C` and the Spring factory stay open. This file is not a GitHub approval and does not merge, retarget, or close `003B-4C`, `003B-4B-3`, `003B-4B-4`, the factory, HTTP, or TASK-005.

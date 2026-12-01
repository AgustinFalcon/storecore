VERDICT: APPROVED

# PR #529 — TASK-005 4B-3c architecture review after P2 fixes

- Reviewed code head: `2e899fab2eca1441bd1958d5dd65995349ea15bd`.
- Reviewed base: `534b2eefa5fca6a743d5bbcfc3b33a4620787256`.
- Reviewer: independent Codex architecture subagent, requested GPT-6.1 Sol medium; runtime model/effort were not independently exposed.
- Scope: worker-only terminate, durable ACK before mount cleanup, Retained restart and budget retention. Approval applies to this code head, not to hosted CI or deployment.

The first review of `b3737341` found two P2s: an empty but surviving worker cgroup could be accepted as termination proof, and an already-Terminating retry could bypass closed admission. The updated inventory treats an empty cgroup attached to a loaded worker as residual and preserves orphan cgroups as Unknown with no stop. The daemon checks admission before the Terminating retry effect. Regression tests cover termination, post-ACK cleanup, orphan no-stop and closed-admission retry. The re-review found no remaining P0–P3 issues in the full PR diff and SDD 4B-3c scope.

`git diff --check` passed. The reviewer inspected Rust tests and PID1 helpers but did not execute Rust tests locally. The implementer ran `cargo fmt --all -- --check`; tests/clippy could not link on Windows because MSVC `link.exe` is missing. Hosted Verify 7/7 and exact final-head review remain separate gates.

VERDICT: APPROVED — SDD amendment only; PR #572 remains NO-GO.

# Wallet real-login blocker — security SDD review

- Repo/PR: `AgustinFalcon/storecore` / https://github.com/AgustinFalcon/storecore/pull/572.
- Compared previous head `b5dee2abf25500940fba9a7958f9727750282b09` with local amendment head `06fd73327b1e93312cc7c588c131ea70336c8e56`. This is not a final-master code review.
- Independent security lane; OpenAI/Codex; requested GPT-6.1 Sol, medium; actual runtime identity not independently attested.
- Full four-file documentation diff and published V20 checked; V20 blob matches current master (`3dd7737052420087d728697c725713130aa07fb4`). `JdbcAccessChallengeStore` writes `destination.name`; backend unknown path resolves HOME. V58 belongs to E33-L, V59 unreserved. Diff hygiene passed.
- No P0–P3 in the amendment. Required future evidence covers CUSTOMER single/dual login, USER→HOME, real persistence/replay/cookies/CSRF, PG16 pristine+seeded upgrade and runtime role, and real browser return. Synthetic wallet tests do not clear this gate. No product edit, SQL, push or merge.

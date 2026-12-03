VERDICT: APPROVED — SDD amendment only; PR #572 remains NO-GO.

# Wallet real-login blocker — architecture SDD review

- Repo/PR: `AgustinFalcon/storecore` / https://github.com/AgustinFalcon/storecore/pull/572.
- Compared previous head `b5dee2abf25500940fba9a7958f9727750282b09` with local amendment head `06fd73327b1e93312cc7c588c131ea70336c8e56`. This is not a final-master code review.
- Independent architecture lane; OpenAI/Codex; requested GPT-6.1 Sol, medium; actual runtime identity not independently attested.
- Four SDD files only; `git diff --check` passed. Confirmed backend path/wire translator lacks wallet destination, V20 CHECK rejects it and JDBC persists enum names. Enum-only expansion would break dual challenge.
- No P0–P3 in the amendment. It correctly reopens AC1, keeps V58 for E33-L, reserves no V59 and requires reviewed allocation plus forward migration, real login/challenge/PG/browser tests and final-base reviews/CI. Historical frontend GO is not backend/migration GO. No product edit, SQL, push or merge.

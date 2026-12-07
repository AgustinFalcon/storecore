# PCC-015E33LR0A — raw artifact reconciliation contract

Status: **proposed documentary refinement; separate REC-02 implementation
approval remains pending**.
Local preparatory REC-02 slice is authorized by the coordinator on 2026-12-04,
isolated from #587 head `afce69fdb6076b38d200aec7120dc0e96724e7f6`.
This is not REC-02 completion or runtime GO. See the bounded task below.
This contract specifies follow-on work, not its implementation or GO. The
[catalog observation contract](e33l-r0a-runtime-catalog-proof.md),
[named manifest](e33l-r0a-acl-manifest.md) and
[effective-role prerequisite](e33l-effective-role-precondition.md) remain gates.
No SQL, grants, role provisioning, owner transfer, migration allocation,
runtime cutover, application execution or connector activation is authorized.

## Baseline and immutable input

The documentary branch starts at merged #585 master
`a1f44f5f50c33a5d544a081e46e90307392c4355`. Its source capture ran on
#585 head `d296c203e4407bace88d0e839af6f5eb053110e3`, whose master base was
`1b2f391a960e3ff969531a4f70e966014026614b`. The coordinator reports successful
fresh PG16 observation in [run 47424025882](https://github.com/AgustinFalcon/storecore/actions/runs/47424025882),
artifact `15888473398`, synthetic merge
`c0fcf5d645cb8c7c48c18b20328e61ed37afbab3` with those base/head parents,
catalog SHA-256
`d40dd8cd7088624a743ceeccdfc9d72b75180b84e7ea7a07a3583b24085d5a19`,
57 successful Flyway records and 57 matching migration blobs.
These are attributed coordination inputs, not a new artifact inspection in
this documentary cut. A future reconciler must independently verify those
identities and bytes before accepting a reconciliation result.
The [local capture receipt](../evidence/pcc-015e33lr0a-pristine-capture-local-20261204.md)
records an earlier run; its checksum must not be substituted for this artifact.
Neither raw capture success nor this proposal establishes postmerge Verify or
runtime readiness.

Future reconciliation consumes existing files only. It must verify the JSON
bytes against `catalog.sha256`, reject an unsupported format, and preserve the
original files unchanged. Record full source commit, actual synthetic/base/head
identities, run/artifact IDs, artifact digest, migration executable hash,
published migration hashes, Flyway success/checksums and PG16/read-only snapshot
identity. Compare migration blobs to the exact source checkout; do not equate
the observer, offline executor and runtime principal. A checksum checks byte
integrity; trusted run provenance is a separate requirement. Missing provenance
blocks acceptance, even if exploratory rows can be marked Unknown.

## Proposed tasks before implementation

- REC-01: freeze and review this input/output and privilege-semantics contract;
  record unresolved source fields and acceptance tests. Documentary scope only.
- REC-02: after separate bounded implementation approval, implement an offline
  artifact decoder and ACL/reachability evaluator, with no database connection,
  shell execution, environment repair or mutation commands in generated output.
- REC-03: reconcile every named manifest object and exact overload with the
  artifact, including unexpected objects and negative signatures. Emit a named
  discrepancy worksheet, preserving unknowns rather than approving an allowlist.
- REC-04: produce a separately reviewed statement/column worksheet for identity
  and the local E33-L MP path first, then explicitly queue remaining callers.
  Partial coverage cannot freeze the full datasource grant manifest.
- REC-05: specify historical mixed-owner provenance and executor evidence in a
  separate reviewed fixture contract before any historical fixture execution.

REC-02A remains in progress; bounded local children REC-02B and REC-02C are
completed by their separate hosted closeouts. Overall REC-02, this contract's
separate implementation-approval gate, and REC-03/04/05 remain pending. None
inherits implementation authority from the capture-only implementation of
#585 or from completion of either bounded child.

## Closed result model and responsibility boundaries

### REC-02C bounded positive ACL witness composition (completed by PR #593)

Coordinator authorization on 2026-12-04 permits this isolated local slice from
exact #591 head `95027cb005845d07e307fffde9b739fb0781fd57`, using SDD-kit and
ub-mode. This overrides the earlier documentary-only restriction only for the
following pure local composition. Parent REC/R0A tasks remain pending.

Observable contract: `EffectiveAcl.evaluate(artifact, identity, privilege,
principal)` accepts only an actual protected decoder-produced artifact instance,
an exact closed ObjectIdentity, a closed Privilege and an explicit principal
present in captured roles. A copied status/index, forged prototype or raw JSON
is not an artifact. Missing principal produces Unknown; the captured observer's
current_user is never defaulted to a runtime identity. Results describe
hypothetical offline authority for the requested captured role, not a live
runtime observation or usable operation. ACL, graph and exact column parent
binding all originate in that protected instance with one digest.

The composition reuses the ACL parser/default policy and independent graph
traversal. Current context unions PUBLIC, direct and INHERIT evidence. Every
SET-reachable identity is a separate AfterSet context evaluated for its own
INHERIT reachability. SET alternatives never authorize the current context.
Each positive witness carries requested/exact ACL object, privilege, raw ACL,
default-source marker, grantor/grantee, explicit grant option, source JSON path,
digest and separate sourced SET/INHERIT edge paths. Results and nested evidence
are immutable and deterministic for identical artifact bytes and query.
The graph retains one deterministic path per identity; this is a bounded
positive witness collection, never an exhaustive path enumeration.

SELECT/INSERT/UPDATE/REFERENCES column queries union their own ACL with only the
exact same-artifact table parent's ACL. Relation-only privileges cannot be
manufactured by a column. Sequence privileges remain kind-specific; functions
require exact opaque identity arguments. NULL/defaults and explicit empty ACLs
retain REC-02A meaning. Default creation policies are not applied to existing
objects. Owner self-revocation is respected; default ACL owner entries can be
positive evidence without inventing implicit owner grant options. Superuser,
owner structural authority, predefined-role blanket authority and implicit
pg_database_owner membership are not interpreted. Their absence from witnesses
does not deny them. Malformed or unsupported evidence remains Unknown.

Bounds: at most 128 captured roles, 2,048 membership edges, 65,536 ACL characters
per evaluated object and 512 total witnesses over current and SET contexts.
Exceeding a bound returns Unknown with no partial witness collection. Coverage
is always Unknown, including positive results. No Denied, Complete, GO,
allowlist/minimum-grant claim or executable recommendation is emitted.

Ordered local tasks: (1) behavior tests with honest RED, (2) minimal protected
artifact access and pure witness composition with GREEN, (3) adversarial
regressions, affected suites, syntax/whitespace/staged hygiene and SDD-kit
candidate/baseline conflict validation, preserving tooling failures as limits.
Evidence: `../evidence/pcc-015e33lr0a-rec02c-local-20261204.md`.
The pure implementation used no DB/SQL, CLI adapter, process execution,
audio/NVDA, or role/ACL/migration mutation.
Hosted CI, exact-head reviews, PR and merge evidence for this child are recorded
in the closeout below. This scope does not authorize parent-task closure or
runtime activation.
No PG16 oracle, complete source authentication, dependency/sequence necessity,
namespace prerequisites, RLS/function-body safety, historical provenance or
REC-03/04/05 reconciliation is established by this slice.

Hosted child closeout: implementation PR #593 merged exact reviewed head
ba61e29aa8794aabdd08497edd2f640f61674755 as merge commit
acc846ba24d4ed3fc3102c1be4c253f24d1e48dd. Its PR Verify run
47537948362 and post-merge Verify run 47542198139 both passed 7/7.
The bounded child closes only PCC-015E33LR0A-REC02C; the parent REC-02/R0A
and all live identity, historical ownership/executor, full ACL, PG16,
REC-03/04/05 and activation gates remain open. See the linked evidence file for review metadata limitations and unavailable historical proof.

### REC-02B bounded local artifact decoder (completed by PR #595)

This bounded child is completed with the merged evidence in
`../evidence/20261204-rec02b-bounded-hosted-closeout.md`. Its completion does
not close REC-02/R0A or establish historical provenance, REC-03/04/05, or
runtime readiness.

Coordinator authorization on 2026-12-04 permits this isolated local slice from
`4e996e9a350075d493f8c683bc5d25e54402b099`, with SDD-kit and ub-mode. No parent
task closes. Source verification and exact binding are distinct from ACL
authority and coverage. The observable result is either ConsistentSource with a
read-only exact identity index, or blocking Unknown with no usable index.
Coverage remains Unknown in both cases. No Denied or runtime GO is emitted.
ConsistentSource means consistency conditional on the caller's attestation,
not authenticity established by this module. `ArtifactReceipt.fromWire` requires
the explicit closed `ReceiptTrust.CallerAttestedExternalVerification` assertion;
its public constant is an API precondition, not cryptographic evidence. Plain
receipts, default trust and wire fields claiming trust return Unknown. A caller
unable to establish external trust must not provide that assertion.

The pure input boundary accepts original catalog bytes, exact catalog.sha256
sidecar bytes, an EXTERNALLY authenticated run/artifact/merge-parent receipt,
supplied migration blobs and the supplied offline-executor executable blob.
The caller owns receipt authentication; a JSON field claiming trust does not
provide authentication. The receipt must independently bind the original digest,
source/synthetic merge, ordered base/head parents, run/artifact IDs and distinct
offline executor identity/executable digest. The collector supplies none of the
run/artifact or executor provenance: absent external receipt blocks acceptance.
The decoder does not download or authenticate hosted receipts itself.

Separate digest/provenance verification, collector decoding and identity binding.
Verify byte hashes before bounded strict UTF-8 JSON decoding; reject duplicate
JSON keys, excessive depth/size, NUL and malformed Unicode. Preserve original
numeric identities exactly: collector numeric lexemes must be canonical signed
integers (no decimal, exponent or negative zero) within the safe integer range,
validated before JSON.parse/Number conversion so rounding cannot bind a different
column ordinal, migration rank or checksum. Preserve original
bytes, metadata, raw NULL/empty ACLs, digest and JSON paths defensively. Normalize
collector nullable json_agg fields to empty collections only when explicitly
present. Verify supplied migration inventory/hash equality and one successful SQL
Flyway row per supplied script; preserve Flyway checksums without claiming a
Flyway checksum recomputation or historical execution proof.

Exact identities: database(name), schema(name), relation(schema,name), live column
(schema,relation,attnum,name), function(schema,name,identity arguments opaque).
No splitting or normalizing argument text, qualified names or delimiters. Missing
and invalid lookup identities yield Unknown; duplicate identities, conflicting
column ordinal/name identities and orphan columns block the artifact. PG16/read
only is required. Recognized ordinary/partitioned tables and sequences retain
ObjectKind; indexes/composite/toast are explicitly irrelevant to ACL evaluation.
Views, foreign tables, unsupported relation/function kinds stay blocking Unknown.
No schema completeness, grant, membership, RLS, dependency interpretation or
function-body safety is inferred from raw metadata.

Ordered local tasks and gates:

1. Add this scope and behavior tests; observe RED before production code.
2. Implement bounded verification, closed boundary types and immutable exact index;
   observe GREEN on source/provenance, malformed/adversarial and tuple binding cases.
3. Run ACL/collector/hygiene regressions, syntax/whitespace/SDD JSON checks and the
   Desktop conflict validator against candidate and unchanged baseline. Record
   tooling failures as limitations. Persist evidence before local commit.

Implementation evidence: `../evidence/pcc-015e33lr0a-rec02b-local-20261204.md`;
merged closeout and hosted gates:
`../evidence/20261204-rec02b-bounded-hosted-closeout.md`. No CLI, file I/O,
SQL, DB, process or network adapter; only Node's built-in cryptographic hash.
REC-02 as a whole, REC-03/04/05, historical provenance and PG16 oracle remain open.

### REC-02A local preparatory task (proposed completed by this closeout PR)

Observable acceptance: pure Node modules decode ACL text without executing SQL,
distinguish NULL defaults from empty ACLs, retain grantor/grant-option metadata,
and traverse captured member-to-role INHERIT and SET options independently.
The smallest first slice covers table/column/sequence/schema/database/function
ACL defaults, quoted ACL names, unknown tokens and cycles. ACL answers are
strictly local to decoded ACL entries; coverage is always Unknown. Unsupported
or malformed input returns Unknown and never a confinement/manifest verdict.
An absent ACL grant also returns Unknown because complete authority is outside
this slice; no Denied result is emitted. Explicit `*` supports grantOption true;
all unresolved grant options are null, including implicit owner authority.
Reject NUL and malformed UTF-16 at the boundary for ACL wire and supplied
identities/owners/graph names; valid quoted newline and Unicode remain allowed.
Use guarded closed JavaScript classes (module-private constructor token, static
instances and one fromWire per vocabulary), matching adjacent dependency-free
`.mjs` capture tools and Node's built-in test runner. No TS runtime dependency.

Responsibilities: ACL boundary parser, pure ACL evaluator, independent graph
traversal. Tests precede implementation. Required RED/GREEN evidence goes in
`../evidence/pcc-015e33lr0a-rec02a-local-20261204.md`.
Remaining REC-02: immutable artifact/digest/provenance adapter, complete catalog
decoder, exact object/function/column binding, special predefined-role and owner
authority, database-owner implicit role, SET-identity then inherited evaluation,
source-path rows and PG16 oracle validation. REC-03/04/05 remain untouched.
No CLI, file mutation, network/process adapter or executable recommendations.

The future domain owns finite privilege, object-kind, consumer-kind, evidence
source and result vocabularies. Use closed types with an Unknown case and a
single boundary translator; no raw status strings in worksheet consumers.
Separate artifact decoding, role traversal, ACL evaluation and discrepancy
reconciliation, each with one responsibility. The domain must not import
database, HTTP, UI or process-launch adapters.

Distinguish ACL result Granted, Denied and Unknown from coverage Complete or
Unknown, and from review disposition. Denied means the captured, complete
authority model denies a named privilege; it never means a behavioral operation
was executed. An observed positive grant can remain Granted while unresolved
escape paths keep confinement coverage Unknown. Missing rows, fields, identities,
unrecognized enum/ACL tokens, unsupported semantics or unresolved dependencies
cannot become Denied. Unknown blocks any completeness or minimum-grant claim.

## Proposed PG16 evaluation algorithm

1. Decode objects by schema-qualified names, live column identity and exact
   function identity arguments. Preserve the source JSON path, raw value and
   checksum on each derived row. Never match overloads by name alone or derive
   a sequence name from a naming convention. Classify irrelevant relation kinds
   explicitly; unsupported kinds stay Unknown. Detect duplicates and missing
   manifest objects as blocking discrepancies.
2. Decode PostgreSQL ACL arrays and ACL items with their actual quoting/escaping,
   grantor, grantee, privilege and grant-option semantics. Preserve NULL and an
   explicit empty ACL distinctly. NULL uses PG16 object-kind defaults; it does
   not mean no access. PUBLIC is a pseudo-principal, not a membership edge.
   Current creator/schema `pg_default_acl` policy describes object creation;
   do not add it again to existing objects or infer past policy from it.
3. Build directed member-to-role graphs from captured PG16 membership options.
   Compute INHERIT and SET reachability separately with complete edge paths,
   cycle protection and every relevant option. For each SET-reachable identity,
   calculate its inherited privileges separately; SET access is an escape path,
   not an ordinary current-user grant. Record ADMIN edges and provisioning
   hazards separately rather than treating ADMIN as table access. Account for
   implicit `pg_database_owner` membership from the captured database owner.
   Missing predefined-role semantics or external authorities remain Unknown.
4. Union applicable direct, PUBLIC and inherited ACL grants for each identity.
   Report grant options separately. Report ownership, superuser and other role
   flags as independent structural/security authority; do not equate ownership
   with an unconditional DML grant. Owner ALTER/DROP and grant-option authority
   remain confinement failures even if an ordinary ACL privilege was revoked.
   Freeze and validate PG16 special cases before marking coverage Complete.
5. Evaluate database CONNECT/TEMP/CREATE and schema USAGE/CREATE separately.
   For each live column calculate SELECT, INSERT, UPDATE and REFERENCES as the
   union of applicable relation and column ACLs. A NULL column ACL does not
   cancel a relation grant. Retain relation-only privileges separately, including
   DELETE/TRUNCATE/TRIGGER; column grants cannot manufacture them. Distinguish
   object ACL access from namespace prerequisites and actual usable operation.
6. For each captured sequence evaluate USAGE/SELECT/UPDATE and attach the exact
   dependency evidence for its identity/default column. Expand historical broad
   sequence grants into final named rows. An ACL or dependency alone cannot
   establish whether a legitimate INSERT requires a sequence grant; runtime
   sequence UPDATE/setval remains forbidden by the parent contract.
7. For functions evaluate exact-signature EXECUTE, including default PUBLIC and
   inherited/SET routes. Attach owner, security mode and captured search_path.
   Compare both approved and denied signatures, especially helpers, triggers,
   dormant writers and V48-V57 replacements. SECURITY DEFINER metadata does not
   prove a safe body or confer its owner's direct table rights to the caller.
   Do not call functions or regrant trigger-function EXECUTE to repair a probe.
8. Reconcile each result against manifest expectation and reviewed caller need.
   Emit excess, missing, owner discrepancy, absent object and Unknown evidence
   with exact supporting paths. Current authority is observation, not legitimate
   minimum need; no output row may become an executable grant recommendation.

Before trusting this evaluator, a separately approved validation cut must compare
its semantics to catalog privilege/reachability results on disposable PG16.
No such oracle, fixture provisioning or SQL execution is included here. Required
cases include NULL/empty ACLs, quoted names, PUBLIC/default EXECUTE, grant options,
relation-to-column coverage, owner self-revocation, implicit database-owner role,
multiple/cyclic memberships, SET without INHERIT and INHERIT without SET. Unknown
fields/tokens and unsupported object kinds require explicit fail-closed cases.

## Worksheet and source-use acceptance

Produce deterministic output keyed by object/column/signature, runtime identity,
operation, raw/default ACL source, effective result, authority path, manifest
expectation, caller classification, discrepancy and unresolved evidence. Keep
fresh and historical datasets separate and bind every derived file to the raw
digest and evaluator version. Never overwrite the raw receipt.

For every reviewed caller record source revision/path/statement, SELECT
expressions, predicates, joins, RETURNING reads, INSERT/defaults, UPDATE targets,
ON CONFLICT reads/writes, row locks and trigger/deferred effects. Expand SELECT *
against the captured schema. Track ordinary, offline and dormant consumers
separately; unreviewed external/dynamic callers remain Unknown. Initial identity
and MP coverage is explicitly partial. Identity membership and commerce locking
stay subject to [R0C](e33l-r0c-identity-lock-contract.md); no invented UPDATE(id),
role-table writes or weakened locking may resolve a worksheet discrepancy.

## Capture gaps and historical proof boundary

The current collector observes `public` application objects, global role rows,
database identity and selected dependencies. It does not capture every schema
or built-in function ACL, view security options, procedural body, RLS policy or
external caller. Human-readable dependency descriptions are supporting evidence,
not a guaranteed machine-readable dependency graph. Do not infer confinement
outside this scope, view/trigger operational behavior or absence of escapes from
omitted fields. Required enrichment needs its own reviewed capture contract.

Historical acceptance requires an authorized fixture specification identifying
the original checkpoint, provisioning/executor provenance, named owners/roles,
published upgrade path through V57 and retained historical rows/checksums. List
the actual current owner and authorized offline executor for every proposed
owner operation, including its preconditions and inability to run as runtime.
A pristine all-owner install, arbitrary role memberships, GRANT ALL, a migrator
name or manufactured ownership distribution cannot substitute for that proof.
No blanket REASSIGN OWNED or customer dump is needed or authorized. Until the
fixture provenance exists, report historical proof unavailable, separately from
whatever fresh-artifact reconciliation establishes.

## Review and exit gates

Documentary acceptance requires local whitespace/path/link/JSON/status checks,
the Desktop SDD-kit conflict-check result with baseline comparison, and honest
recording of tooling limitations. Any publication uses a separate reviewable PR;
merge requires two independent GPT-6.1 Sol medium architecture and security
reviews, exact base/head attribution and real hosted CI under repository rules.
Documentary review does not authorize REC implementation or migration. The
follow-up artifact classification and review receipt are recorded in
`../evidence/pcc-015e33lr0a-rec-contract-review-20261205.md`.

R0A remains pending until the full reviewed manifest and authorized historical
offline upgrade proof exist. Direct-runtime-login positive/negative operations,
pool/reconnect identity, R0C races, R0B separation and R1 stages remain separate
gates. This contract changes no migration reservation, grants no runtime GO,
closes no parent task and does not declare E33-L GREEN or activation.
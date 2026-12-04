# PCC-015E33LR0A — bounded pristine capture implementation

Authorization: the coordinator records explicit user authorization to continue
development after the two APPROVE reviews of documentary PR #583. This local
stack starts at `f78c422d48d4ddbc89b2d1458bf927b461f11580`; publication waits for
#583 integration and independent review. This is capture-only implementation
authority, not runtime GO or an approved grant manifest.

## Tasks recorded before implementation

- CAP-01: implement a PostgreSQL 16 catalog reader using psql with startup files
  disabled, one read-only repeatable-read transaction, no application function
  calls and no user payload queries. Flyway metadata is the sole non-catalog
  relation read. Capture identities, owners, raw ACLs, columns, function identity
  and security configuration, membership options, defaults and dependencies.
- CAP-02: capture exact checkout and published migration hashes; reject dirty
  checkouts and wrong server versions. Publish output only on complete success.
  Never infer a privilege or readiness verdict from successful collection.
- CAP-03: test command/environment isolation, failure publication behavior and
  query boundaries without a database; prepare an isolated hosted PG16 job that
  migrates through the existing offline classifier before collecting evidence.

## Deliberate limits

This first artifact is raw observation. ACL expansion, effective per-column and
SET/INHERIT path reconciliation, discrepancy worksheet and caller column-use
proof remain follow-on work. No full R0A completeness or runtime privilege proof
is claimed. Historical mixed-owner upgrade requires its separately authorized
fixture and provenance. R0A/R0B/R0C/R1 and activation remain pending.

The hosted job uses an empty disposable service, built-in offline administrator
and published migrations only. Published migrations can themselves create roles
or grants; the observer adds no provisioning, ACL, ownership or migration change.
No Spring, fixtures, bootstrap, scheduled workers, PG18 or local Docker is used.

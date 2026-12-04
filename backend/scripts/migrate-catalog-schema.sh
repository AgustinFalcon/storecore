#!/usr/bin/env sh
set -eu

fail() {
  printf '%s\n' "catalog schema migration: $1" >&2
  exit 78
}

[ "$#" -eq 1 ] || fail "exactly one backend jar argument is required"
artifact=$1
[ -r "$artifact" ] || fail "backend jar is not readable"
script_directory=$(CDPATH= cd -P "$(dirname "$0")" && pwd)
. "$script_directory/offline-artifact-contract.sh"
verify_offline_artifact "$artifact" com.storecore.catalog.CatalogSchemaMigrationRunner ||
  fail "artifact is not the dedicated migration executable"

unzip_bin=${STORECORE_UNZIP_BIN:-unzip}
java_bin=${STORECORE_JAVA_BIN:-java}

artifact_version=$(
  "$unzip_bin" -p "$artifact" BOOT-INF/classes/catalog-schema-compatibility-version.txt 2>/dev/null
) || fail "artifact has no catalog compatibility declaration"
case "$artifact_version" in
  ''|*[!0-9]*) fail "artifact compatibility declaration is invalid" ;;
esac

runtime_environment=$(env | sed -n \
  -e 's/^\(STORECORE_DB_[^=]*\)=.*/\1/p' \
  -e 's/^\(STORECORE_BOOTSTRAP_DB_[^=]*\)=.*/\1/p')
[ -z "$runtime_environment" ] || fail "Runtime or bootstrap database environment is not supported"
overrides=$(env | sed -n \
  -e 's/^\(SPRING_DATASOURCE_[^=]*\)=.*/\1/p' \
  -e 's/^\(SPRING_FLYWAY_[^=]*\)=.*/\1/p' \
  -e 's/^\(SPRING_CONFIG_[^=]*\)=.*/\1/p' \
  -e 's/^\(SPRING_APPLICATION_JSON\)=.*/\1/p' \
  -e 's/^\(FLYWAY_[^=]*\)=.*/\1/p' \
  -e 's/^\([Ll][Oo][Aa][Dd][Ee][Rr][_.][^=]*\)=.*/\1/p' \
  -e 's/^\(JAVA_TOOL_OPTIONS\|JDK_JAVA_OPTIONS\|_JAVA_OPTIONS\)=.*/\1/p')
[ -z "$overrides" ] || fail "Migration configuration overrides are not supported"
[ -n "$(printf '%s' "${STORECORE_MIGRATION_DB_URL:-}" | tr -d '[:space:]')" ] || fail "STORECORE_MIGRATION_DB_URL is required"
[ -n "$(printf '%s' "${STORECORE_MIGRATION_DB_USERNAME:-}" | tr -d '[:space:]')" ] || fail "STORECORE_MIGRATION_DB_USERNAME is required"
[ -n "$(printf '%s' "${STORECORE_MIGRATION_DB_PASSWORD:-}" | tr -d '[:space:]')" ] || fail "STORECORE_MIGRATION_DB_PASSWORD is required"
[ "$(printf '%s' "$STORECORE_MIGRATION_DB_URL" | wc -l)" -eq 0 ] ||
  fail "STORECORE_MIGRATION_DB_URL must be a plain PostgreSQL JDBC URL"
printf '%s\n' "$STORECORE_MIGRATION_DB_URL" | LC_ALL=C grep -Eq \
  '^jdbc:postgresql://([A-Za-z0-9.-]+|\[[0-9A-Fa-f:]+\])(:[0-9]+)?/[A-Za-z0-9_][A-Za-z0-9_.-]*$' ||
  fail "STORECORE_MIGRATION_DB_URL must be a plain PostgreSQL JDBC URL"

exec "$java_bin" -jar "$artifact"

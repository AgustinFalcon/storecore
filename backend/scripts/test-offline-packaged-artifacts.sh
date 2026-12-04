#!/usr/bin/env sh
# Database-free checks against real Maven-packaged jars. Run after package.
set -eu
script_directory=$(CDPATH= cd -P "$(dirname "$0")" && pwd)
. "$script_directory/offline-artifact-contract.sh"
[ "$#" -eq 3 ] || { printf '%s\n' 'expected runtime, migration and bootstrap jars' >&2; exit 1; }
runtime=$1
migration=$2
bootstrap=$3
java_bin=${STORECORE_JAVA_BIN:-$(command -v java)}
fixture=$(mktemp -d)
cleanup() {
  rm -f "$fixture/output" "$fixture/loader.properties"
  rmdir "$fixture"
}
trap cleanup EXIT HUP INT TERM
checks=0
verify_offline_artifact "$runtime" com.storecore.StoreCoreApplicationKt
verify_offline_artifact "$migration" com.storecore.catalog.CatalogSchemaMigrationRunner
verify_offline_artifact "$bootstrap" com.storecore.identity.infrastructure.bootstrap.OfflineBootstrapAdmin
checks=$((checks + 3))
for entry in \
  "$migration:com/storecore/catalog/CatalogSchemaMigrationRunner.class" \
  "$bootstrap:com/storecore/identity/infrastructure/bootstrap/OfflineBootstrapAdmin.class"; do
  # Split at the class separator, preserving a Windows drive colon.
  jar_path=${entry%:com/*}
  class_path=com/${entry##*:com/}
  unzip -p "$jar_path" "BOOT-INF/classes/$class_path" > /dev/null
  checks=$((checks + 1))
done
# Harmless ambient configuration: no alternate main, path or class is supplied.
printf 'offline.fixture.marker=benign\n' > "$fixture/loader.properties"
entry_refuses() {
  jar_path=$1
  expected_status=$2
  expected_message=$3
  # Resolve before changing directory, including paths containing spaces.
  jar_path=$(CDPATH= cd -P "$(dirname "$jar_path")" && printf '%s/%s\n' "$(pwd)" "$(basename "$jar_path")")
  status=0
  (
    cd "$fixture"
    env -i PATH="$PATH" loader_config_name=offline-benign \
      timeout 20 "$java_bin" -jar "$jar_path" --offline-entry-check < /dev/null
  ) > "$fixture/output" 2>&1 || status=$?
  [ "$status" -eq "$expected_status" ]
  grep -F "$expected_message" "$fixture/output" > /dev/null
  ! grep -Eq 'ClassNotFoundException|NoClassDefFoundError|Spring Boot|Started .*Application' "$fixture/output"
  checks=$((checks + 1))
}
entry_refuses "$migration" 1 'Catalog migration does not accept arguments'
entry_refuses "$bootstrap" 78 'Offline initial-admin bootstrap refused'
wrong_artifact_refuses() {
  wrapper=$1
  jar_path=$2
  expected_message=$3
  status=0
  env -i PATH="$PATH" sh "$script_directory/$wrapper" "$jar_path" > "$fixture/output" 2>&1 || status=$?
  [ "$status" -eq 78 ]
  grep -F "$expected_message" "$fixture/output" > /dev/null
  checks=$((checks + 1))
}
wrong_artifact_refuses migrate-catalog-schema.sh "$runtime" 'artifact is not the dedicated migration executable'
wrong_artifact_refuses migrate-catalog-schema.sh "$bootstrap" 'artifact is not the dedicated migration executable'
wrong_artifact_refuses bootstrap-admin.sh "$runtime" 'artifact is not the dedicated bootstrap executable'
wrong_artifact_refuses bootstrap-admin.sh "$migration" 'artifact is not the dedicated bootstrap executable'
printf 'offline packaged artifacts: %s checks passed\n' "$checks"

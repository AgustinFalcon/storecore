#!/usr/bin/env sh
# No database or real JVM is launched. Run from backend/.
set -eu
fixture=$(mktemp -d)
cleanup() {
  rm -f "$fixture/artifact.jar" "$fixture/unzip" "$fixture/java" "$fixture/java.log" "$fixture/output"
  rmdir "$fixture"
}
trap cleanup EXIT HUP INT TERM
: > "$fixture/artifact.jar"
printf '#!/usr/bin/env sh\nprintf "3\\n"\n' > "$fixture/unzip"
printf '#!/usr/bin/env sh\nprintf "%%s\\n" "$@" > "$FIXTURE_JAVA_LOG"\n' > "$fixture/java"
chmod +x "$fixture/unzip" "$fixture/java"
checks=0
check() {
  expected=$1
  shift
  rm -f "$fixture/java.log"
  status=0
  env -i PATH="$PATH" FIXTURE_JAVA_LOG="$fixture/java.log" \
    STORECORE_UNZIP_BIN="$fixture/unzip" STORECORE_JAVA_BIN="$fixture/java" \
    STORECORE_MIGRATION_DB_URL=jdbc:postgresql://database/storecore \
    STORECORE_MIGRATION_DB_USERNAME=offline-fixture STORECORE_MIGRATION_DB_PASSWORD=offline-secret-fixture \
    "$@" sh scripts/migrate-catalog-schema.sh "$fixture/artifact.jar" > "$fixture/output" 2>&1 || status=$?
  [ "$status" -eq "$expected" ] || { cat "$fixture/output"; exit 1; }
  if [ "$expected" -eq 0 ]; then
    grep -Fx -- '-Dloader.main=com.storecore.catalog.CatalogSchemaMigrationRunner' "$fixture/java.log" > /dev/null
    grep -Fx 'org.springframework.boot.loader.launch.PropertiesLauncher' "$fixture/java.log" > /dev/null
  else
    [ ! -e "$fixture/java.log" ]
  fi
  ! grep -q 'secret-fixture' "$fixture/output"
  checks=$((checks + 1))
}
check 0
for name in STORECORE_MIGRATION_DB_URL STORECORE_MIGRATION_DB_USERNAME STORECORE_MIGRATION_DB_PASSWORD; do
  check 78 "$name="
  check 78 "$name=   "
done
for name in STORECORE_DB_URL STORECORE_DB_USERNAME STORECORE_DB_PASSWORD SPRING_DATASOURCE_URL \
  SPRING_FLYWAY_URL SPRING_CONFIG_IMPORT SPRING_APPLICATION_JSON FLYWAY_URL LOADER_MAIN LOADER_PATH \
  JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS; do
  check 78 "$name=override-secret-fixture"
  check 78 "$name="
done
for url in 'jdbc:postgresql://user:secret-fixture@localhost/db' \
  'jdbc:postgresql://localhost/db?sslmode=require' 'jdbc:postgresql://localhost/db#secret-fixture'; do
  check 78 "STORECORE_MIGRATION_DB_URL=$url"
done
printf 'offline migration environment: %s checks passed\n' "$checks"

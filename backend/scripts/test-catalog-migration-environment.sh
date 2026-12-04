#!/usr/bin/env sh
# No database or real JVM is launched. Run from backend/.
set -eu
fixture=$(mktemp -d)
cleanup() {
  rm -f "$fixture/artifact.jar" "$fixture/unzip" "$fixture/java" "$fixture/java.log" "$fixture/output"
  rm -f "$fixture/manifest" "$fixture/invalid-manifest"
  rmdir "$fixture"
}
trap cleanup EXIT HUP INT TERM
: > "$fixture/artifact.jar"
printf 'Main-Class: org.springframework.boot.loader.launch.JarLauncher\r\nStart-Class: com.storecore.catalog.CatalogSchemaMigrationRunner\r\n\r\n' > "$fixture/manifest"
printf '#!/usr/bin/env sh\ncase "$3" in\nMETA-INF/MANIFEST.MF) cat "$FIXTURE_MANIFEST" ;;\n*) printf "3\\n" ;;\nesac\n' > "$fixture/unzip"
printf '#!/usr/bin/env sh\nprintf "%%s\\n" "$@" > "$FIXTURE_JAVA_LOG"\n' > "$fixture/java"
chmod +x "$fixture/unzip" "$fixture/java"
checks=0
wrapper_shell=sh
check() {
  expected=$1
  shift
  rm -f "$fixture/java.log"
  status=0
  env -i PATH="$PATH" FIXTURE_JAVA_LOG="$fixture/java.log" \
    FIXTURE_MANIFEST="$fixture/manifest" STORECORE_UNZIP_BIN="$fixture/unzip" STORECORE_JAVA_BIN="$fixture/java" \
    STORECORE_MIGRATION_DB_URL=jdbc:postgresql://database/storecore \
    STORECORE_MIGRATION_DB_USERNAME=offline-fixture STORECORE_MIGRATION_DB_PASSWORD=offline-secret-fixture \
    "$@" "$wrapper_shell" scripts/migrate-catalog-schema.sh "$fixture/artifact.jar" > "$fixture/output" 2>&1 || status=$?
  [ "$status" -eq "$expected" ] || {
    printf 'migration check %s under %s: expected exit %s, got %s\n' "$((checks + 1))" "$wrapper_shell" "$expected" "$status" >&2
    cat "$fixture/output"
    exit 1
  }
  if [ "$expected" -eq 0 ]; then
    grep -Fx -- '-jar' "$fixture/java.log" > /dev/null
    grep -Fx "$fixture/artifact.jar" "$fixture/java.log" > /dev/null
    [ "$(wc -l < "$fixture/java.log")" -eq 2 ]
  else
    [ ! -e "$fixture/java.log" ]
  fi
  ! grep -q 'secret-fixture' "$fixture/output"
  checks=$((checks + 1))
}
check 0
# Java manifests fold long values across continuation lines.
printf 'Main-Class: org.springframework.boot.loader.launch.JarLauncher\r\nStart-Class: com.storecore.catalog.\r\n CatalogSchemaMigrationRunner\r\n\r\n' > "$fixture/manifest"
check 0
for contents in \
  'Main-Class: org.springframework.boot.loader.launch.JarLauncher' \
  'Main-Class: invalid.Entry' \
  'Start-Class: invalid.Entry'; do
  printf '%s\n\n' "$contents" > "$fixture/invalid-manifest"
  check 78 "FIXTURE_MANIFEST=$fixture/invalid-manifest"
done
printf 'Main-Class: org.springframework.boot.loader.launch.JarLauncher\nMain-Class: org.springframework.boot.loader.launch.JarLauncher\nStart-Class: com.storecore.catalog.CatalogSchemaMigrationRunner\n\n' > "$fixture/invalid-manifest"
check 78 "FIXTURE_MANIFEST=$fixture/invalid-manifest"
for name in STORECORE_MIGRATION_DB_URL STORECORE_MIGRATION_DB_USERNAME STORECORE_MIGRATION_DB_PASSWORD; do
  check 78 "$name="
  check 78 "$name=   "
done
for name in STORECORE_DB_URL STORECORE_DB_USERNAME STORECORE_DB_PASSWORD \
  STORECORE_BOOTSTRAP_DB_URL STORECORE_BOOTSTRAP_DB_USERNAME STORECORE_BOOTSTRAP_DB_PASSWORD SPRING_DATASOURCE_URL \
  SPRING_FLYWAY_URL SPRING_CONFIG_IMPORT SPRING_APPLICATION_JSON FLYWAY_URL LOADER_MAIN LOADER_PATH \
  JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS loader_path; do
  check 78 "$name=override-secret-fixture"
  check 78 "$name="
done
# dash drops dotted environment names before the wrapper can inspect them.
# Exercise that guard with bash, which preserves the name; keep all ordinary
# deployment cases above and below on the platform sh (dash in Ubuntu CI).
wrapper_shell=bash
check 78 'loader.config.location=override-secret-fixture'
check 78 'loader.config.location='
wrapper_shell=sh
for url in 'jdbc:postgresql://user:secret-fixture@localhost/db' \
  'jdbc:postgresql://localhost/db?sslmode=require' 'jdbc:postgresql://localhost/db#secret-fixture'; do
  check 78 "STORECORE_MIGRATION_DB_URL=$url"
done
printf 'offline migration environment: %s checks passed\n' "$checks"

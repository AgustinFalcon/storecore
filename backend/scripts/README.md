# Migración e inicio del backend

## Observación pristine PostgreSQL 16 (R0A pendiente)

El workflow independiente `pristine-catalog.yml` empaqueta la entrada offline,
migra un servicio descartable vacío y captura metadatos sin iniciar Spring,
tests de integración, bootstrap ni fixtures. El collector no concede permisos,
cambia propietarios ni crea roles; sólo las migraciones publicadas conservan
sus efectos originales. El administrador offline del servicio no representa
el principal runtime ni una instalación histórica de ownership mixto.

`node scripts/capture-pristine-catalog.mjs /ruta/nueva/fuera/del/repo` requiere
checkout limpio, `psql`, `STORECORE_CATALOG_DISPOSABLE=pristine-pg16` y las cinco
variables `STORECORE_CATALOG_PGHOST`, `STORECORE_CATALOG_PGPORT`,
`STORECORE_CATALOG_PGDATABASE`, `STORECORE_CATALOG_PGUSER` y
`STORECORE_CATALOG_PGPASSWORD`, exclusivamente de un recurso descartable
autorizado. La contraseña viaja por entorno, nunca por argumentos ni recibo.
La etiqueta pristine depende del ciclo de vida documentado del recurso; el
collector no consulta filas de negocio para intentar demostrar ausencia de datos.

Usa `psql -X`, entorno libpq aislado y una transacción repeatable-read/read-only.
Rechaza PostgreSQL distinto de 16 antes de leer el catálogo y publica sólo tras
terminar con éxito. La única lectura fuera de `pg_catalog` es la metadata de
`public.flyway_schema_history`. No lee cuerpos de funciones, hashes de password
ni filas de usuarios; no llama writers o secuencias. `catalog.json` conserva SHA,
hashes de migraciones, endpoint/observer, snapshot, ACL crudas, owners y objetos
de `public`; `catalog.sha256` permite verificar sus bytes. Snapshot e identidad
de ejecución varían: orden determinista no significa artefactos idénticos entre
instancias. El workflow adjunta también el hash del ejecutable de migración.

La captura raw no expande defaults/PUBLIC/herencia ni calcula privilegios
efectivos por columna o caminos SET/INHERIT. No prueba mínimos legítimos,
ownership histórico, autoridad de transferencia, runtime login, R0C ni GO.
Campos ausentes/inaccesibles y diferencias requieren reconciliación separada.
Test local sin base: `node --test scripts/capture-pristine-catalog.test.mjs`.

En Linux, cada despliegue se ejecuta en este orden estricto:

```sh
sh scripts/migrate-catalog-schema.sh target/storecore-backend-0.1.0-SNAPSHOT-migration.jar
sh scripts/run-with-catalog-schema-interlock.sh target/storecore-backend-0.1.0-SNAPSHOT.jar
```

Primero el orquestador drena todas las instancias anteriores. El comando de
migración usa Flyway desde el artefacto nuevo sin iniciar Spring ni un listener
HTTP; admite una base limpia o una versión anterior válida. Después, el wrapper
de arranque lee la compatibilidad declarada, consulta el marcador PostgreSQL y
falla cerrado si falta, la base no responde o las versiones difieren. Un
artefacto anterior sin declaración no puede migrar ni arrancar. Ejecutar
`java -jar` directamente no es un procedimiento de despliegue admitido.

La migración offline requiere `unzip` y las tres variables
`STORECORE_MIGRATION_DB_URL`, `STORECORE_MIGRATION_DB_USERNAME` y
`STORECORE_MIGRATION_DB_PASSWORD`, en un entorno separado sin variables
`STORECORE_DB_*` ni `STORECORE_BOOTSTRAP_DB_*`. No acepta fallback runtime, overrides Spring/Flyway/loader
ni opciones globales JVM. La URL offline debe ser PostgreSQL JDBC simple
(host, puerto opcional y base), sin userinfo, query ni fragmento. TLS y otras
propiedades de conexión requieren una allowlist revisada por separado antes
de producción; no quitar TLS requerido para adaptar una URL a este corte.

El arranque runtime requiere `unzip`, `psql`, `STORECORE_DB_URL`,
`STORECORE_DB_USERNAME` y `STORECORE_DB_PASSWORD`. El wrapper fija la datasource efectiva de Spring con
esas mismas variables y rechaza argumentos u opciones globales capaces de
reemplazar datasource, Flyway o configuración. La configuración de JVM debe
resolverse en el orquestador sin `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` ni
`_JAVA_OPTIONS`.

Este corte separa los namespaces de migración y bootstrap. Flyway runtime,
autoridad real de upgrade y aislamiento efectivo de secretos siguen pendientes
en R0B/R0A/R0C/R1; estos comandos no prueban un cutover seguro.

## Bootstrap inicial offline

`sh scripts/bootstrap-admin.sh target/storecore-backend-0.1.0-SNAPSHOT-bootstrap-admin.jar` es la entrada
explícita de consola para el administrador inicial. Requiere exclusivamente
`STORECORE_BOOTSTRAP_DB_URL`, `STORECORE_BOOTSTRAP_DB_USERNAME` y
`STORECORE_BOOTSTRAP_DB_PASSWORD` en un entorno offline autorizado; rechaza
variables runtime `STORECORE_DB_*`, de migración `STORECORE_MIGRATION_DB_*`
y overrides de Spring/Flyway/loader/JVM. No compartir secretos ni pasarlos
como argumentos de comandos externos. El email y la contraseña de admin se
leen sólo de consola, con password oculto y buffer mutable limpiado al salir.

La URL bootstrap debe ser PostgreSQL JDBC simple con host, puerto opcional y
base; sin userinfo, query ni fragmento. TLS y otras propiedades requieren una
allowlist revisada antes de producción; no quitar TLS requerido para adaptar
una URL. El main construye utilidades JDBC/transaccionales explícitamente:
no inicia contexto Spring, servidor, scheduler ni Flyway. La antigua property
`storecore.bootstrap-admin.enabled` no registra bootstrap en el runtime.

Este corte no prueba permisos reales del principal offline ni cutover seguro.
R0B completo, ownership R0A, runtime Flyway/launcher, identidad R0C y R1 siguen
pendientes. No es un procedimiento de despliegue aprobado.

## Artefactos offline con entrada fija

`mvn -B package` genera el jar runtime y los classifiers `migration` y
`bootstrap-admin`, cada uno con `JarLauncher` y `Start-Class` fijo. Los wrappers
validan el manifest (incluidas continuaciones) y rechazan el jar runtime o el
classifier incorrecto antes de ejecutar `java -jar`. No seleccionan un main ni
un classpath mediante `PropertiesLauncher`. El jar conserva dependencias
compartidas; esta separación no prueba aislamiento de clases o privilegios.

Las pruebas de entorno usan Java simulado. Después de package,
`sh scripts/test-offline-packaged-artifacts.sh` recibe las rutas de los tres
jars (runtime, migration, bootstrap-admin) y comprueba sus manifests, entradas
reales y rechazos sin conectarse a PostgreSQL. Requiere `unzip`, `awk`, `timeout`
y Java. Los overrides de JVM siguen prohibidos antes de iniciar Java.

Los harnesses de entorno requieren `bash` sólo para los casos de aliases de
entorno con puntos: Ubuntu `sh` (`dash`) descarta esos nombres al iniciar. Los
demás casos siguen ejecutando los wrappers con `sh`; el rechazo de aliases
preservados y los guards de producción no cambian.

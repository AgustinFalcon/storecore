# Migración e inicio del backend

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

# Migración e inicio del backend

En Linux, cada despliegue se ejecuta en este orden estricto:

```sh
./scripts/migrate-catalog-schema.sh target/storecore-backend-*.jar
./scripts/run-with-catalog-schema-interlock.sh target/storecore-backend-*.jar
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
`STORECORE_DB_*`. No acepta fallback runtime, overrides Spring/Flyway/loader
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

Este primer corte separa sólo el namespace de migración. Flyway runtime,
bootstrap offline, aislamiento efectivo de secretos y autoridad de upgrade
siguen pendientes en R0B/R0A/R0C/R1; estos comandos no prueban un cutover seguro.

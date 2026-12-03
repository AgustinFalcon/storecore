# StoreCore: guía para agentes

Repositorio SDD-only. El baseline vigente es una instalación single-tenant por VM/cliente: un comercio, una base PostgreSQL y un dominio. No implementar shared runtime, `store_id`, `store_hosts` ni TenantFilter salvo futura feature SaaS aprobada por Sol.

Leer `sdd/STATUS.md`, `sdd/PROJECT.md`, `sdd/PATTERNS.md` y el WIP activo antes de actuar. El WIP tenancy anterior es histórico/superseded. Universal Tools es un perfil de configuración/fixtures importable; nunca hardcodear un cliente, dominio, credencial, SKU, precio o comportamiento.

## Contratos permanentes de cambio

- Migraciones: un SQL publicado conserva versión, nombre y bytes. Reservar la siguiente versión en el SDD vigente antes de escribirla; resolver colisiones mediante amendment revisado. Ver `.cursor/rules/migrations-forward.mdc`.
- Dominio: estados, roles, pagos y pasos finitos son tipos cerrados; un traductor de borde produce `Unknown` para wire desconocido. Ver `.cursor/rules/domain-closed-types.mdc`.
- Seguridad: respetar realm, ownership, generación de sesión, CSRF y privilegios reales. Ver `.cursor/rules/security-boundaries.mdc`.
- Evidencia: registrar base/head exactos, modelo solicitado y runtime verificable, pruebas y límites en cada PR. Dos reviews independientes y CI real antes de merge. Ver `.cursor/rules/pr-dual-sol-review.mdc`.
- Estas reglas no aprueban un WIP, activan conectores ni reemplazan homologación; los gates abiertos siguen abiertos.

## Reglas críticas

- USER y CUSTOMER son identidades/rutas separadas.
- El core sólo implementa contratos explícitos del WIP. Integraciones de venta física y fiscal son externas/diferidas: sin adapter, DDL, emisión ni evasión/ocultamiento aquí.
- `master` es la línea de homologación del core y puede conservar UX/motores locales fail-closed, pero no activa la integración operativa StoreCore↔BlackStore. Esa integración se prepara en `release/1.0` únicamente después de homologar facturación/ARCA y Correo Argentino. No retargetear ni mergear en bloque `integration/storecore-int` sobre `master`; promover capacidades por cortes revisables y preservar migraciones ya publicadas.
- Cualquier notificación externa futura se autentica y valida según su contrato oficial configurado, se persiste durable antes de efectos y falla retryable si no queda durable.
- Market intelligence diferido usa fuentes permitidas/licenciadas y read-only.
- Prototype Angular mantiene repository fixtures y banner DEMO; producción usa adapter HTTP.
- Preservar cambios locales; no desplegar, usar secretos, taggear ni publicar.

## Flujo multiagente

1. Sol revisa y propone gates.
2. Terra actualiza specs, plan, trazabilidad y docs.
3. Sol declara GO/NO-GO.
4. Luna implementa únicamente tareas con GO.
5. Todo PR se mergea sólo tras dos reviews independientes GPT-6.1 Sol en paralelo (ver `.cursor/rules/pr-dual-sol-review.mdc`): leen descripción, diff y motivo, validan, revisan código y registran proveedor/modelo/esfuerzo/SHA; si piden mejoras se implementan; ambos `APPROVED` y close-out SDD honesto antes del merge. El approve no es un click humano en GitHub.

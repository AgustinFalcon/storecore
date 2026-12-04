# Plan — estabilidad del runner de los E2E reales

Base: `master@005bfe855770ef7216a87cb18e26d6cce5bc79f6`.

Objetivo: preparar un candidato local aislado para evitar la variación de imagen
de `ubuntu-latest` en los dos jobs E2E reales afectados por descargas apt lentas.
No cambia contratos de producto, dominio, migraciones ni aserciones.

- [x] CI-RUN-T01: inspeccionar el workflow y registrar la evidencia recibida del fallo.
- [x] CI-RUN-T02: fijar `productive-routes-real-e2e` y `unified-access-real-e2e`
  a `ubuntu-24.04`, disponible en GitHub y soportado por Playwright.
- [x] CI-RUN-T03: comprobar YAML y equivalencia de ambos jobs salvo `runs-on`;
  preservar timeouts, pasos, dependencias, aislamiento y evidencia obligatoria.
- [ ] CI-RUN-T04: decidir si conservar el candidato después del rerun del baseline;
  si se promueve, requiere reviews y Verify real sobre el head promovido.

El pedido autoriza preparar este candidato local. No autoriza push, PR, merge ni
iniciar CI. No se amplían timeouts: los fallos recibidos no miden duración de la
matriz de pruebas y no justifican ampliar los límites actuales de 30/20 minutos.

Evidencia y límites: `../evidence/local-20261204.md`.

# PR #533 — API de liberación con prueba de cleanup

- Head revisado: `3ca7b7790ad0c64554195123ffba66cf26577a61`.
- Hallazgo comunicado por el coordinador desde la revisión de arquitectura y
  confirmado por ambos reviewers: **CHANGES_REQUIRED**, P2 contractual.
- El implementador de esta corrección es el subagente Codex
  `/root/pr533_fix_review_b`. Este recibo no constituye aprobación propia.
  No se inventa un modelo/esfuerzo de reviewer no verificado por este agente.

## P2 — release permitía omitir el proof requerido por D6

`JobRecord::release` y `BrokerStore::release_after_cleanup` aceptaban identidad,
revisión y tiempo, pero ningún valor de ausencia construido por cleanup.
Los callers operativos verificaban el resultado del puerto; aun así, la API
admitía persistir `Released` sin esa prueba, como hacían varios fixtures de
reconcile. El contrato de TASK-005 y ADR-001 exige que sin proof la transición
no exista, no sólo que los callers actuales sean correctos.

RED ejecutado antes de corregir producción:

```text
cargo +1.100.0 test --locked --doc release
FAILED: Test compiled successfully, but it's marked compile_fail.
```

El ejemplo llamaba a `record.release(revision, time)` sin ejecutar cleanup.

## Candidato — pendiente de dos revisiones independientes

El módulo `cleanup` contiene `CleanupAbsenceProof`, con campos privados job y
revisión, sin Copy/Clone/Default ni constructor accesible. Sólo la operación
cleanup construye el valor, después de ejecutar `RuntimeAdapter::cleanup` y
obtener `Absent`. `CleanupOutcome` mantiene cerrada la alternativa no
verificada; `Terminal`, los demás estados y los errores conservan su semántica.

Store y estado requieren y consumen el proof. El dominio rechaza identidad
distinta con `InvalidCleanupProof` y revisión distinta con `StaleRevision`;
también mantiene las guardas `Terminal`/`Acked`, reloj y agotamiento de revisión.
El proof se consume en el intento, incluso si falla. Los callers y fixtures
anteriores obtienen el proof ejecutando la misma operación cleanup; no existe
un constructor cfg(test) que saltee esa operación.

Cobertura: matriz completa de respuestas del puerto; prueba con
`ProductionAdapter` que emite proof sólo cuando ambas unidades están
descargadas; rechazo de identidad/revisión incorrectas; y tres doctests de
compilación negativa para API sin proof, construcción externa y reutilización.
Verify agrega el comando de doctests porque all-targets no los ejecuta.

Validación local ejecutada en Docker descartable `rust:1.100.0`, uid/gid 1000:

- `cargo +1.100.0 test --locked --all-targets release`: 15 PASS, 1 PID 1 ignored.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets --quiet`: 300 PASS, 52 ignored.
- `cargo +1.100.0 test --locked --doc`: 3 PASS.
- `actionlint 1.7.12 .github/workflows/verify.yml`: PASS.

No hay push ni aprobación propia. El head final requiere dos revisiones
independientes y Verify hosted/PID 1. Los formatos v1/v2/v3 de journal no cambian.

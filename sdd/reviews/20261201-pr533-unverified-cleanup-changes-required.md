# PR #533 — cierre durable ante cleanup no verificable

- Head con el hallazgo: `722b2706146dc022968609d5125a54ad033d4156`.
- Hallazgo P2 comunicado por el coordinador desde la revisión final de
  seguridad: **CHANGES_REQUIRED**. El implementador no recibió un identificador
  verificable de modelo/esfuerzo del reviewer y no lo inventa.
- Implementador posterior: subagente Codex `/root/pr533_fix_review_b`.
  Este recibo no aprueba su propio fix.

## P2 — CleanupUnverified dejaba admisión abierta

En `backend/media-broker/src/daemon.rs:257` del head revisado, el fallback de
`cleanup_after_ack` devolvía `CleanupUnverified` sin latch. La implementación
productiva puede llegar allí con `AdapterError::Unavailable` ante inventario
indeterminado o ausencia imposible de verificar. El test anterior de
`daemon.rs:1158-1183` incluso exigía `AdmissionStatus::Open`. Eso contradice
el cierre global durable que exige ADR-001:64-66 y 201-208.

RED ejecutado antes de modificar producción:

```text
cargo +1.100.0 test --locked --all-targets unverifiable_cleanup
FAILED: left Open, right Blocked(ReconciliationUnavailable)
FAILED: left Err(CleanupUnverified), right Err(Store(Journal(WriteFailed)))
```

## Candidato de corrección — pendiente de revisión independiente

El daemon conserva los caminos de `Absent` y `Residual`; todas las demás
respuestas usan ahora el mismo latch durable de `ReconciliationUnavailable`
que ya se aplicaba a `Terminal`. El registro `Terminal` con `Acked`, su
revisión y el presupuesto permanecen intactos. Si el latch falla, se devuelve
el error de journal y se mantiene `AdmissionBlock::JournalFailure` en memoria;
no se afirma durabilidad si el almacenamiento rechazó la escritura.

La regresión actualizada cubre `Unavailable`, `Retained`, `Active` y `Unknown`:
verifica el latch antes y después de reabrir el journal, evidencia y
presupuesto retenidos cuando sigue sin existir prueba de cleanup, y rechazo
de una nueva asignación. La prueba nueva inyecta fallo antes de crear el
latch para `Unavailable` y `Unknown` y verifica propagación del error,
ausencia de liberación y cierre de la instancia.

Validación local como uid/gid 1000 en Docker `rust:1.100.0`, siempre `--rm`:

- `cargo +1.100.0 test --locked --all-targets unverifiable_cleanup`: 3/3 PASS.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets --quiet`: 297 PASS, 52 ignored,
  0 FAIL.

No se hizo push, no se integró aquí el nuevo commit remoto `e2de761` sólo de
rustdoc y no se ejecutó Verify hosted ni el gate privilegiado PID 1. Se
requiere reconciliar las ramas y obtener dos revisiones independientes del
SHA final antes de aprobar o integrar.

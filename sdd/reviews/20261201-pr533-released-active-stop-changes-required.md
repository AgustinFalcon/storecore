# PR #533 — detener runtime Active reaparecido después de Released

- Head con el hallazgo: `68d5ce44ca2eb3f582e83b3eb1136fa22f23d87b`.
- Segunda revisión independiente comunicada por el coordinador:
  **CHANGES_REQUIRED**, P2.
- Implementador posterior: subagente Codex `/root/pr533_fix_review_b`.
  Este recibo no aprueba su propia corrección.

## P2 — la rama Released omitía detener el worker reaparecido

En `reconcile.rs:279-287` del head revisado, `Released` + `Active` persistía
intervención y cuarentena, pero retornaba antes de `stop_worker`, a diferencia
del tratamiento de los demás estados no operativos. ADR-001:204-206 exige
detener y reconciliar el runtime activo, no sólo cerrar futuras admisiones.

RED ejecutado antes de modificar producción:

```text
cargo +1.100.0 test --locked --all-targets released_with_active_runtime
FAILED: terminate_calls left [], right [job_id]
FAILED: el adapter que simula crash en terminate no fue invocado
```

## Candidato — pendiente de dos revisiones independientes

La rama Released persiste primero la intervención y transición a
`Quarantined`, recuperando la reserva. Sólo después solicita el stop acotado
del worker activo. Así, tanto un fallo de verificación como un crash durante
el efecto dejan el estado y presupuesto retenidos al reabrir.

Stop verificado produce un reporte bloqueado con `terminated = 1`; residual
mantiene el reporte bloqueado con `terminated = 0`; unavailable y resultado
desconocido devuelven `TerminationUnverified`. Ningún camino libera la reserva
ni ejecuta cleanup. El latch de discrepancia persiste incluso con inventario
limpio posterior. Los otros estados observados conservan su tratamiento.

Una regresión cubre cuatro resultados del stop, contadores activos y de
cuarentena, estado/latch persistidos, reapertura y rechazo de nuevas
asignaciones. Otra provoca un crash dentro de terminate y verifica que la
cuarentena y reserva ya estaban persistidas antes del efecto.

Validación en Docker `rust:1.100.0` descartable, como uid/gid 1000:

- `cargo +1.100.0 test --locked --all-targets released_with_active_runtime`: 2 PASS.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets --quiet`: 304 PASS, 52 ignored.
- `cargo +1.100.0 test --locked --doc`: 3 PASS.

No hay push ni aprobación propia. Verify hosted, PID 1 y dos revisiones
independientes del SHA final siguen pendientes; las tareas permanecen abiertas.

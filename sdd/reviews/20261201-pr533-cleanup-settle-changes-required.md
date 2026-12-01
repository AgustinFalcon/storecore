# PR #533 — esperar la descarga de unidades tras cleanup

- Head con el hallazgo: `600c7a0a92336b3eece26faa4279de576f53f0b5`.
- Revisión independiente comunicada por el coordinador:
  **CHANGES_REQUIRED**, P2.
- Implementador posterior: subagente Codex `/root/pr533_fix_review_b`.
  Este recibo no constituye aprobación de su propio fix.

## P2 — Terminal transitorio corta prematuramente el settle

`ProductionAdapter::cleanup`, en `inventory.rs:685-688` del head revisado,
aceptaba `Terminal` como condición de fin anticipado del polling. Con la
prueba de ausencia estricta, ese resultado no puede liberar y el daemon
persiste el cierre de admisión. Una secuencia normal de systemd
`Retained -> Terminal -> Absent` podía cerrar permanentemente el gate aunque
la descarga ocurriera dentro de los intentos restantes.

RED ejecutado antes del cambio de producción:

```text
cargo +1.100.0 test --locked --all-targets cleanup_waits_for_unit_collection_after_terminal_inventory
FAILED: left Ok(Terminal), right Ok(Absent)
```

## Candidato — pendiente de dos revisiones independientes

Cleanup continúa sondeando mientras haya unidades inactivas cargadas. Sólo
`Absent` permite terminar antes de agotar el presupuesto existente. Si el
último inventario sigue `Terminal`, se mantiene el resultado no verificable
y el consumidor conserva el cierre durable y presupuesto retenido. No se
amplían intentos/intervalos ni cambia terminate.

El fake secuenciado modifica los inventarios sólo después del stop del mount.
Una prueba cubre uno y dos sondeos `Terminal` antes de `Absent`, incluida
ausencia en el último intento. Otra verifica que tres sondeos `Terminal`
agotan el presupuesto de test sin consumir un cuarto inventario `Absent`.
No se introducen sleeps de test ni dependencias de tiempo real.

Validación ejecutada como uid/gid 1000 en Docker `rust:1.100.0`, con `--rm`:

- `cargo +1.100.0 test --locked --all-targets cleanup_`: 24 PASS, 1 PID 1 ignored.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets --quiet`: 302 PASS, 52 ignored.
- `cargo +1.100.0 test --locked --doc`: 3 PASS.

Los nuevos tests ya están incluidos en Verify all-targets; no se modifica CI.
No se ejecutó aquí Verify hosted/PID 1 ni se hizo push. Se requieren dos
revisiones independientes del head final antes de aprobar o integrar.

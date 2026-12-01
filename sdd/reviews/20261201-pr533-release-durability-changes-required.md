# PR #533 — revisión de durabilidad de Released

- Base revisada: `52427786485405cc34dd79cc9d8c7aebefdece49`.
- Head revisado: `9d466ae01a284f8f4a88d47e590ef6aabb4f3ef3`.
- Reviewer: subagente Codex `/root/pr533_fix_review_b`, revisión independiente
  del cambio original. El runtime no expone aquí un identificador de modelo o
  esfuerzo verificado; no se inventa ese dato.
- Veredicto del head revisado: **CHANGES_REQUIRED**, un P2.
- Los dos P2 anteriores de `bed2fc6d` están resueltos: sólo `Absent` permite
  liberar; restaurar `Released` exige `Acked`; journals v1/v2 rechazan wire 8.

## P2 — el fallo de persistencia debe cerrar admisión duradera

En `backend/media-broker/src/daemon.rs:227-230` del head revisado,
`cleanup_after_ack` propagaba el error de `release_after_cleanup` sin persistir
un latch. `store.rs:326` llama a `persist_or_block`; `store.rs:395-399` sólo
bloquea la instancia en memoria. Un `DirectorySyncFailed` después del rename
puede dejar el archivo `Released`, mientras el proceso conserva `Terminal` y
presupuesto. Tras reabrir, `reconcile.rs:273-275` acepta `Released` + `Absent` y,
sin gate durable, vuelve a abrir admisión. Contradice el contrato explícito del
plan `task-005-4b3-daemon-runtime-slices.md:384-385`.

La regresión ejecutada antes de corregir producción confirmó el camino:

```text
cargo +1.100.0 test --locked --all-targets release_commit_failure_keeps_admission_closed_after_reopen
FAILED: left Clean, right AdmissionBlocked
```

## Candidato de corrección — pendiente de revisión independiente

El mismo subagente implementó después el fix en una rama aislada; por ello este
recibo **no constituye aprobación del fix**. El daemon persiste el latch antes
de propagar el error original; el presupuesto en memoria sigue retenido. Dos
regresiones cubren el fallo after-rename y la reapertura por daemon y por
reconcile, incluyendo rechazo de una nueva asignación después del reinicio.

Validación local sobre el candidato:

- `cargo +1.100.0 test --locked --all-targets release_commit_failure`: 2/2 PASS.
- `cargo +1.100.0 fmt --all -- --check`: PASS.
- `cargo +1.100.0 clippy --locked --all-targets -- -D warnings`: PASS.
- `cargo +1.100.0 test --locked --all-targets`: 294 PASS, 52 ignored, 0 FAIL,
  ejecutado como uid/gid 1000 en contenedor descartable `rust:1.100.0`.
- Un intento inicial como root falló cuatro tests existentes cuyos supuestos
  requieren uid distinto de 0; la ejecución sin privilegios pasó sin alterar
  esos tests. El intento previo en WSL no compiló por falta de `cc` y no cuenta
  como RED; el RED válido es el fallo de aserción de arriba en Docker.

No se ejecutó el gate privilegiado PID 1 ni Verify hosted. Se requieren dos
revisiones independientes del SHA final y los gates de integración antes de
aprobar o mergear. No se modifica ni aprueba la descripción del PR mediante
este recibo.
